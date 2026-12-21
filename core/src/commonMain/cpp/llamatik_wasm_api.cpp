#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>
#include <limits>
#include <algorithm>
#include <unordered_map>

#include "llama.h"

#if defined(LLAMATIK_HAS_MTMD)
#include "mtmd.h"
#include "mtmd-helper.h"
#endif

#if defined(__EMSCRIPTEN__)
#include <emscripten/emscripten.h>
#endif

// ------------------------------
// Globals / helpers
// ------------------------------

static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static const llama_vocab * g_vocab = nullptr;

static int32_t g_cur_pos = 0;
static bool g_session_has_prompt = false;
// The tokens held in g_ctx's KV cache, in order: g_tokens.size() == g_cur_pos. Lets a new prompt reuse
// the prefix it shares with the cache, as the native generateContinue does.
static std::vector<llama_token> g_tokens;

static void free_if(void * p) {
    if (p) std::free(p);
}

// Independent conversations that share g_model but own a llama_context (KV cache) each.
// The ids are chosen by the caller (the JS worker) so Kotlin can hand out handles synchronously.
struct WasmSession {
    llama_context * ctx = nullptr;
    int32_t cur_pos = 0;
    bool has_prompt = false;
};
static std::unordered_map<int, WasmSession> g_sessions;

static void free_all_sessions() {
    for (auto & kv : g_sessions) {
        if (kv.second.ctx) llama_free(kv.second.ctx);
    }
    g_sessions.clear();
}

static void destroy_runtime() {
    free_all_sessions();
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
    g_cur_pos = 0;
    g_session_has_prompt = false;
    g_tokens.clear();
}

static void reset_session_state() {
    if (!g_ctx) return;
    llama_memory_clear(llama_get_memory(g_ctx), false);
    g_cur_pos = 0;
    g_session_has_prompt = false;
    g_tokens.clear();
}

static int32_t tokenize_dynamic(
        const llama_vocab * vocab,
        const std::string & text,
        std::vector<llama_token> & out,
        bool add_special,
        bool parse_special
) {
    if (!vocab) return 0;

    int32_t cap = std::max<int32_t>(64, (int32_t) text.size() + 16);
    out.resize((size_t) cap);

    int32_t n = llama_tokenize(
            vocab,
            text.c_str(),
            (int32_t) text.size(),
            out.data(),
            (int32_t) out.size(),
            add_special,
            parse_special
    );

    if (n < 0) {
        cap = -n;
        out.resize((size_t) cap);
        n = llama_tokenize(
                vocab,
                text.c_str(),
                (int32_t) text.size(),
                out.data(),
                (int32_t) out.size(),
                add_special,
                parse_special
        );
    }

    if (n < 0) return 0;
    out.resize((size_t) n);
    return n;
}

static void batch_set_tokens(llama_batch & batch, const llama_token * toks, int32_t n, int32_t start_pos) {
    batch.n_tokens = 0;

    for (int32_t i = 0; i < n; i++) {
        const int32_t j = batch.n_tokens;

        batch.token[j] = toks[i];
        batch.pos[j]   = start_pos + i;

        batch.seq_id[j][0] = 0;
        batch.n_seq_id[j]  = 1;
        batch.logits[j]    = false;

        batch.n_tokens++;
    }
}

static void batch_set_one(llama_batch & batch, llama_token tok, int32_t pos) {
    batch.n_tokens = 1;
    batch.token[0] = tok;
    batch.pos[0]   = pos;

    batch.seq_id[0][0] = 0;
    batch.n_seq_id[0]  = 1;
    batch.logits[0]    = true;
}

static llama_token sample_greedy(llama_context * ctx, int32_t n_vocab) {
    const float * logits = llama_get_logits(ctx);
    if (!logits || n_vocab <= 0) return (llama_token) 0;

    int32_t best_i = 0;
    float best_v = -std::numeric_limits<float>::infinity();

    for (int32_t i = 0; i < n_vocab; i++) {
        const float v = logits[i];
        if (v > best_v) {
            best_v = v;
            best_i = i;
        }
    }
    return (llama_token) best_i;
}

