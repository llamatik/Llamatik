#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>
#include <limits>
#include <algorithm>
#include <unordered_map>
#include <map>
#include <memory>

#include "llama.h"
#include "gguf.h"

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

// Owns a batch from llama_batch_init and frees it on every return path.
struct OwnedBatch {
    llama_batch batch;
    OwnedBatch(int32_t n_tokens, int32_t embd, int32_t n_seq_max)
        : batch(llama_batch_init(n_tokens, embd, n_seq_max)) {}
    ~OwnedBatch() { llama_batch_free(batch); }
    OwnedBatch(const OwnedBatch &) = delete;
    OwnedBatch & operator=(const OwnedBatch &) = delete;
};

// True when `path` opens as a GGUF file. Only the header and metadata are read, so a missing or
// corrupt file is caught before the loaded model is freed. The new model is not loaded next to the
// old one: the wasm heap is capped at 2 GB, and holding two models would make a switch fail that
// fits when the old model is freed first.
static bool is_readable_gguf(const char * path) {
    gguf_init_params params = { /*no_alloc =*/ true, /*ctx =*/ nullptr };
    gguf_context * ctx = gguf_init_from_file(path, params);
    if (!ctx) return false;
    gguf_free(ctx);
    return true;
}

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

// LoRA adapters, keyed by a handle the caller (the JS worker) picks so Kotlin can hand it out synchronously.
// They belong to g_model and are freed with it, so a model reload only needs the bookkeeping dropped.
struct WasmLora {
    llama_adapter_lora * adapter = nullptr;
    float scale = 1.0f;
};
static std::map<int, WasmLora> g_lora;

static void free_all_sessions() {
    for (auto & kv : g_sessions) {
        if (kv.second.ctx) llama_free(kv.second.ctx);
    }
    g_sessions.clear();
}

static void destroy_runtime() {
    free_all_sessions();
    g_lora.clear();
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

// Applies the active adapter set (scale != 0) to [c].
static void lora_apply_ctx(llama_context * c) {
    if (!c) return;
    std::vector<llama_adapter_lora *> adapters;
    std::vector<float> scales;
    for (const auto & kv : g_lora) {
        if (kv.second.scale == 0.0f) continue;
        adapters.push_back(kv.second.adapter);
        scales.push_back(kv.second.scale);
    }
    llama_set_adapters_lora(c, adapters.empty() ? nullptr : adapters.data(), adapters.size(),
                            scales.empty() ? nullptr : scales.data());
}

// Re-applies the adapter set to the main context and every session and drops their cached KV state,
// which was computed with the previous weights. The worker never calls this during a generation.
static void lora_apply_all_and_reset_kv() {
    lora_apply_ctx(g_ctx);
    reset_session_state();
    for (auto & kv : g_sessions) {
        WasmSession & ss = kv.second;
        if (!ss.ctx) continue;
        lora_apply_ctx(ss.ctx);
        llama_memory_clear(llama_get_memory(ss.ctx), false);
        ss.cur_pos = 0;
        ss.has_prompt = false;
    }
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
    OwnedBatch owned_batch(n_batch, 0, 1);
    llama_batch & batch = owned_batch.batch;

    for (int32_t start = 0; start < total; start += n_batch) {
        const int32_t end   = std::min(start + n_batch, total);
        const int32_t chunk = end - start;

        batch_set_tokens(batch, tokens.data() + start, chunk, cur_pos);
        // Only request logits on the very last token of the entire sequence
        batch.logits[batch.n_tokens - 1] = (end == total);

        const int rc = llama_decode(ctx, batch);
        if (rc != 0) {
            return false;
        }
        cur_pos += chunk;
    }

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
#else
static void js_emit_done() {}
static void js_emit_error_utf8(const char *) {}
static void js_emit_token_utf8(const char *) {}
#endif

// ------------------------------------------------------------------
// Generation engine
//
// One incremental generator serves the main context and every LlamaSession. The JS worker drives it:
//   gen_begin  -> tokenizes, keeps whatever the cache already holds, queues the prompt tokens
//   gen_step   -> decodes ONE prompt chunk, or samples/decodes up to `budget` tokens
//   gen_finish -> ends the job (also used to cancel)
// Between steps the worker yields to its event loop, so a stop request can arrive while a reply is
// being generated. Sampling, stop handling and output cleanup follow the native llama_embed.cpp.
// ------------------------------------------------------------------

struct GenParams {
    float temperature    = 0.7f;
    int   max_tokens     = 1024;
    float top_p          = 0.95f;
    int   top_k          = 40;
    float repeat_penalty = 1.1f;
};
static GenParams g_params;

// Context settings applied the next time the model is initialised (and to new sessions).
static int g_cfg_n_ctx   = 4096;
static int g_cfg_n_batch = 256;

static std::string to_lower_str(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) { return (char) std::tolower(c); });
    return s;
}

