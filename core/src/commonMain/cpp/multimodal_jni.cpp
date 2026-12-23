#include <jni.h>
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#include <string>
#include <atomic>
#include <algorithm>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <cstdarg>
#include <memory>

// From llama_embed.cpp: the gpu_layers value set through llama_generate_set_params, or
// platform_default when the caller kept the default.
extern "C" int llamatik_gpu_layers_or(int platform_default);

// Returns the byte length of the longest valid UTF-8 prefix of [data, data+len).
// Trailing incomplete multi-byte sequences are excluded.
static size_t utf8_complete_prefix_len(const char *data, size_t len) {
    if (len == 0) return 0;
    size_t i = 0;
    while (i < len) {
        unsigned char c = (unsigned char)data[i];
        int seq;
        if      (c < 0x80)           seq = 1;
        else if ((c & 0xE0) == 0xC0) seq = 2;
        else if ((c & 0xF0) == 0xE0) seq = 3;
        else if ((c & 0xF8) == 0xF0) seq = 4;
        else { ++i; continue; }
        if (i + (size_t)seq > len) break;
        i += seq;
    }
    return i;
}

// ===================================================================================
//                              PLATFORM LOGGING
// ===================================================================================

#if defined(__ANDROID__)
#include <android/log.h>
#define VLMI(...) __android_log_print(ANDROID_LOG_INFO,  "VLMBridge", __VA_ARGS__)
#define VLME(...) __android_log_print(ANDROID_LOG_ERROR, "VLMBridge", __VA_ARGS__)
#else
static void vlm_log_stderr(const char *level, const char *fmt, ...) {
    std::fprintf(stderr, "[VLMBridge][%s] ", level);
    va_list args;
    va_start(args, fmt);
    std::vfprintf(stderr, fmt, args);
    va_end(args);
    std::fprintf(stderr, "\n");
    std::fflush(stderr);
}
#define VLMI(...) vlm_log_stderr("I", __VA_ARGS__)
#define VLME(...) vlm_log_stderr("E", __VA_ARGS__)
#endif

// ===================================================================================
//                              GLOBAL STATE
// ===================================================================================

static struct llama_model   *mm_model         = nullptr;
static struct llama_context *mm_ctx           = nullptr;
static struct mtmd_context  *mm_mtmd          = nullptr;
static bool                  mm_backend_inited = false;
static std::atomic<bool>     mm_cancel        {false};

// ===================================================================================
//                              HELPERS
// ===================================================================================

// Free the multimodal runtime, keeping the backend up. The frees accept null.
static void release_mm_runtime() {
    mtmd_free(mm_mtmd);
    llama_free(mm_ctx);
    llama_model_free(mm_model);
    mm_mtmd  = nullptr;
    mm_ctx   = nullptr;
    mm_model = nullptr;
}