static void append_token_piece(std::string & out, const llama_vocab * vocab, llama_token id) {
    if (!vocab) return;

    char buf[8 * 1024];
    const int32_t n_piece = llama_token_to_piece(
            vocab,
            id,
            buf,
            (int32_t) sizeof(buf),
            0,
            true
    );

    if (n_piece > 0) {
        out.append(buf, buf + n_piece);
    }
}

static bool feed_tokens_ctx(llama_context * ctx, int32_t & cur_pos, const std::vector<llama_token> & tokens) {
    if (!ctx) return false;
    if (tokens.empty()) return true;

    const int32_t n_ctx   = llama_n_ctx(ctx);
    const int32_t n_batch = (int32_t) llama_n_batch(ctx);
    const int32_t total   = (int32_t) tokens.size();

    if (cur_pos + total >= n_ctx - 1) {
        return false;
    }

    // Feed in chunks no larger than n_batch to satisfy llama_decode's assertion.
    llama_batch batch = llama_batch_init(n_batch, 0, 1);

    for (int32_t start = 0; start < total; start += n_batch) {
        const int32_t end   = std::min(start + n_batch, total);
        const int32_t chunk = end - start;

        batch_set_tokens(batch, tokens.data() + start, chunk, cur_pos);
        // Only request logits on the very last token of the entire sequence
        batch.logits[batch.n_tokens - 1] = (end == total);

        const int rc = llama_decode(ctx, batch);
        if (rc != 0) {
            llama_batch_free(batch);
            return false;
        }
        cur_pos += chunk;
    }

    llama_batch_free(batch);
    return true;
}

static bool feed_tokens(const std::vector<llama_token> & tokens) {
    if (!g_ctx || !g_vocab) return false;
    const int32_t before = g_cur_pos;
    const bool ok = feed_tokens_ctx(g_ctx, g_cur_pos, tokens);
    if (ok) {
        g_tokens.insert(g_tokens.end(), tokens.begin(), tokens.end());
    } else {
        // A failed decode may have consumed whole chunks. Drop them so the cache and g_tokens agree.
        llama_memory_seq_rm(llama_get_memory(g_ctx), 0, before, -1);
        g_cur_pos = before;
    }
    return ok;
}

static char * make_c_string(const std::string & s) {
    char * out = (char *) std::malloc(s.size() + 1);
    if (!out) return nullptr;
    std::memcpy(out, s.data(), s.size());
    out[s.size()] = '\0';
    return out;
}

#if defined(__EMSCRIPTEN__)
static void js_emit_done() {
    EM_ASM({
        try {
            if (globalThis.__llamatik_stream_done) {
                globalThis.__llamatik_stream_done();
            }
        } catch (e) {}
    });
}

static void js_emit_error_utf8(const char * utf8) {
    if (!utf8) return;
    EM_ASM({
        try {
            const s = UTF8ToString($0);
            if (globalThis.__llamatik_stream_error) {
                globalThis.__llamatik_stream_error(s);
            } else if (typeof self !== "undefined" && self.postMessage) {
                self.postMessage({ type: "worker-error", message: s });
            } else if (typeof postMessage === "function") {
                postMessage({ type: "worker-error", message: s });
            } else {
                console.error("llamatik error:", s);
            }
        } catch (e) {}
    }, utf8);
}

static void js_emit_token_utf8(const char * utf8) {
    if (!utf8) return;
    EM_ASM({
        try {
            const s = UTF8ToString($0);
            if (globalThis.__llamatik_stream_token) {
                globalThis.__llamatik_stream_token(s);
            }
        } catch (e) {}
    }, utf8);
}
#endif

extern "C" {

EMSCRIPTEN_KEEPALIVE
int llamatik_llama_init_generate(const char * model_path) {
    if (!model_path || !*model_path) return 0;

    destroy_runtime();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(model_path, mparams);
    if (!g_model) return 0;

    g_vocab = llama_model_get_vocab(g_model);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = 4096;
    cparams.n_batch         = 256;
    cparams.n_ubatch        = 64;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        destroy_runtime();
        return 0;
    }

    g_cur_pos = 0;
    g_session_has_prompt = false;
    return 1;
}

EMSCRIPTEN_KEEPALIVE
void llamatik_llama_session_reset() {
    reset_session_state();
}