// A tag a model emits as a chat-template control token (not content): <|im_start|>, <start_of_turn>, <s>, ...
static bool is_control_token_tag(const std::string & tag) {
    if (tag.size() >= 4 && tag.compare(0, 2, "<|") == 0 && tag.compare(tag.size() - 2, 2, "|>") == 0) return true;
    const std::string t = to_lower_str(tag);
    for (const char * known : {"<s>", "</s>", "<bos>", "<eos>", "<pad>", "<unk>", "<start_of_turn>", "<end_of_turn>",
                               "<turn|>", "<|turn>", "<start_of_image>", "<end_of_image>"}) {
        if (t == known) return true;
    }
    return false;
}

// Where a reply really begins: skips leaked control tokens and "assistant:"-style role labels. Returns
// npos while it cannot tell yet. Same rules as the native build.
static size_t find_stream_start(const std::string & s) {
    size_t i = 0;
    auto is_space  = [](char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; };
    auto starts_ci = [&](size_t pos, const char * w) -> bool {
        const size_t n = std::strlen(w);
        if (pos + n > s.size()) return false;
        for (size_t k = 0; k < n; ++k) {
            if (std::tolower((unsigned char) s[pos + k]) != std::tolower((unsigned char) w[k])) return false;
        }
        return true;
    };
    auto is_prefix_ci = [&](size_t pos, const char * w) -> bool {
        const size_t n = std::strlen(w), len = std::min(n, s.size() - pos);
        for (size_t k = 0; k < len; ++k) {
            if (std::tolower((unsigned char) s[pos + k]) != std::tolower((unsigned char) w[k])) return false;
        }
        return true;
    };
    while (i < s.size() && is_space(s[i])) ++i;
    while (i < s.size()) {
        if (s[i] == '<') {
            const size_t gt = s.find('>', i + 1), nl = s.find('\n', i);
            if (gt == std::string::npos || (nl != std::string::npos && nl < gt)) return std::string::npos;
            // Only leaked control tokens are skipped; any other tag is real output.
            if (!is_control_token_tag(s.substr(i, gt - i + 1))) return i;
            i = gt + 1;
            while (i < s.size() && is_space(s[i])) ++i;
            continue;
        }
        if (is_prefix_ci(i, "assistant") || is_prefix_ci(i, "user") ||
                is_prefix_ci(i, "system") || is_prefix_ci(i, "answer")) {
            if (!(starts_ci(i, "assistant") || starts_ci(i, "user") ||
                    starts_ci(i, "system") || starts_ci(i, "answer"))) {
                return std::string::npos;
            }
            size_t j = i;
            while (j < s.size() && std::isalpha((unsigned char) s[j])) ++j;
            if (j >= s.size()) return std::string::npos;
            if (s[j] == ':') {
                ++j;
                while (j < s.size() && (s[j] == ' ' || s[j] == '\t')) ++j;
                if (j < s.size() && s[j] == '\n') {
                    ++j;
                    while (j < s.size() && is_space(s[j])) ++j;
                }
                i = j;
                continue;
            }
            return i;
        }
        return i;
    }
    return std::string::npos;
}

// Length of the longest prefix of [s] that does not end in the middle of a UTF-8 character.
static size_t utf8_complete_len(const std::string & s) {
    size_t i = s.size();
    size_t back = 0;
    while (i > 0 && back < 4) {
        const unsigned char c = (unsigned char) s[i - 1];
        ++back;
        if ((c & 0xC0) == 0x80) { --i; continue; }          // continuation byte: keep looking back
        size_t need = 1;
        if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return (back >= need) ? s.size() : i - 1;
    }
    return s.size();
}