// Loads the model, its context and the mmproj with gpu_layers on the GPU. 0 keeps everything,
// the KV cache and the image encoder included, off the GPU. Frees what it loaded on failure.
static bool vlm_load(const char *model_path, const char *mmproj_path, int gpu_layers) {
    const bool cpu_only = gpu_layers == 0;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = gpu_layers;

    VLMI("initModel: loading model %s (gpu_layers=%d)", model_path ? model_path : "(null)", gpu_layers);
    llama_model *new_model = llama_model_load_from_file(model_path, mparams);
    if (!new_model) {
        VLME("initModel: failed to load model");
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = 8192;
    cparams.embeddings      = false;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_DISABLED;
    cparams.offload_kqv     = !cpu_only;
    cparams.op_offload      = !cpu_only;

    llama_context *new_ctx = llama_init_from_model(new_model, cparams);
    if (!new_ctx) {
        VLME("initModel: failed to create llama_context");
        llama_model_free(new_model);
        return false;
    }

    VLMI("initModel: loading mmproj %s", mmproj_path ? mmproj_path : "(null)");
    struct mtmd_context_params mctx_params = mtmd_context_params_default();
    mctx_params.use_gpu       = !cpu_only;
    mctx_params.print_timings = false;
    mctx_params.n_threads     = 4;
    mctx_params.warmup        = false;

    mtmd_context *new_mtmd = mtmd_init_from_file(mmproj_path, new_model, mctx_params);
    if (!new_mtmd) {
        VLME("initModel: failed to init mtmd context");
        llama_free(new_ctx);
        llama_model_free(new_model);
        return false;
    }

    release_mm_runtime();
    mm_model = new_model;
    mm_ctx   = new_ctx;
    mm_mtmd  = new_mtmd;
    return true;
}

// Re-use the StreamMethods / resolve helper pattern from llama_jni.cpp
struct VlmStreamMethods {
    jmethodID onDelta;
    jmethodID onComplete;
    jmethodID onError;
};

static bool resolve_vlm_stream_methods(JNIEnv *env, jobject cb, VlmStreamMethods &m) {
    jclass cls = env->GetObjectClass(cb);
    if (!cls) return false;
    m.onDelta    = env->GetMethodID(cls, "onDelta",    "(Ljava/lang/String;)V");
    m.onComplete = env->GetMethodID(cls, "onComplete", "()V");
    m.onError    = env->GetMethodID(cls, "onError",    "(Ljava/lang/String;)V");
    return m.onDelta && m.onComplete && m.onError;
}

// Wraps the image marker and the user's prompt in the model's chat template, as a user turn followed
// by the start of the assistant turn. Instruction-tuned vision models need that framing: given the bare
// text, some (Qwen3-Omni, for one) end their answer at once and the caller receives nothing. Falls back
// to the bare text when the model has no template or llama.cpp does not recognise it.
static std::string build_vlm_prompt(const char *user_prompt) {
    std::string content = mtmd_default_marker();
    content += "\n";
    content += (user_prompt && user_prompt[0] ? user_prompt : "Describe this image.");

    const char *tmpl = mm_model ? llama_model_chat_template(mm_model, nullptr) : nullptr;
    if (!tmpl) return content;

    llama_chat_message msg{"user", content.c_str()};
    std::string buf(content.size() * 2 + 512, '\0');
    int32_t n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t)buf.size());
    if (n > (int32_t)buf.size()) {
        buf.resize((size_t)n);
        n = llama_chat_apply_template(tmpl, &msg, 1, true, buf.data(), (int32_t)buf.size());
    }
    if (n < 0) return content;
    buf.resize((size_t)n);
    return buf;
}