EMSCRIPTEN_KEEPALIVE
int llamatik_llama_session_prompt(const char * prompt) {
    if (!g_ctx || !g_model || !g_vocab) return 0;

    reset_session_state();

    std::string p = prompt ? prompt : "";
    std::vector<llama_token> tokens;
    const int32_t n = tokenize_dynamic(g_vocab, p, tokens, true, true);
    if (n <= 0) return 0;

    if (!feed_tokens(tokens)) return 0;

    g_session_has_prompt = true;
    return 1;
}

// Continues the conversation with the FULL prompt, like the native generateContinue: the prompt is
// tokenized, the prefix it shares with the cached tokens is kept, and only the rest is decoded. A prompt
// that diverges from the cache (edited history, new chat) is re-decoded from the first difference, and
// one that shares nothing starts fresh.
EMSCRIPTEN_KEEPALIVE
int llamatik_llama_session_continue(const char * prompt) {
    if (!g_ctx || !g_model || !g_vocab) return 0;
    if (!g_session_has_prompt || g_tokens.empty()) {
        return llamatik_llama_session_prompt(prompt);
    }

    std::string p = prompt ? prompt : "";
    std::vector<llama_token> tokens;
    const int32_t n = tokenize_dynamic(g_vocab, p, tokens, true, true);
    if (n <= 0) return 0;

    size_t n_common = 0;
    const size_t max_common = std::min(tokens.size(), g_tokens.size());
    while (n_common < max_common && tokens[n_common] == g_tokens[n_common]) n_common++;

    if (n_common == 0) {
        return llamatik_llama_session_prompt(prompt);
    }
    // Sampling needs logits from a freshly decoded token, so always re-decode at least the last one.
    if (n_common == tokens.size()) n_common--;
    if (n_common == 0) {
        return llamatik_llama_session_prompt(prompt);
    }

    if (n_common < g_tokens.size()) {
        if (!llama_memory_seq_rm(llama_get_memory(g_ctx), 0, (llama_pos) n_common, -1)) {
            // This model's cache cannot drop a tail (recurrent/SWA). Rebuild it.
            return llamatik_llama_session_prompt(prompt);
        }
        g_tokens.resize(n_common);
        g_cur_pos = (int32_t) n_common;
    }

    const std::vector<llama_token> suffix(tokens.begin() + (long) n_common, tokens.end());
    if (!feed_tokens(suffix)) {
        // No room left or the decode failed: start over from the whole prompt.
        return llamatik_llama_session_prompt(prompt);
    }
    return 1;
}

// Saves the generation context's KV state to [path] (a file in the Emscripten FS; the worker
// moves it to IndexedDB). Returns 1 on success.
EMSCRIPTEN_KEEPALIVE
int llamatik_llama_state_save(const char * path) {
    if (!g_ctx || !path || !*path || g_tokens.empty()) return 0;
    // g_tokens always matches the cached positions, so what is saved is exactly what a restore gets back.
    return llama_state_save_file(g_ctx, path, g_tokens.data(), g_tokens.size()) ? 1 : 0;
}

// Restores a state written by llamatik_llama_state_save into the generation context. On failure the
// context is left empty. Returns 1 on success.
EMSCRIPTEN_KEEPALIVE
int llamatik_llama_state_load(const char * path) {
    if (!g_ctx || !path || !*path) return 0;
    reset_session_state();

    g_tokens.resize((size_t) std::max<int32_t>(1, llama_n_ctx(g_ctx)));
    size_t n_tokens = 0;
    if (!llama_state_load_file(g_ctx, path, g_tokens.data(), g_tokens.size(), &n_tokens) || n_tokens == 0) {
        reset_session_state();
        return 0;
    }
    g_tokens.resize(n_tokens);

    // The cache must hold exactly the restored tokens, otherwise later prefix matching would be wrong.
    if (llama_memory_seq_pos_max(llama_get_memory(g_ctx), 0) + 1 != (llama_pos) n_tokens) {
        reset_session_state();
        return 0;
    }
    g_cur_pos = (int32_t) n_tokens;
    g_session_has_prompt = true;
    return 1;
}