static bool looks_like_chat_formatted_prompt(const std::string & prompt) {
    const std::string low = to_lower_str(prompt);
    for (const char * marker : {"<start_of_turn>", "<end_of_turn>", "<|turn>", "<turn|>", "<|start_header_id|>",
                                "<|end_header_id|>", "<|eot_id|>", "<|im_start|>", "assistant\n", "user\n"}) {
        if (low.find(marker) != std::string::npos) return true;
    }
    return false;
}

// Renders [system]/[user] with the model's own chat template, if it has one this build understands.
static bool apply_model_chat_template(const std::string & system, const std::string & user, std::string & out) {
    if (!g_model) return false;
    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    if (!tmpl) return false;

    std::vector<llama_chat_message> chat;
    if (!system.empty()) chat.push_back({"system", system.c_str()});
    if (!user.empty())   chat.push_back({"user",   user.c_str()});
    if (chat.empty()) return false;

    const int32_t needed = llama_chat_apply_template(tmpl, chat.data(), chat.size(), true, nullptr, -1);
    if (needed < 0) return false;
    out.resize((size_t) needed);
    llama_chat_apply_template(tmpl, chat.data(), chat.size(), true, &out[0], needed);
    return true;
}

static std::string build_chat_prompt(const std::string & system, const std::string & context, const std::string & user) {
    std::string user_turn;
    if (!context.empty()) {
        user_turn += "CONTEXT:\n" + context + "\n\nQUESTION:\n";
    }
    user_turn += user;

    std::string wrapped;
    if (apply_model_chat_template(system, user_turn, wrapped)) return wrapped;

    std::string p;
    if (!system.empty()) p += "<start_of_turn>system\n" + system + "\n<end_of_turn>\n";
    p += "<start_of_turn>user\n" + user_turn + "\n<end_of_turn>\n<start_of_turn>assistant\n";
    return p;
}

// Generic JSON grammar (llama.cpp's json.gbnf, allowing an object or an array at the top).
// The JSON schema converter is not part of the WASM build, so the output is valid JSON but
// the schema is only given to the model as text, not enforced.
static const char * const k_json_grammar = R"GBNF(
root   ::= object | array
value  ::= object | array | string | number | ("true" | "false" | "null") ws
object ::= "{" ws ( string ":" ws value ("," ws string ":" ws value)* )? "}" ws
array  ::= "[" ws ( value ("," ws value)* )? "]" ws
string ::= "\"" ( [^"\\\x7F\x00-\x1F] | "\\" (["\\bfnrt] | "u" [0-9a-fA-F]{4}) )* "\"" ws
number ::= ("-"? ([0-9] | [1-9] [0-9]{0,15})) ("." [0-9]+)? ([eE] [-+]? [0-9] [1-9]{0,15})? ws
ws ::= | " " | "\n" [ \t]{0,20}
)GBNF";

struct GenJob {
    bool active = false;
    int  session_id = 0;                          // 0 = the main context
    llama_context * ctx = nullptr;
    int32_t * cur_pos = nullptr;                  // points at g_cur_pos or the session's position
    std::vector<llama_token> * cache = nullptr;   // token list of the main context; null for sessions
    bool * has_prompt = nullptr;
    std::vector<llama_token> pending;             // prompt tokens still to decode
    size_t pending_off = 0;
    llama_sampler * sampler = nullptr;
    int generated = 0;
    int max_new = 0;
    // Output assembly
    std::string head;                             // text held until the real start of the reply is known
    bool started = false;
    std::string utf8_tail;                        // bytes of a character that is not complete yet
    std::string * collect = nullptr;              // when set, text is collected instead of emitted
};
static GenJob g_job;

static void job_emit_text(GenJob & j, const std::string & text) {
    if (text.empty()) return;
    if (j.collect) { j.collect->append(text); return; }
    js_emit_token_utf8(text.c_str());
}

// Sends [bytes] on, holding back an incomplete trailing UTF-8 character so no token is split mid-character.
static void job_emit_bytes(GenJob & j, const std::string & bytes) {
    j.utf8_tail += bytes;
    const size_t n = utf8_complete_len(j.utf8_tail);
    if (n == 0) return;
    job_emit_text(j, j.utf8_tail.substr(0, n));
    j.utf8_tail.erase(0, n);
}

static void job_feed(GenJob & j, const std::string & piece) {
    if (piece.empty()) return;
    if (j.started) { job_emit_bytes(j, piece); return; }
    j.head += piece;
    const size_t st = find_stream_start(j.head);
    if (st == std::string::npos) return;
    j.started = true;
    job_emit_bytes(j, j.head.substr(st));
    j.head.clear();
}

