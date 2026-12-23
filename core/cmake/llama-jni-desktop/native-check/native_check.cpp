// Drives the native glue under AddressSanitizer and UndefinedBehaviorSanitizer.
//
// It starts its own JVM so that the JNI entry points run with a real JNIEnv, and it calls the C APIs
// used by iOS and wasm directly. Each check runs with or without a model: the paths without a model
// cover argument and error handling, and a model path given in the environment covers real work.
//
//   LLAMATIK_CHECK_LLM      a small GGUF text model (llama_embed and the wasm API)
//   LLAMATIK_CHECK_WHISPER  a whisper ggml model (default: whisper.cpp's for-tests tiny model)
//   LLAMATIK_CHECK_SD       a stable-diffusion model
//
// Build and run it with native-check/run.sh. A sanitizer report fails the run.

#include <jni.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#include <unistd.h>

#include <memory>

#include "jni_utils.h"
#include "llama_embed.h"
#include "whisper_stt.h"
#if defined(LLAMATIK_CHECK_SD)
#include "sd_results.h"
#endif

#define JNI_FN(cls, name) Java_com_llamatik_core_platform_##cls##_##name

extern "C" {
// whisper_jni.cpp
jboolean JNI_FN(WhisperBridge, initModel)(JNIEnv *, jobject, jstring);
jstring  JNI_FN(WhisperBridge, transcribeWav)(JNIEnv *, jobject, jstring, jstring, jstring);
jstring  JNI_FN(WhisperBridge, transcribeWavSegments)(JNIEnv *, jobject, jstring, jstring, jstring, jboolean, jboolean);
void     JNI_FN(WhisperBridge, release)(JNIEnv *, jobject);

// stable_diffusion_jni.cpp
void       JNI_FN(StableDiffusionBridge, setProgressCallbackNative)(JNIEnv *, jobject, jobject);
jboolean   JNI_FN(StableDiffusionBridge, initModelNative)(JNIEnv *, jobject, jstring, jint, jstring, jstring, jstring);
jbyteArray JNI_FN(StableDiffusionBridge, txt2img)(JNIEnv *, jobject, jstring, jstring, jint, jint, jint, jfloat, jlong);
jbyteArray JNI_FN(StableDiffusionBridge, img2img)(JNIEnv *, jobject, jbyteArray, jint, jint, jstring, jstring,
                                                  jint, jint, jint, jfloat, jfloat, jlong);
jbyteArray JNI_FN(StableDiffusionBridge, txt2video)(JNIEnv *, jobject, jstring, jstring, jint, jint, jint, jint,
                                                    jfloat, jlong);
jbyteArray JNI_FN(StableDiffusionBridge, generateWithControlNative)(JNIEnv *, jobject, jbyteArray, jint, jint, jint,
                                                                    jstring, jstring, jint, jint, jint, jfloat,
                                                                    jfloat, jlong);
void       JNI_FN(StableDiffusionBridge, release)(JNIEnv *, jobject);
jboolean   JNI_FN(VideoUpscalerBridge, initModelNative)(JNIEnv *, jobject, jstring, jstring, jint, jint);
jbyteArray JNI_FN(VideoUpscalerBridge, upscale)(JNIEnv *, jobject, jbyteArray, jlong, jint, jint);
void       JNI_FN(VideoUpscalerBridge, release)(JNIEnv *, jobject);

// llamatik_wasm_api.cpp (native build: no Emscripten, no vision)
int    llamatik_llama_init_generate(const char *model_path);
void   llamatik_llama_session_reset();
char * llamatik_llama_generate(const char *prompt);
char * llamatik_llama_generate_continue(const char *prompt);
void   llamatik_free_string(char *p);

#if defined(LLAMATIK_CHECK_SD)
// iosMain/cpp/stable_diffusion_embed.cpp
int32_t   sd_init(const char *model_path, int32_t threads, const char *vae_path, const char *t5xxl_path,
                  const char *clip_vision_path);
uint8_t * sd_txt2img_rgba(const char *prompt, const char *negative_prompt, int32_t width, int32_t height,
                          int32_t steps, float cfg_scale, int64_t seed, int32_t *out_w, int32_t *out_h,
                          int32_t *out_size_bytes);
uint8_t * sd_img2img_rgba(const uint8_t *init_image_rgba, int32_t init_image_w, int32_t init_image_h,
                          const char *prompt, const char *negative_prompt, int32_t width, int32_t height,
                          int32_t steps, float cfg_scale, float strength, int64_t seed, int32_t *out_w,
                          int32_t *out_h, int32_t *out_size_bytes);
void      sd_free_bytes(uint8_t *p);
void      sd_release(void);
int32_t   vu_init(const char *diffusion_model_path, const char *vae_path, int32_t upscale_factor, int32_t threads);
uint8_t * vu_upscale(const uint8_t *packed, int32_t packed_size, int64_t seed, int32_t window_size,
                     int32_t temporal_chunk_size, int32_t *out_total_size);
void      vu_free(uint8_t *p);
void      vu_release(void);
#endif
}