EMSCRIPTEN_KEEPALIVE
char * llamatik_llama_generate(const char * prompt) {
    if (!g_ctx || !g_model || !g_vocab) {
        return make_c_string("Model not initialized");
    }

    if (!llamatik_llama_session_prompt(prompt)) {
        return make_c_string("Prompt decode failed");
    }

    const int32_t n_vocab = llama_vocab_n_tokens(g_vocab);
    const llama_token eos = llama_vocab_eos(g_vocab);
    const int32_t n_ctx   = llama_n_ctx(g_ctx);

    const int max_new_tokens = 256;
    std::string output;

    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens; i++) {
        const llama_token id = sample_greedy(g_ctx, n_vocab);
        if (id == eos) break;
        if (g_cur_pos >= n_ctx - 1) break;

        append_token_piece(output, g_vocab, id);

        batch_set_one(batch, id, g_cur_pos);
        if (llama_decode(g_ctx, batch) != 0) {
            break;
        }
        g_tokens.push_back(id);
        g_cur_pos++;
    }

    llama_batch_free(batch);
    return make_c_string(output);
}

EMSCRIPTEN_KEEPALIVE
char * llamatik_llama_generate_continue(const char * prompt) {
    if (!g_ctx || !g_model || !g_vocab) {
        return make_c_string("Model not initialized");
    }

    const int ok = g_session_has_prompt
            ? llamatik_llama_session_continue(prompt)
            : llamatik_llama_session_prompt(prompt);

    if (!ok) {
        return make_c_string("Continue decode failed");
    }

    const int32_t n_vocab = llama_vocab_n_tokens(g_vocab);
    const llama_token eos = llama_vocab_eos(g_vocab);
    const int32_t n_ctx   = llama_n_ctx(g_ctx);

    const int max_new_tokens = 256;
    std::string output;

    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens; i++) {
        const llama_token id = sample_greedy(g_ctx, n_vocab);
        if (id == eos) break;
        if (g_cur_pos >= n_ctx - 1) break;

        append_token_piece(output, g_vocab, id);

        batch_set_one(batch, id, g_cur_pos);
        if (llama_decode(g_ctx, batch) != 0) {
            break;
        }
        g_tokens.push_back(id);
        g_cur_pos++;
    }

    llama_batch_free(batch);
    g_session_has_prompt = true;
    return make_c_string(output);
}

EMSCRIPTEN_KEEPALIVE
void llamatik_free_string(char * p) {
    free_if(p);
}

EMSCRIPTEN_KEEPALIVE
void llamatik_llama_generate_stream(const char * prompt) {
#if !defined(__EMSCRIPTEN__)
    (void) prompt;
    return;
#else
    if (!g_ctx || !g_model || !g_vocab) {
        js_emit_error_utf8("Model not initialized");
        js_emit_done();
        return;
    }

    if (!llamatik_llama_session_prompt(prompt)) {
        js_emit_error_utf8("Prompt decode failed");
        js_emit_done();
        return;
    }

    const int32_t n_vocab = llama_vocab_n_tokens(g_vocab);
    const llama_token eos = llama_vocab_eos(g_vocab);
    const int32_t n_ctx   = llama_n_ctx(g_ctx);

    const int max_new_tokens = 256;
    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens; i++) {
        const llama_token id = sample_greedy(g_ctx, n_vocab);
        if (id == eos) break;
        if (g_cur_pos >= n_ctx - 1) break;

        char buf[8 * 1024];
        const int32_t n_piece = llama_token_to_piece(
            g_vocab,
            id,
            buf,
            (int32_t) sizeof(buf),
            0,
            true
        );

        if (n_piece > 0) {
            if (n_piece < (int32_t) sizeof(buf)) buf[n_piece] = '\0';
            else buf[sizeof(buf) - 1] = '\0';
            js_emit_token_utf8(buf);
        }

        batch_set_one(batch, id, g_cur_pos);
        if (llama_decode(g_ctx, batch) != 0) {
            js_emit_error_utf8("Decode failed during generation");
            break;
        }
        g_tokens.push_back(id);
        g_cur_pos++;
    }

    llama_batch_free(batch);
    g_session_has_prompt = true;
    js_emit_done();
#endif
}