static void job_flush(GenJob & j) {
    if (!j.started && !j.head.empty()) {
        const size_t st = find_stream_start(j.head);
        if (st != std::string::npos) job_emit_bytes(j, j.head.substr(st));
    }
    j.head.clear();
    j.utf8_tail.clear();   // a character left incomplete by the end of the reply is dropped
}

static void job_end() {
    if (g_job.sampler) llama_sampler_free(g_job.sampler);
    g_job = GenJob();
}

static void job_finish() {
    if (!g_job.active) return;
    job_flush(g_job);
    job_end();
}

static void job_fail(const char * message) {
    js_emit_error_utf8(message);
    job_end();
}

static llama_sampler * make_sampler(const char * grammar) {
    llama_sampler * s = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!s) return nullptr;
    if (grammar && *grammar) {
        llama_sampler * g = llama_sampler_init_grammar(g_vocab, grammar, "root");
        if (!g) { llama_sampler_free(s); return nullptr; }
        llama_sampler_chain_add(s, g);
    }
    llama_sampler_chain_add(s, llama_sampler_init_penalties(llama_vocab_n_tokens(g_vocab), -1, g_params.repeat_penalty, 0.0f, 0.10f));
    llama_sampler_chain_add(s, llama_sampler_init_top_k(g_params.top_k));
    llama_sampler_chain_add(s, llama_sampler_init_top_p(g_params.top_p, 1));
    llama_sampler_chain_add(s, llama_sampler_init_temp(g_params.temperature));
    llama_sampler_chain_add(s, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    return s;
}

// Keeps the last [keep] tokens (the end of the conversation matters most), as the native build does.
static void keep_tail(std::vector<llama_token> & tokens, size_t keep) {
    if (tokens.size() <= keep) return;
    tokens.erase(tokens.begin(), tokens.end() - (long) keep);
}

// mode 0: start from an empty context with [prompt]. mode 1: continue with the full prompt of the
// conversation so far (main context: only what differs from the cache is decoded; session: [prompt] is
// appended after what the session already holds). Returns 1 when generation is ready to step.
static int gen_begin(int session_id, int mode, const std::string & prompt_in, const char * grammar) {
    job_end();
    if (!g_model || !g_vocab || !g_ctx) { js_emit_error_utf8("generator not ready"); return 0; }

    GenJob & j = g_job;
    j.session_id = session_id;
    const int32_t safety = 16;

    if (session_id > 0) {
        auto it = g_sessions.find(session_id);
        if (it == g_sessions.end() || !it->second.ctx) { js_emit_error_utf8("session not valid"); return 0; }
        WasmSession & ss = it->second;
        j.ctx = ss.ctx;
        j.cur_pos = &ss.cur_pos;
        j.has_prompt = &ss.has_prompt;

        if (tokenize_dynamic(g_vocab, prompt_in, j.pending, !ss.has_prompt, true) <= 0) {
            job_fail("tokenization failed");
            return 0;
        }
        const int32_t n_ctx = llama_n_ctx(ss.ctx);
        if (ss.cur_pos + (int32_t) j.pending.size() >= n_ctx - safety) {
            llama_memory_clear(llama_get_memory(ss.ctx), false);
            ss.cur_pos = 0;
            ss.has_prompt = false;
            job_fail("context full, session reset");
            return 0;
        }
    } else {
        j.ctx = g_ctx;
        j.cur_pos = &g_cur_pos;
        j.cache = &g_tokens;
        j.has_prompt = &g_session_has_prompt;

        std::string prompt = prompt_in;
        if (mode == 0 && !looks_like_chat_formatted_prompt(prompt)) {
            // A plain question: let the model's chat template turn it into a turn, as the native build does.
            std::string wrapped;
            if (!apply_model_chat_template("", prompt, wrapped)) {
                wrapped = "Question:\n" + prompt + "\n\nAnswer:\n";
            }
            prompt = wrapped;
        }

        std::vector<llama_token> tokens;
        if (tokenize_dynamic(g_vocab, prompt, tokens, true, true) <= 0) {
            job_fail("tokenize failed");
            return 0;
        }

        const int32_t n_ctx = llama_n_ctx(g_ctx);
        // Leave room for the reply: a prompt that fills the context would produce nothing.
        const size_t room = (size_t) std::max<int32_t>(
                64, n_ctx - safety - std::min<int32_t>(g_params.max_tokens, n_ctx / 4));

        size_t n_common = 0;
        if (mode == 1 && *j.has_prompt && !g_tokens.empty() && tokens.size() <= room) {
            const size_t max_common = std::min(tokens.size(), g_tokens.size());
            while (n_common < max_common && tokens[n_common] == g_tokens[n_common]) n_common++;
            // Sampling needs logits from a freshly decoded token, so re-decode at least the last one.
            if (n_common == tokens.size()) n_common--;
        }
        if (n_common > 0 && n_common < g_tokens.size()) {
            if (llama_memory_seq_rm(llama_get_memory(g_ctx), 0, (llama_pos) n_common, -1)) {
                g_tokens.resize(n_common);
                g_cur_pos = (int32_t) n_common;
            } else {
                n_common = 0;   // this model's cache cannot drop a tail (recurrent/SWA): rebuild it
            }
        }
        if (n_common == 0) {
            reset_session_state();
            keep_tail(tokens, room);
        }
        j.pending.assign(tokens.begin() + (long) n_common, tokens.end());
        *j.has_prompt = true;
    }

    j.sampler = make_sampler(grammar);
    if (!j.sampler) { job_fail("sampler init failed"); return 0; }

    const int32_t n_ctx = llama_n_ctx(j.ctx);
    const int32_t remaining = n_ctx - (*j.cur_pos + (int32_t) j.pending.size()) - safety;
    j.max_new = std::max<int32_t>(0, std::min<int32_t>(remaining, g_params.max_tokens));
    j.active = true;
    return 1;
}