static int g_failures = 0;

static void check(bool ok, const char *what) {
    std::printf("[%s] %s\n", ok ? "ok" : "FAIL", what);
    if (!ok) g_failures++;
}

static const char *env_or(const char *name, const char *fallback) {
    const char *v = std::getenv(name);
    return (v && *v) ? v : fallback;
}

static bool file_exists(const char *path) {
    if (!path) return false;
    FILE *f = std::fopen(path, "rb");
    if (!f) return false;
    std::fclose(f);
    return true;
}

static jstring js(JNIEnv *env, const char *s) { return s ? env->NewStringUTF(s) : nullptr; }

static jsize array_len(JNIEnv *env, jbyteArray a) { return a ? env->GetArrayLength(a) : -1; }

static bool no_pending_exception(JNIEnv *env) {
    if (!env->ExceptionCheck()) return true;
    env->ExceptionDescribe();
    env->ExceptionClear();
    return false;
}

// ---- shared helpers (jni_utils.h, sd_results.h), run without a model ----

// A heap buffer of exactly n bytes, so that ASan reports a read or write one byte past it.
static std::unique_ptr<uint8_t[]> exact(size_t n, uint8_t fill = 0) {
    std::unique_ptr<uint8_t[]> b(new uint8_t[n]);
    std::memset(b.get(), fill, n);
    return b;
}

static void check_jni_helpers(JNIEnv *env) {
    std::vector<uint8_t> out;
    jbyteArray eight = env->NewByteArray(8);
    const jbyte bytes[8] = {1, 2, 3, 4, 5, 6, 7, 8};
    env->SetByteArrayRegion(eight, 0, 8, bytes);
    check(llamatik::copy_byte_array(env, eight, 8, out) && out.size() == 8 && out[7] == 8,
          "copy_byte_array: copies an exact-size array");
    check(!llamatik::copy_byte_array(env, eight, 9, out), "copy_byte_array: rejects a short array");
    // A size of 0 stands for an invalid or too large image: it must not pass as an empty copy.
    check(!llamatik::copy_byte_array(env, eight, 0, out), "copy_byte_array: rejects a zero size");
    check(!llamatik::copy_byte_array(env, nullptr, 4, out), "copy_byte_array: rejects a null array");

    check(llamatik::JniUtf8(env, nullptr).get() == nullptr, "JniUtf8: null jstring gives nullptr");
    check(llamatik::JniUtf8(env, js(env, "abc")).str() == "abc", "JniUtf8: reads a string");

    env->ThrowNew(env->FindClass("java/lang/RuntimeException"), "pending");
    check(llamatik::empty_byte_array(env) == nullptr, "empty_byte_array: nullptr while an exception is pending");
    env->ExceptionClear();
    check(array_len(env, llamatik::empty_byte_array(env)) == 0, "empty_byte_array: empty array otherwise");
}

#if defined(LLAMATIK_CHECK_SD)
static sd_image_t image(uint32_t w, uint32_t h, uint32_t channel, uint8_t *data) {
    sd_image_t img{};
    img.width = w;
    img.height = h;
    img.channel = channel;
    img.data = data;
    return img;
}