EMSCRIPTEN_KEEPALIVE
void llamatik_llama_generate_continue_stream(const char * prompt) {
#if !defined(__EMSCRIPTEN__)
    (void) prompt;
    return;
#else
    if (!g_ctx || !g_model || !g_vocab) {
        js_emit_error_utf8("Model not initialized");
        js_emit_done();
        return;
    }

    const int ok = g_session_has_prompt
        ? llamatik_llama_session_continue(prompt)
        : llamatik_llama_session_prompt(prompt);

    if (!ok) {
        js_emit_error_utf8("Continue decode failed");
        js_emit_done();
        return;
    }

    const int32_t n_vocab = llama_vocab_n_tokens(g_vocab);
    const llama_token eos = llama_vocab_eos(g_vocab);
    const int32_t n_ctx   = llama_n_ctx(g_ctx);

    const int max_new_tokens = 256;
    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens; i++) {
        const llama_token id = sample_greedy(g_ctx, n_vocab);
        if (id == eos) break;
        if (g_cur_pos >= n_ctx - 1) break;

        char buf[8 * 1024];
        const int32_t n_piece = llama_token_to_piece(
            g_vocab,
            id,
            buf,
            (int32_t) sizeof(buf),
            0,
            true
        );

        if (n_piece > 0) {
            if (n_piece < (int32_t) sizeof(buf)) buf[n_piece] = '\0';
            else buf[sizeof(buf) - 1] = '\0';
            js_emit_token_utf8(buf);
        }

        batch_set_one(batch, id, g_cur_pos);
        if (llama_decode(g_ctx, batch) != 0) {
            js_emit_error_utf8("Decode failed during generation");
            break;
        }
        g_tokens.push_back(id);
        g_cur_pos++;
    }

    llama_batch_free(batch);
    g_session_has_prompt = true;
    js_emit_done();
#endif
}

// -----------------------------------------------------------------------
// Multi-session API (LlamaSession on WASM)
//
// The WASM runtime is single-threaded, so sessions are isolated (own KV cache) but their
// requests are serialized by the worker; they never run at the same instant.
// -----------------------------------------------------------------------

EMSCRIPTEN_KEEPALIVE
int llamatik_session_create(int id) {
    if (!g_model || id <= 0 || g_sessions.count(id)) return 0;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = 4096;
    cparams.n_batch         = 256;
    cparams.n_ubatch        = 64;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;

    llama_context * ctx = llama_init_from_model(g_model, cparams);
    if (!ctx) return 0;

    WasmSession ss;
    ss.ctx = ctx;
    g_sessions[id] = ss;
    return 1;
}

EMSCRIPTEN_KEEPALIVE
void llamatik_session_close(int id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end()) return;
    if (it->second.ctx) llama_free(it->second.ctx);
    g_sessions.erase(it);
}

EMSCRIPTEN_KEEPALIVE
void llamatik_session_reset(int id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end()) return;
    llama_memory_clear(llama_get_memory(it->second.ctx), false);
    it->second.cur_pos = 0;
    it->second.has_prompt = false;
}

// Returns the number of tokens in the session's KV cache, or -1 for an unknown session.
EMSCRIPTEN_KEEPALIVE
int llamatik_session_token_count(int id) {
    auto it = g_sessions.find(id);
    return it == g_sessions.end() ? -1 : (int) it->second.cur_pos;
}

// 1 if the session's KV cache supports shifting (needed by discard), else 0.
EMSCRIPTEN_KEEPALIVE
int llamatik_session_can_shift(int id) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end()) return 0;
    return llama_memory_can_shift(llama_get_memory(it->second.ctx)) ? 1 : 0;
}

// Removes tokens [keep, keep + count) and shifts the rest down. Returns 1 on success, else 0
// (session unchanged).
EMSCRIPTEN_KEEPALIVE
int llamatik_session_discard(int id, int keep, int count) {
    auto it = g_sessions.find(id);
    if (it == g_sessions.end()) return 0;
    WasmSession & ss = it->second;

    if (keep < 0 || count <= 0) return 0;
    if ((long long) keep + count > ss.cur_pos) return 0;

    llama_memory_t mem = llama_get_memory(ss.ctx);
    if (!llama_memory_can_shift(mem)) return 0;

    const int from = keep + count;
    if (!llama_memory_seq_rm(mem, 0, keep, from)) return 0;
    llama_memory_seq_add(mem, 0, from, -1, -count);
    ss.cur_pos -= count;
    return 1;
}