static bool is_control_piece(const char * piece) {
    for (const char * stop : {"<|eot_id|>", "<end_of_turn>", "</s>", "<start_of_turn>", "<turn|>", "<|turn>"}) {
        if (std::strcmp(piece, stop) == 0) return true;
    }
    return false;
}

// Rolls the main context back to [before] positions after a failed decode.
static void job_rollback(GenJob & j, int32_t before) {
    llama_memory_seq_rm(llama_get_memory(j.ctx), 0, before, -1);
    *j.cur_pos = before;
    if (j.cache && (int32_t) j.cache->size() > before) j.cache->resize((size_t) before);
}

// Returns 1 while there is more to do, 0 once the reply is complete (or a failure was reported).
static int gen_step(int budget) {
    GenJob & j = g_job;
    if (!j.active) return 0;
    if (budget < 1) budget = 1;

    // 1) Prompt: one chunk per step, so a long prompt can still be cancelled between chunks.
    if (j.pending_off < j.pending.size()) {
        const int32_t n_batch = (int32_t) llama_n_batch(j.ctx);
        const size_t chunk = std::min<size_t>((size_t) n_batch, j.pending.size() - j.pending_off);
        const bool last = (j.pending_off + chunk == j.pending.size());
        const int32_t before = *j.cur_pos;

        OwnedBatch owned_batch(n_batch, 0, 1);
        llama_batch & batch = owned_batch.batch;
        batch_set_tokens(batch, j.pending.data() + j.pending_off, (int32_t) chunk, before);
        batch.logits[batch.n_tokens - 1] = last;
        const int rc = llama_decode(j.ctx, batch);

        if (rc != 0) {
            job_rollback(j, before);
            job_fail("llama_decode failed on prompt");
            return 0;
        }
        *j.cur_pos += (int32_t) chunk;
        *j.has_prompt = true;
        if (j.cache) j.cache->insert(j.cache->end(), j.pending.begin() + (long) j.pending_off,
                                     j.pending.begin() + (long) (j.pending_off + chunk));
        j.pending_off += chunk;
        return 1;
    }

    // 2) Reply: sample, decode and emit up to [budget] tokens.
    const int32_t n_ctx = llama_n_ctx(j.ctx);
    for (int b = 0; b < budget; ++b) {
        if (j.generated >= j.max_new) { job_finish(); return 0; }

        const llama_token tok = llama_sampler_sample(j.sampler, j.ctx, -1);
        if (tok < 0 || llama_vocab_is_eog(g_vocab, tok)) { job_finish(); return 0; }

        char piece[256];
        const int n_special = llama_token_to_piece(g_vocab, tok, piece, (int) sizeof(piece) - 1, 0, true);
        if (n_special > 0) {
            piece[n_special] = '\0';
            if (is_control_piece(piece)) { job_finish(); return 0; }
        }
        if (*j.cur_pos >= n_ctx - 1) { job_finish(); return 0; }

        OwnedBatch owned_batch(1, 0, 1);
        llama_batch & batch = owned_batch.batch;
        batch_set_one(batch, tok, *j.cur_pos);
        const int rc = llama_decode(j.ctx, batch);
        if (rc != 0) {
            job_flush(j);
            job_fail("Decode failed during generation");
            return 0;
        }
        if (j.cache) j.cache->push_back(tok);
        (*j.cur_pos)++;
        j.generated++;

        char text[1024];
        const int n_text = llama_token_to_piece(g_vocab, tok, text, (int) sizeof(text), 0, false);
        if (n_text > 0) job_feed(j, std::string(text, (size_t) n_text));
    }
    return 1;
}