static void check_sd_helpers() {
    using namespace llamatik;
    check(rgba_size(2, 3) == 24, "rgba_size: 2x3");
    check(rgba_size(0, 3) == 0 && rgba_size(-1, 3) == 0, "rgba_size: non-positive dimension gives 0");
    check(rgba_size(40000, 40000) == 0, "rgba_size: more than a Java array gives 0");

    // Two pixels of each channel layout, in buffers of exactly the image size.
    auto gray = exact(2, 9);
    auto rgb = exact(6, 5);
    auto rgba = exact(8, 7);
    auto dst = exact(8);
    write_rgba(image(2, 1, 1, gray.get()), dst.get());
    check(dst[0] == 9 && dst[2] == 9 && dst[3] == 255 && dst[7] == 255, "write_rgba: gray");
    write_rgba(image(2, 1, 3, rgb.get()), dst.get());
    check(dst[0] == 5 && dst[6] == 5 && dst[7] == 255, "write_rgba: rgb");
    write_rgba(image(2, 1, 4, rgba.get()), dst.get());
    check(dst[3] == 7 && dst[7] == 7, "write_rgba: rgba");
    check(!is_known_channel_count(2) && is_known_channel_count(3), "is_known_channel_count");

    auto rgb_out = exact(6);
    write_rgb_from_rgba(rgba.get(), 2, rgb_out.get());
    check(rgb_out[0] == 7 && rgb_out[5] == 7, "write_rgb_from_rgba");

    sd_image_t frames[2] = {image(2, 1, 3, rgb.get()), image(2, 1, 1, gray.get())};
    check(packed_frames_size(frames, 2) == kPackedHeaderBytes + 2 * 8, "packed_frames_size: two frames");
    check(packed_frames_size(frames, 0) == 0 && packed_frames_size(nullptr, 1) == 0,
          "packed_frames_size: no frames gives 0");
    sd_image_t mismatched[2] = {image(2, 1, 3, rgb.get()), image(1, 1, 3, rgb.get())};
    check(packed_frames_size(mismatched, 2) == 0, "packed_frames_size: frame of another size gives 0");
    sd_image_t bad_channel[1] = {image(2, 1, 2, gray.get())};
    check(packed_frames_size(bad_channel, 1) == 0, "packed_frames_size: unknown channel count gives 0");
    sd_image_t no_data[1] = {image(2, 1, 3, nullptr)};
    check(packed_frames_size(no_data, 1) == 0, "packed_frames_size: frame without data gives 0");

    auto header = exact(kPackedHeaderBytes);
    write_packed_header(header.get(), frames, 2, 24);
    PackedFramesHeader read{};
    check(read_packed_header(header.get(), kPackedHeaderBytes, read) && read.frame_count == 2 &&
              read.width == 2 && read.height == 1 && read.fps == 24,
          "packed header: round trip");
    check(!read_packed_header(header.get(), kPackedHeaderBytes - 1, read), "read_packed_header: short buffer");
    auto zero = exact(kPackedHeaderBytes);
    check(!read_packed_header(zero.get(), kPackedHeaderBytes, read), "read_packed_header: zero frame count");
}
#else
static void check_sd_helpers() {}
#endif

// ---- whisper ----

static void check_whisper_jni(JNIEnv *env) {
#if defined(LLAMATIK_CHECK_WHISPER)
    const std::string root = LLAMATIK_REPO_ROOT;
    const std::string default_model = root + "/whisper.cpp/models/for-tests-ggml-tiny.bin";
    const char *model = env_or("LLAMATIK_CHECK_WHISPER", default_model.c_str());
    const std::string wav = root + "/whisper.cpp/samples/jfk.wav";

    // No model loaded yet: transcription must fail cleanly.
    jstring out = JNI_FN(WhisperBridge, transcribeWav)(env, nullptr, js(env, wav.c_str()), nullptr, nullptr);
    check(out != nullptr && no_pending_exception(env), "whisper jni: transcribe without a model");

    check(!JNI_FN(WhisperBridge, initModel)(env, nullptr, js(env, "/nonexistent/model.bin")),
          "whisper jni: init with a missing file fails");

    if (!file_exists(model)) {
        std::printf("[skip] whisper jni: model not found at %s\n", model);
        return;
    }
    const bool loaded = JNI_FN(WhisperBridge, initModel)(env, nullptr, js(env, model));
    check(loaded, "whisper jni: init with a model");
    if (loaded) {
        out = JNI_FN(WhisperBridge, transcribeWav)(env, nullptr, js(env, wav.c_str()), js(env, "en"), nullptr);
        check(out != nullptr && no_pending_exception(env), "whisper jni: transcribe a wav");
        out = JNI_FN(WhisperBridge, transcribeWavSegments)(env, nullptr, js(env, wav.c_str()), nullptr,
                                                           js(env, "prompt"), JNI_FALSE, JNI_TRUE);
        check(out != nullptr && no_pending_exception(env), "whisper jni: transcribe segments");
        out = JNI_FN(WhisperBridge, transcribeWav)(env, nullptr, js(env, "/nonexistent.wav"), nullptr, nullptr);
        check(out != nullptr && no_pending_exception(env), "whisper jni: transcribe a missing wav");
    }
    JNI_FN(WhisperBridge, release)(env, nullptr);
#else
    (void) env;
    std::printf("[skip] whisper jni: built without whisper.cpp\n");
#endif
}