// Appends [prompt] to the session's KV cache and streams the reply through the JS callbacks.
// The first call on a fresh session adds BOS; later calls only append.
EMSCRIPTEN_KEEPALIVE
void llamatik_session_stream(int id, const char * prompt) {
#if !defined(__EMSCRIPTEN__)
    (void) id; (void) prompt;
    return;
#else
    auto it = g_sessions.find(id);
    if (it == g_sessions.end() || !g_model || !g_vocab) {
        js_emit_error_utf8("session not valid");
        js_emit_done();
        return;
    }
    WasmSession & ss = it->second;

    std::vector<llama_token> tokens;
    const int32_t n = tokenize_dynamic(g_vocab, prompt ? prompt : "", tokens, !ss.has_prompt, true);
    if (n <= 0) {
        js_emit_error_utf8("tokenization failed");
        js_emit_done();
        return;
    }

    const int32_t n_ctx = llama_n_ctx(ss.ctx);
    const int32_t safety = 16;
    if (ss.cur_pos + n >= n_ctx - safety) {
        llama_memory_clear(llama_get_memory(ss.ctx), false);
        ss.cur_pos = 0;
        ss.has_prompt = false;
        js_emit_error_utf8("context full, session reset");
        js_emit_done();
        return;
    }

    if (!feed_tokens_ctx(ss.ctx, ss.cur_pos, tokens)) {
        js_emit_error_utf8("llama_decode failed on prompt");
        js_emit_done();
        return;
    }
    ss.has_prompt = true;

    const int32_t n_vocab = llama_vocab_n_tokens(g_vocab);
    const int max_new_tokens = 256;
    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens; i++) {
        const llama_token tok = sample_greedy(ss.ctx, n_vocab);
        if (llama_vocab_is_eog(g_vocab, tok)) break;
        if (ss.cur_pos >= n_ctx - 1) break;

        char buf[8 * 1024];
        const int32_t n_piece = llama_token_to_piece(g_vocab, tok, buf, (int32_t) sizeof(buf), 0, true);
        if (n_piece > 0) {
            if (n_piece < (int32_t) sizeof(buf)) buf[n_piece] = '\0';
            else buf[sizeof(buf) - 1] = '\0';
            js_emit_token_utf8(buf);
        }

        batch_set_one(batch, tok, ss.cur_pos);
        if (llama_decode(ss.ctx, batch) != 0) {
            js_emit_error_utf8("Decode failed during generation");
            break;
        }
        ss.cur_pos++;
    }

    llama_batch_free(batch);
    js_emit_done();
#endif
}


// -----------------------------------------------------------------------
// VLM (multimodal) API
// -----------------------------------------------------------------------
#if defined(LLAMATIK_HAS_MTMD) && defined(__EMSCRIPTEN__)

static llama_model   * g_vlm_model = nullptr;
static llama_context * g_vlm_ctx   = nullptr;
static mtmd_context  * g_vlm_mtmd  = nullptr;
static bool            g_vlm_cancel = false;

static void destroy_vlm_runtime() {
    if (g_vlm_mtmd)  { mtmd_free(g_vlm_mtmd);         g_vlm_mtmd  = nullptr; }
    if (g_vlm_ctx)   { llama_free(g_vlm_ctx);          g_vlm_ctx   = nullptr; }
    if (g_vlm_model) { llama_model_free(g_vlm_model);  g_vlm_model = nullptr; }
}