// Runs a whole generation without yielding (no cancel). Used by the older exports.
static void gen_run_blocking(int session_id, int mode, const char * prompt) {
    if (gen_begin(session_id, mode, prompt ? prompt : "", nullptr) == 1) {
        while (gen_step(16) == 1) {}
    }
    js_emit_done();
}

// Same, returning the reply as a malloc'd string (free with llamatik_free_string).
static char * gen_collect(int session_id, int mode, const char * prompt) {
    std::string out;
    if (gen_begin(session_id, mode, prompt ? prompt : "", nullptr) != 1) return make_c_string("Prompt decode failed");
    g_job.collect = &out;
    while (gen_step(16) == 1) {}
    return make_c_string(out);
}

extern "C" {

// The context size and batch are applied here (and to new sessions); the sampling settings are separate,
// see llamatik_gen_set_params. The sizes are capped to what a browser tab can hold.
EMSCRIPTEN_KEEPALIVE
int llamatik_llama_init_generate_ex(const char * model_path, int n_ctx, int n_batch) {
    if (!model_path || !*model_path) return 0;
    if (!is_readable_gguf(model_path)) return 0; // keep the loaded model
    g_cfg_n_ctx   = std::max(256, std::min(n_ctx, 16384));
    g_cfg_n_batch = std::max(32, std::min(n_batch, g_cfg_n_ctx));

    destroy_runtime();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(model_path, mparams);
    if (!g_model) return 0;

    g_vocab = llama_model_get_vocab(g_model);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = (uint32_t) g_cfg_n_ctx;
    cparams.n_batch         = (uint32_t) g_cfg_n_batch;
    cparams.n_ubatch        = (uint32_t) std::min(64, g_cfg_n_batch);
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
int llamatik_llama_init_generate(const char * model_path) {
    return llamatik_llama_init_generate_ex(model_path, 4096, 256);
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
    return gen_collect(0, 0, prompt);
}

EMSCRIPTEN_KEEPALIVE
char * llamatik_llama_generate_continue(const char * prompt) {
    return gen_collect(0, 1, prompt);
}

// ---- Incremental generation (driven by the worker, which yields between steps so a stop can arrive) ----

EMSCRIPTEN_KEEPALIVE
void llamatik_gen_set_params(float temperature, int max_tokens, float top_p, int top_k, float repeat_penalty) {
    g_params.temperature    = temperature;
    g_params.max_tokens     = std::max(1, max_tokens);
    g_params.top_p          = top_p;
    g_params.top_k          = top_k;
    g_params.repeat_penalty = repeat_penalty;
}

// session_id 0 = the main context. mode 0 = fresh prompt, 1 = continue (see gen_begin).
// grammar: "" for none, "json" for the built-in JSON grammar, otherwise a GBNF grammar.
EMSCRIPTEN_KEEPALIVE
int llamatik_gen_begin(int session_id, int mode, const char * prompt, const char * grammar) {
    const char * g = grammar && std::strcmp(grammar, "json") == 0 ? k_json_grammar : grammar;
    return gen_begin(session_id, mode, prompt ? prompt : "", g);
}

// Same, building the prompt from system/context/user with the model's chat template.
EMSCRIPTEN_KEEPALIVE
int llamatik_gen_begin_chat(int mode, const char * system, const char * context, const char * user,
                            const char * grammar, const char * json_schema) {
    std::string prompt = build_chat_prompt(system ? system : "", context ? context : "", user ? user : "");
    if (grammar && std::strcmp(grammar, "json") == 0) {
        // The schema is not enforced in WASM (only valid JSON is), so tell the model what to produce.
        prompt += "\nReturn ONLY valid JSON. No markdown, no prose.";
        if (json_schema && *json_schema) prompt += std::string(" It must match this JSON schema:\n") + json_schema;
    }
    return llamatik_gen_begin(0, mode, prompt.c_str(), grammar);
}

// A plain prompt whose reply must be JSON (see llamatik_gen_begin_chat for what is and is not enforced).
EMSCRIPTEN_KEEPALIVE
int llamatik_gen_begin_json(const char * prompt, const char * json_schema) {
    std::string p = prompt ? prompt : "";
    if (!looks_like_chat_formatted_prompt(p)) {
        p += "\n\nReturn ONLY valid JSON. No markdown, no prose.";
        if (json_schema && *json_schema) p += std::string(" It must match this JSON schema:\n") + json_schema;
    }
    return llamatik_gen_begin(0, 0, p.c_str(), "json");
}

// 1 = call again, 0 = finished (reply complete, or an error was reported).
EMSCRIPTEN_KEEPALIVE
int llamatik_gen_step(int budget) {
    return gen_step(budget);
}

// Ends the running generation, keeping what was decoded so far in the cache. Safe to call when idle.
EMSCRIPTEN_KEEPALIVE
void llamatik_gen_finish() {
    job_finish();
}

EMSCRIPTEN_KEEPALIVE
void llamatik_free_string(char * p) {
    free_if(p);
}

EMSCRIPTEN_KEEPALIVE
void llamatik_llama_generate_stream(const char * prompt) {
    gen_run_blocking(0, 0, prompt);
}

EMSCRIPTEN_KEEPALIVE
void llamatik_llama_generate_continue_stream(const char * prompt) {
    gen_run_blocking(0, 1, prompt);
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
    cparams.n_ctx           = (uint32_t) g_cfg_n_ctx;
    cparams.n_batch         = (uint32_t) g_cfg_n_batch;
    cparams.n_ubatch        = (uint32_t) std::min(64, g_cfg_n_batch);
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;

    llama_context * ctx = llama_init_from_model(g_model, cparams);
    if (!ctx) return 0;
    lora_apply_ctx(ctx);

    WasmSession ss;
    ss.ctx = ctx;
    g_sessions[id] = ss;
    return 1;
}

// ---- LoRA adapters ----

// Loads the adapter GGUF at [path] (a file in the Emscripten FS) under the caller's [id] and applies it.
// Returns 1 on success; 0 if no model is loaded, [id] is taken, or the file is not an adapter for this model.
EMSCRIPTEN_KEEPALIVE
int llamatik_lora_load(const char * path, float scale, int id) {
    if (!g_model || !g_ctx || !path || !*path || id <= 0 || g_lora.count(id)) return 0;
    llama_adapter_lora * adapter = llama_adapter_lora_init(g_model, path);
    if (!adapter) return 0;
    g_lora[id] = WasmLora{adapter, scale};
    lora_apply_all_and_reset_kv();
    return 1;
}

EMSCRIPTEN_KEEPALIVE
int llamatik_lora_set_scale(int id, float scale) {
    auto it = g_lora.find(id);
    if (it == g_lora.end()) return 0;
    if (it->second.scale != scale) {
        it->second.scale = scale;
        lora_apply_all_and_reset_kv();
    }
    return 1;
}

EMSCRIPTEN_KEEPALIVE
int llamatik_lora_unload(int id) {
    auto it = g_lora.find(id);
    if (it == g_lora.end()) return 0;
    llama_adapter_lora * adapter = it->second.adapter;
    g_lora.erase(it);
    lora_apply_all_and_reset_kv();   // detach from every context before freeing
    llama_adapter_lora_free(adapter);
    return 1;
}

EMSCRIPTEN_KEEPALIVE
void llamatik_lora_clear() {
    std::vector<llama_adapter_lora *> to_free;
    for (const auto & kv : g_lora) to_free.push_back(kv.second.adapter);
    g_lora.clear();
    lora_apply_all_and_reset_kv();
    for (auto * a : to_free) llama_adapter_lora_free(a);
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
    if (id <= 0) { js_emit_error_utf8("session not valid"); js_emit_done(); return; }
    gen_run_blocking(id, 1, prompt);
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
    if (!is_readable_gguf(model_path) || !is_readable_gguf(mmproj_path)) return 0; // keep the loaded model

    llama_backend_init();

    // Load the new model, context and mtmd context into locals and free the current ones only once all
    // three are ready, so a failed init keeps the model that was working.
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    llama_model * new_model = llama_model_load_from_file(model_path, mparams);
    if (!new_model) return 0;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = 8192;
    cparams.n_batch         = 256;
    cparams.n_ubatch        = 64;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
    llama_context * new_ctx = llama_init_from_model(new_model, cparams);
    if (!new_ctx) { llama_model_free(new_model); return 0; }

    mtmd_context_params mctx_params = mtmd_context_params_default();
    mctx_params.use_gpu = false;
    mctx_params.print_timings = false;
    mtmd_context * new_mtmd = mtmd_init_from_file(mmproj_path, new_model, mctx_params);
    if (!new_mtmd) { llama_free(new_ctx); llama_model_free(new_model); return 0; }

    destroy_vlm_runtime();
    g_vlm_model = new_model;
    g_vlm_ctx   = new_ctx;
    g_vlm_mtmd  = new_mtmd;

    g_vlm_cancel = false;
    return 1;
}

// Wraps the image marker and the user's prompt in the model's chat template, as a user turn followed
// by the start of the assistant turn (same as build_vlm_prompt in the native bridges). Without the marker
// mtmd_tokenize rejects the request, and without the template instruction-tuned vision models answer
// with nothing or drift. Falls back to the marker plus bare text when the model has no template or
// llama.cpp does not recognise it.
static std::string build_vlm_prompt(const char * user_prompt) {
    std::string content = mtmd_default_marker();
    content += "\n";
    content += (user_prompt && user_prompt[0] ? user_prompt : "Describe this image.");

    const char * tmpl = g_vlm_model ? llama_model_chat_template(g_vlm_model, nullptr) : nullptr;
    if (!tmpl) return content;

    llama_chat_message msg{"user", content.c_str()};
    std::string buf(content.size() * 2 + 512, '\0');
    int32_t n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t) buf.size());
    if (n > (int32_t) buf.size()) {
        buf.resize((size_t) n);
        n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t) buf.size());
    }
    if (n < 0) return content;
    buf.resize((size_t) n);
    return buf;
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
    std::unique_ptr<mtmd_bitmap, decltype(&mtmd_bitmap_free)> bitmap(bitmap_wrapper.bitmap, mtmd_bitmap_free);
    if (!bitmap) {
        js_emit_error_utf8("Failed to decode image");
        js_emit_done();
        return;
    }

    mtmd_input_text txt{};
    const std::string vlm_prompt = build_vlm_prompt(prompt);
    txt.text = vlm_prompt.c_str();
    txt.text_len = vlm_prompt.size();
    txt.add_special = true;
    txt.parse_special = true;

    std::unique_ptr<mtmd_input_chunks, decltype(&mtmd_input_chunks_free)> chunks(mtmd_input_chunks_init(),
                                                                                 mtmd_input_chunks_free);
    const mtmd_bitmap * bitmaps[1] = { bitmap.get() };
    int tok_rc = mtmd_tokenize(g_vlm_mtmd, chunks.get(), &txt, bitmaps, 1);
    if (tok_rc != 0) {
        js_emit_error_utf8("VLM tokenization failed");
        js_emit_done();
        return;
    }

    llama_memory_clear(llama_get_memory(g_vlm_ctx), false);

    llama_pos n_past = 0;
    int eval_rc = mtmd_helper_eval_chunks(g_vlm_mtmd, g_vlm_ctx, chunks.get(), n_past, 0, 256, true, &n_past);
    // The prompt is in the KV cache now: free the image and its chunks before generating.
    chunks.reset();
    bitmap.reset();

    if (eval_rc != 0) {
        js_emit_error_utf8("VLM prefill failed");
        js_emit_done();
        return;
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_vlm_model);
    const llama_token eos = llama_vocab_eos(vocab);
    const int32_t n_ctx  = llama_n_ctx(g_vlm_ctx);
    const int max_new_tokens = 640;

    const std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    llama_sampler * smpl = sampler.get();
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    OwnedBatch owned_batch(1, 0, 1);
    llama_batch & batch = owned_batch.batch;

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