// ---- stable-diffusion (JNI) ----

#if defined(LLAMATIK_CHECK_SD)
static jbyteArray byte_array(JNIEnv *env, jsize n) {
    jbyteArray a = env->NewByteArray(n);
    std::vector<jbyte> fill((size_t) n, 7);
    if (n > 0) env->SetByteArrayRegion(a, 0, n, fill.data());
    return a;
}

static void sd_jni_calls_without_model(JNIEnv *env) {
    jbyteArray out = JNI_FN(StableDiffusionBridge, txt2img)(env, nullptr, js(env, "a cat"), nullptr,
                                                            64, 64, 1, 1.0f, 1);
    check(array_len(env, out) == 0 && no_pending_exception(env), "sd jni: txt2img without a model");

    out = JNI_FN(StableDiffusionBridge, img2img)(env, nullptr, byte_array(env, 16), 64, 64, js(env, "a cat"),
                                                 nullptr, 64, 64, 1, 1.0f, 0.5f, 1);
    check(array_len(env, out) == 0 && no_pending_exception(env), "sd jni: img2img without a model");

    out = JNI_FN(StableDiffusionBridge, txt2video)(env, nullptr, js(env, "a cat"), nullptr, 64, 64, 2, 8, 1.0f, 1);
    check(array_len(env, out) == 0 && no_pending_exception(env), "sd jni: txt2video without a model");

    out = JNI_FN(StableDiffusionBridge, generateWithControlNative)(env, nullptr, byte_array(env, 16), 64, 64, 0,
                                                                   js(env, "a cat"), nullptr, 64, 64, 1, 1.0f,
                                                                   1.0f, 1);
    check(array_len(env, out) == 0 && no_pending_exception(env), "sd jni: control without a model");

    out = JNI_FN(VideoUpscalerBridge, upscale)(env, nullptr, byte_array(env, 8), 1, 0, 0);
    check(array_len(env, out) == 0 && no_pending_exception(env), "upscaler jni: upscale without a model");
}
#endif

static void check_sd_jni(JNIEnv *env) {
#if defined(LLAMATIK_CHECK_SD)
    JNI_FN(StableDiffusionBridge, setProgressCallbackNative)(env, nullptr, nullptr);
    check(!JNI_FN(StableDiffusionBridge, initModelNative)(env, nullptr, js(env, "/nonexistent/model.gguf"), 1,
                                                          nullptr, nullptr, nullptr),
          "sd jni: init with a missing file fails");
    check(!JNI_FN(StableDiffusionBridge, initModelNative)(env, nullptr, nullptr, 1, nullptr, nullptr, nullptr),
          "sd jni: init with a null path fails");
    check(!JNI_FN(VideoUpscalerBridge, initModelNative)(env, nullptr, js(env, "/nonexistent/a.gguf"),
                                                        js(env, "/nonexistent/b.gguf"), 2, 1),
          "upscaler jni: init with missing files fails");
    sd_jni_calls_without_model(env);

    const char *model = std::getenv("LLAMATIK_CHECK_SD");
    if (!file_exists(model)) {
        std::printf("[skip] sd jni: set LLAMATIK_CHECK_SD to a model to run generation\n");
        return;
    }
    const bool loaded = JNI_FN(StableDiffusionBridge, initModelNative)(env, nullptr, js(env, model), 4,
                                                                       nullptr, nullptr, nullptr);
    check(loaded, "sd jni: init with a model");
    if (loaded) {
        // The init image is far smaller than width * height * 4: the call must reject it, not read past it.
        jbyteArray out = JNI_FN(StableDiffusionBridge, img2img)(env, nullptr, byte_array(env, 16), 64, 64,
                                                                js(env, "a cat"), nullptr, 64, 64, 1, 1.0f, 0.5f, 1);
        check(array_len(env, out) == 0 && no_pending_exception(env), "sd jni: img2img rejects a short init image");

        // A real generation, as small as the model allows. Before the GGML_MAX_NAME fix this aborted
        // inside ggml on every platform, so no output path had ever produced an image.
        out = JNI_FN(StableDiffusionBridge, txt2img)(env, nullptr, js(env, "a red square"), nullptr, 64, 64, 2,
                                                     1.0f, 1);
        const bool sized = array_len(env, out) == 64 * 64 * 4 && no_pending_exception(env);
        check(sized, "sd jni: txt2img generates an image of the requested size");
        if (sized) {
            jbyte *px = env->GetByteArrayElements(out, nullptr);
            int lo = 255, hi = 0;
            for (int i = 0; i < 64 * 64; i++) {
                for (int c = 0; c < 3; c++) {
                    const int v = (uint8_t) px[i * 4 + c];
                    lo = v < lo ? v : lo;
                    hi = v > hi ? v : hi;
                }
            }
            env->ReleaseByteArrayElements(out, px, JNI_ABORT);
            check(hi > lo, "sd jni: the generated image is not a single flat colour");
        }
    }
    JNI_FN(StableDiffusionBridge, release)(env, nullptr);
    sd_jni_calls_without_model(env);
#else
    (void) env;
    std::printf("[skip] sd jni: built without stable-diffusion.cpp\n");
#endif
}