// Core streaming after image tokens are prefilled.
static void stream_vlm(
        JNIEnv                *env,
        const mtmd_bitmap     *bitmap,
        const char            *prompt,
        jobject                jCallback,
        const VlmStreamMethods &m) {

    if (!mm_model || !mm_ctx || !mm_mtmd || !bitmap) {
        env->CallVoidMethod(jCallback, m.onError,
                env->NewStringUTF("multimodal context not initialized"));
        return;
    }

    mm_cancel.store(false, std::memory_order_relaxed);
    llama_memory_clear(llama_get_memory(mm_ctx), false);

    // Build prompt with media marker
    std::string vlm_prompt = build_vlm_prompt(prompt);

    // Tokenize text + image
    const mtmd_bitmap *bitmaps[1] = { bitmap };

    mtmd_input_text input_text{};
    input_text.text          = vlm_prompt.c_str();
    input_text.text_len      = vlm_prompt.size();
    input_text.add_special   = true;
    input_text.parse_special = true;

    mtmd_input_chunks *chunks = mtmd_input_chunks_init();
    int32_t tokenize_ret = mtmd_tokenize(mm_mtmd, chunks, &input_text, bitmaps, 1);
    if (tokenize_ret != 0) {
        mtmd_input_chunks_free(chunks);
        env->CallVoidMethod(jCallback, m.onError, env->NewStringUTF("mtmd_tokenize failed"));
        return;
    }

    // Encode image + decode all chunks (prefill)
    llama_pos n_past  = 0;
    int32_t   n_batch = (int32_t)llama_n_batch(mm_ctx);

    int32_t eval_ret = mtmd_helper_eval_chunks(
            mm_mtmd, mm_ctx,
            chunks,
            n_past,
            /*seq_id*/ 0,
            n_batch,
            /*logits_last*/ true,
            &n_past);

    mtmd_input_chunks_free(chunks);

    if (eval_ret != 0) {
        env->CallVoidMethod(jCallback, m.onError,
                env->NewStringUTF("mtmd_helper_eval_chunks failed"));
        return;
    }

    // Autoregressive token sampling
    const llama_vocab *vocab    = llama_model_get_vocab(mm_model);
    const int          n_ctx    = (int)llama_n_ctx(mm_ctx);
    const int          max_toks = 640;

    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_chain_init(llama_sampler_chain_default_params()),
            llama_sampler_free);
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 128, 1.10f, 0.0f, 0.10f));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    char        piece_buf[512];
    char        spec_buf[64];
    std::string utf8_tail;  // incomplete multi-byte UTF-8 bytes held from last token

    for (int i = 0; i < max_toks; ++i) {
        if (mm_cancel.load(std::memory_order_relaxed)) break;
        if (n_past >= n_ctx) break;

        llama_token tok = llama_sampler_sample(sampler.get(), mm_ctx, -1);
        if (tok < 0 || llama_vocab_is_eog(vocab, tok)) break;

        // Check for EOT special pieces
        int sn = llama_token_to_piece(vocab, tok, spec_buf, (int)sizeof(spec_buf), 0, 1);
        if (sn > 0) {
            spec_buf[std::min(sn, (int)sizeof(spec_buf) - 1)] = '\0';
            if (std::strcmp(spec_buf, "<end_of_turn>") == 0 ||
                std::strcmp(spec_buf, "<|eot_id|>") == 0 ||
                std::strcmp(spec_buf, "<|im_end|>") == 0) {
                break;
            }
        }

        llama_sampler_accept(sampler.get(), tok);

        int nn = llama_token_to_piece(vocab, tok, piece_buf, (int)sizeof(piece_buf), 0, 0);
        if (nn > 0) {
            piece_buf[std::min(nn, (int)sizeof(piece_buf) - 1)] = '\0';
            utf8_tail.append(piece_buf, (size_t)nn);
            size_t safe = utf8_complete_prefix_len(utf8_tail.data(), utf8_tail.size());
            if (safe > 0) {
                std::string to_send(utf8_tail.data(), safe);
                utf8_tail.erase(0, safe);
                jstring delta = env->NewStringUTF(to_send.c_str());
                if (delta) {
                    env->CallVoidMethod(jCallback, m.onDelta, delta);
                    env->DeleteLocalRef(delta);
                }
                // A callback that threw leaves its exception pending, and no further JNI call may
                // be made while it is. Stop here; the exception reaches the Kotlin caller when the
                // native call returns.
                if (env->ExceptionCheck()) return;
            }
        }

        llama_batch step = llama_batch_init(1, 0, 1);
        step.n_tokens     = 1;
        step.token[0]     = tok;
        step.pos[0]       = n_past++;
        step.n_seq_id[0]  = 1;
        step.seq_id[0][0] = 0;
        step.logits[0]    = true;

        if (llama_decode(mm_ctx, step) != 0) {
            llama_batch_free(step);
            env->CallVoidMethod(jCallback, m.onError,
                    env->NewStringUTF("llama_decode failed mid-stream"));
            return;
        }
        llama_batch_free(step);
    }

    // Flush any leftover bytes before signalling completion (only the valid UTF-8 prefix).
    if (!utf8_tail.empty()) {
        size_t safe = utf8_complete_prefix_len(utf8_tail.data(), utf8_tail.size());
        if (safe > 0) {
            std::string to_send(utf8_tail.data(), safe);
            jstring delta = env->NewStringUTF(to_send.c_str());
            if (delta) {
                env->CallVoidMethod(jCallback, m.onDelta, delta);
                env->DeleteLocalRef(delta);
            }
        }
    }

    if (env->ExceptionCheck()) return;
    env->CallVoidMethod(jCallback, m.onComplete);
}