EMSCRIPTEN_KEEPALIVE
int llamatik_vlm_init(const char * model_path, const char * mmproj_path) {
    if (!model_path || !*model_path || !mmproj_path || !*mmproj_path) return 0;

    destroy_vlm_runtime();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    g_vlm_model = llama_model_load_from_file(model_path, mparams);
    if (!g_vlm_model) return 0;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = 8192;
    cparams.n_batch         = 256;
    cparams.n_ubatch        = 64;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
    g_vlm_ctx = llama_init_from_model(g_vlm_model, cparams);
    if (!g_vlm_ctx) { destroy_vlm_runtime(); return 0; }

    mtmd_context_params mctx_params = mtmd_context_params_default();
    mctx_params.use_gpu = false;
    mctx_params.print_timings = false;
    g_vlm_mtmd = mtmd_init_from_file(mmproj_path, g_vlm_model, mctx_params);
    if (!g_vlm_mtmd) { destroy_vlm_runtime(); return 0; }

    g_vlm_cancel = false;
    return 1;
}

EMSCRIPTEN_KEEPALIVE
void llamatik_vlm_analyze_stream(const uint8_t * image_bytes, int image_len, const char * prompt) {
    if (!g_vlm_ctx || !g_vlm_model || !g_vlm_mtmd) {
        js_emit_error_utf8("VLM model not initialized");
        js_emit_done();
        return;
    }
    if (!image_bytes || image_len <= 0 || !prompt) {
        js_emit_error_utf8("Invalid VLM arguments");
        js_emit_done();
        return;
    }

    g_vlm_cancel = false;

    struct mtmd_helper_bitmap_wrapper bitmap_wrapper = mtmd_helper_bitmap_init_from_buf(g_vlm_mtmd, image_bytes, (size_t) image_len, false, mtmd_helper_init_opt_default());
    mtmd_bitmap * bitmap = bitmap_wrapper.bitmap;
    if (!bitmap) {
        js_emit_error_utf8("Failed to decode image");
        js_emit_done();
        return;
    }

    mtmd_input_text txt{};
    txt.text = prompt;
    txt.text_len = std::strlen(prompt);
    txt.add_special = true;
    txt.parse_special = true;

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bitmaps[1] = { bitmap };
    int tok_rc = mtmd_tokenize(g_vlm_mtmd, chunks, &txt, bitmaps, 1);
    if (tok_rc != 0) {
        mtmd_bitmap_free(bitmap);
        mtmd_input_chunks_free(chunks);
        js_emit_error_utf8("VLM tokenization failed");
        js_emit_done();
        return;
    }

    llama_memory_clear(llama_get_memory(g_vlm_ctx), false);

    llama_pos n_past = 0;
    int eval_rc = mtmd_helper_eval_chunks(g_vlm_mtmd, g_vlm_ctx, chunks, n_past, 0, 256, true, &n_past);
    mtmd_bitmap_free(bitmap);
    mtmd_input_chunks_free(chunks);

    if (eval_rc != 0) {
        js_emit_error_utf8("VLM prefill failed");
        js_emit_done();
        return;
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_vlm_model);
    const llama_token eos = llama_vocab_eos(vocab);
    const int32_t n_ctx  = llama_n_ctx(g_vlm_ctx);
    const int max_new_tokens = 640;

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch batch = llama_batch_init(1, 0, 1);

    for (int i = 0; i < max_new_tokens && !g_vlm_cancel; i++) {
        const llama_token id = llama_sampler_sample(smpl, g_vlm_ctx, -1);
        llama_sampler_accept(smpl, id);

        if (id == eos || llama_vocab_is_eog(vocab, id)) break;
        if (n_past >= n_ctx - 1) break;

        char buf[8 * 1024];
        const int32_t n_piece = llama_token_to_piece(vocab, id, buf, (int32_t) sizeof(buf), 0, true);
        if (n_piece > 0) {
            if (n_piece < (int32_t) sizeof(buf)) buf[n_piece] = '\0';
            else buf[sizeof(buf) - 1] = '\0';
            js_emit_token_utf8(buf);
        }

        batch_set_one(batch, id, n_past);
        if (llama_decode(g_vlm_ctx, batch) != 0) break;
        n_past++;
    }

    llama_batch_free(batch);
    llama_sampler_free(smpl);
    js_emit_done();
}

EMSCRIPTEN_KEEPALIVE
void llamatik_vlm_cancel() {
    g_vlm_cancel = true;
}

EMSCRIPTEN_KEEPALIVE
void llamatik_vlm_release() {
    destroy_vlm_runtime();
}

#endif // LLAMATIK_HAS_MTMD && __EMSCRIPTEN__

} // extern "C"