// ---- stable-diffusion (iOS C API) ----

static void check_sd_ios() {
#if defined(LLAMATIK_CHECK_SD)
    int32_t w = -1, h = -1, n = -1;
    check(!sd_init("/nonexistent/model.gguf", 1, nullptr, nullptr, nullptr), "sd ios: init with a missing file fails");
    check(!sd_txt2img_rgba("a cat", nullptr, 64, 64, 1, 1.0f, 1, &w, &h, &n) && n == 0,
          "sd ios: txt2img without a model");
    const uint8_t pixels[16] = {};
    check(!sd_img2img_rgba(pixels, 2, 2, "a cat", nullptr, 64, 64, 1, 1.0f, 0.5f, 1, &w, &h, &n) && n == 0,
          "sd ios: img2img without a model");
    check(!vu_init("/nonexistent/a.gguf", "/nonexistent/b.gguf", 2, 1), "upscaler ios: init with missing files fails");
    int32_t total = -1;
    check(!vu_upscale(pixels, sizeof(pixels), 1, 0, 0, &total) && total == 0, "upscaler ios: upscale without a model");
    const char *model = std::getenv("LLAMATIK_CHECK_SD");
    if (file_exists(model) && sd_init(model, 4, nullptr, nullptr, nullptr)) {
        uint8_t *img = sd_txt2img_rgba("a red square", nullptr, 64, 64, 2, 1.0f, 1, &w, &h, &n);
        check(img != nullptr && w == 64 && h == 64 && n == 64 * 64 * 4,
              "sd ios: txt2img generates an image of the requested size");
        sd_free_bytes(img);
    }
    sd_release();
    vu_release();
#else
    std::printf("[skip] sd ios: built without stable-diffusion.cpp\n");
#endif
}

// ---- llama: llama_embed C API and the wasm API ----