// ===================================================================================
//                              JNI ENTRY POINTS
// ===================================================================================

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_MultimodalBridge_initModel(
        JNIEnv *env, jobject,
        jstring jModelPath, jstring jMmprojPath) {

    if (!jModelPath || !jMmprojPath) {
        VLME("initModel: null path argument");
        return JNI_FALSE;
    }

    if (!mm_backend_inited) {
        llama_backend_init();
        mm_backend_inited = true;
    }

    const char *modelPath  = env->GetStringUTFChars(jModelPath,  nullptr);
    if (!modelPath) return JNI_FALSE;
    const char *mmprojPath = env->GetStringUTFChars(jMmprojPath, nullptr);
    if (!mmprojPath) {
        env->ReleaseStringUTFChars(jModelPath, modelPath);
        return JNI_FALSE;
    }

    const int gpu_layers = llamatik_gpu_layers_or(llama_model_default_params().n_gpu_layers);
    bool ok = vlm_load(modelPath, mmprojPath, gpu_layers);
    if (!ok && gpu_layers != 0) {
        VLMI("initModel: GPU load failed, retrying on the CPU");
        ok = vlm_load(modelPath, mmprojPath, 0);
    }

    env->ReleaseStringUTFChars(jModelPath,  modelPath);
    env->ReleaseStringUTFChars(jMmprojPath, mmprojPath);

    if (!ok) return JNI_FALSE;

    VLMI("initModel: ready. n_ctx=%u", (unsigned)llama_n_ctx(mm_ctx));
    return JNI_TRUE;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_MultimodalBridge_nativeAnalyzeImageBytesStream(
        JNIEnv *env, jobject,
        jbyteArray jImageBytes, jstring jPrompt, jobject jCallback) {

    if (!jCallback) return;

    VlmStreamMethods m{};
    if (!resolve_vlm_stream_methods(env, jCallback, m)) {
        VLME("nativeAnalyzeImageBytesStream: failed to resolve callback methods");
        return;
    }

    if (!jImageBytes || !jPrompt) {
        env->CallVoidMethod(jCallback, m.onError, env->NewStringUTF("null image or prompt"));
        return;
    }

    jsize  len   = env->GetArrayLength(jImageBytes);
    jbyte *bytes = env->GetByteArrayElements(jImageBytes, nullptr);

    struct mtmd_helper_bitmap_wrapper bitmap_wrapper = mtmd_helper_bitmap_init_from_buf(
            mm_mtmd,
            reinterpret_cast<const unsigned char *>(bytes),
            static_cast<size_t>(len),
            false,
            mtmd_helper_init_opt_default());
    mtmd_bitmap *bitmap = bitmap_wrapper.bitmap;

    env->ReleaseByteArrayElements(jImageBytes, bytes, JNI_ABORT);

    if (!bitmap) {
        env->CallVoidMethod(jCallback, m.onError,
                env->NewStringUTF("failed to decode image bytes"));
        return;
    }

    const char *prompt = env->GetStringUTFChars(jPrompt, nullptr);
    stream_vlm(env, bitmap, prompt, jCallback, m);
    env->ReleaseStringUTFChars(jPrompt, prompt);
    mtmd_bitmap_free(bitmap);
}

// Capability bitmask, see MultimodalCapabilities.fromMask() in Kotlin.
// Returns 0 when no model is loaded.
extern "C"
JNIEXPORT jint JNICALL
Java_com_llamatik_core_platform_MultimodalBridge_nativeGetCapabilities(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    if (!mm_model || !mm_mtmd) return 0;
    const mtmd_helper_cap c = mtmd_helper_get_capabilities(mm_model, mm_mtmd);
    int mask = 0;
    if (c.chat)               mask |= 1 << 0;
    if (c.vision)             mask |= 1 << 1;
    if (c.audio)              mask |= 1 << 2;
    if (c.video)              mask |= 1 << 3;
    if (c.audio_stream)       mask |= 1 << 4;
    if (c.text_gen)           mask |= 1 << 5;
    if (c.audio_gen)          mask |= 1 << 6;
    if (c.audio_gen_spk_ref)  mask |= 1 << 7;
    return (jint) mask;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_MultimodalBridge_cancelAnalysis(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    VLMI("cancelAnalysis: cancel requested");
    mm_cancel.store(true, std::memory_order_relaxed);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_MultimodalBridge_release(
        JNIEnv * /*env*/, jobject /*thiz*/) {
    release_mm_runtime();
    if (mm_backend_inited) {
        llama_backend_free();
        mm_backend_inited = false;
    }
}