static void check_llama(const char *model) {
    char *r = llama_generate("hello");
    check(r == nullptr, "llama_embed: generate without a model returns null");
    check(!llama_generate_init("/nonexistent/model.gguf"), "llama_embed: init with a missing file fails");

    r = llamatik_llama_generate("hello");
    check(true, "wasm api: generate without a model returns");
    llamatik_free_string(r);
    check(!llamatik_llama_init_generate("/nonexistent/model.gguf"), "wasm api: init with a missing file fails");

    if (!file_exists(model)) {
        std::printf("[skip] llama: set LLAMATIK_CHECK_LLM to a GGUF text model to run generation\n");
        return;
    }

    // temperature, max tokens, top_p, top_k, repeat penalty, context, threads, mmap, flash attention,
    // batch, GPU layers (0: CPU only, so the sanitizers see every buffer)
    llama_generate_set_params(0.0f, 8, 0.9f, 40, 1.1f, 512, 4, true, false, 128, 0);
    if (llama_generate_init(model)) {
        r = llama_generate("Say hi.");
        check(r != nullptr, "llama_embed: generate");
        llama_free_cstr(r);
        const char *roles[] = {"system", "user"};
        const char *contents[] = {"You are terse.", "Say hi."};
        r = llama_apply_chat_template(roles, contents, 2, true);
        check(r != nullptr, "llama_embed: apply chat template");
        llama_free_cstr(r);
        r = llama_generate_continue("Again.");
        check(r != nullptr, "llama_embed: generate continue");
        llama_free_cstr(r);
    } else {
        check(false, "llama_embed: init with a model");
    }
    llama_generate_free();

    if (llamatik_llama_init_generate(model)) {
        r = llamatik_llama_generate("Say hi.");
        check(r != nullptr, "wasm api: generate");
        llamatik_free_string(r);
        r = llamatik_llama_generate_continue("Again.");
        check(r != nullptr, "wasm api: generate continue");
        llamatik_free_string(r);
        // A failed re-init must keep the model that is loaded, not leave none.
        check(!llamatik_llama_init_generate("/nonexistent/model.gguf"), "wasm api: re-init with a missing file fails");
        char corrupt[] = "/tmp/llamatik-check-XXXXXX";
        const int fd = mkstemp(corrupt);
        if (fd >= 0) {
            const char junk[] = "not a gguf file";
            (void) !write(fd, junk, sizeof(junk));
            close(fd);
            check(!llamatik_llama_init_generate(corrupt), "wasm api: re-init with a corrupt file fails");
            unlink(corrupt);
        }
        r = llamatik_llama_generate("Say hi.");
        check(r != nullptr && std::strcmp(r, "Model not initialized") != 0,
              "wasm api: a failed re-init keeps the loaded model");
        llamatik_free_string(r);
        llamatik_llama_session_reset();
    } else {
        check(false, "wasm api: init with a model");
    }
}

int main() {
    JavaVM *jvm = nullptr;
    JNIEnv *env = nullptr;
    // -Xcheck:jni reports JNI misuse, but it pads every array copy with guard bytes, which hides an
    // out-of-bounds read from ASan. So the default run is without it; LLAMATIK_CHECK_JNI=1 adds it.
    JavaVMOption options[1];
    options[0].optionString = const_cast<char *>("-Xcheck:jni");
    JavaVMInitArgs args{};
    args.version = JNI_VERSION_1_8;
    args.nOptions = std::getenv("LLAMATIK_CHECK_JNI") ? 1 : 0;
    args.options = options;
    args.ignoreUnrecognized = JNI_FALSE;
    if (JNI_CreateJavaVM(&jvm, reinterpret_cast<void **>(&env), &args) != JNI_OK) {
        std::fprintf(stderr, "could not start a JVM\n");
        return 2;
    }

    if (std::getenv("LLAMATIK_CHECK_SELFTEST")) {
        // Proves that ASan sees JNI array copies under this JVM: reads one byte past one. The run
        // must end with an AddressSanitizer report.
        jbyteArray a = env->NewByteArray(16);
        jbyte *bytes = env->GetByteArrayElements(a, nullptr);
        volatile jbyte past_end = bytes[16];
        (void) past_end;
        env->ReleaseByteArrayElements(a, bytes, JNI_ABORT);
    }

    if (std::getenv("LLAMATIK_CHECK_LEAK_SELFTEST")) {
        // Proves that run.sh --leaks sees a leak in llamatik code: the string is never freed.
        char *leaked = whisper_stt_transcribe_wav("/nonexistent.wav", nullptr, nullptr);
        std::printf("[selftest] leaked %zu bytes from whisper_stt\n", leaked ? std::strlen(leaked) + 1 : 0);
        leaked = nullptr;
    }

    // Each check gets its own local frame so that the strings and arrays it makes are freed.
    auto with_frame = [env](void (*fn)(JNIEnv *)) {
        env->PushLocalFrame(256);
        fn(env);
        env->PopLocalFrame(nullptr);
    };
    with_frame(check_jni_helpers);
    check_sd_helpers();
    with_frame(check_whisper_jni);
    with_frame(check_sd_jni);
    check_sd_ios();
    check_llama(std::getenv("LLAMATIK_CHECK_LLM"));

    std::printf("%d check(s) failed\n", g_failures);
    // The JVM is left running: DestroyJavaVM waits for non-daemon threads and is not needed here.
    return g_failures == 0 ? 0 : 1;
}
