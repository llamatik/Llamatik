#include <jni.h>

#include <cstdint>
#include <string>
#include <vector>

#include "stable-diffusion.h"
#include "jni_utils.h"
#include "sd_context.h"
#include "sd_results.h"

using llamatik::empty_byte_array;
using llamatik::SdImageResult;
using llamatik::SdVideoResult;

// -----------------------------------------------------------------------------
// Minimal JNI wrapper for leejet/stable-diffusion.cpp
//
// Exposes:
//  - StableDiffusionBridge.initModel(modelPath, threads)
//  - StableDiffusionBridge.txt2img(...)
//  - StableDiffusionBridge.release()
//
// We keep a single global context (matches how LlamaBridge/WhisperBridge are used).
// -----------------------------------------------------------------------------

static sd_ctx_t * g_sd_ctx = nullptr;

// Cached model paths — used to skip unnecessary free/reload when the same files are requested.
static std::string g_sd_model_path;
static std::string g_sd_vae_path;
static std::string g_sd_t5xxl_path;
static std::string g_sd_clip_vision_path;

static std::string jstring_to_utf8(JNIEnv * env, jstring s) {
    return llamatik::JniUtf8(env, s).str();
}

// Reads the prompt and negative prompt. False when no model is loaded, the prompt is empty, or the
// JVM could not copy a string (the pending exception is then what the Java caller sees).
static bool read_prompts(JNIEnv * env, jstring prompt, jstring negativePrompt,
                         std::string & p, std::string & n) {
    if (!g_sd_ctx) return false;
    p = jstring_to_utf8(env, prompt);
    n = jstring_to_utf8(env, negativePrompt);
    return !p.empty() && !env->ExceptionCheck();
}

// The first image of a generation result as a Java RGBA byte array; empty when there is none. The
// pixels are written straight into the Java array, so the image is never held twice.
static jbyteArray first_image_to_java(JNIEnv * env, const SdImageResult & result) {
    const sd_image_t * img = llamatik::first_image(result);
    if (!img || !llamatik::is_known_channel_count(img->channel)) return empty_byte_array(env);

    const size_t bytes = (size_t) img->width * (size_t) img->height * 4;
    if (bytes > (size_t) INT32_MAX) return empty_byte_array(env); // no Java array can hold it
    jbyteArray out = env->NewByteArray((jsize) bytes);
    if (!out) return nullptr; // OutOfMemoryError pending
    jbyte * pixels = env->GetByteArrayElements(out, nullptr);
    if (!pixels) return nullptr; // OutOfMemoryError pending
    llamatik::write_rgba(*img, reinterpret_cast<uint8_t *>(pixels));
    env->ReleaseByteArrayElements(out, pixels, 0);
    return out;
}

// Video frames as a Java byte array in the packed layout of sd_results.h; empty when they cannot be
// packed. Frames are converted one at a time into the Java array, so the video is held only once.
static jbyteArray frames_to_java(JNIEnv * env, const sd_image_t * frames, int frameCount, int fps) {
    const size_t total = llamatik::packed_frames_size(frames, frameCount);
    if (total == 0) return empty_byte_array(env);
    jbyteArray out = env->NewByteArray((jsize) total);
    if (!out) return nullptr; // OutOfMemoryError pending

    uint8_t header[llamatik::kPackedHeaderBytes];
    llamatik::write_packed_header(header, frames, frameCount, fps);
    env->SetByteArrayRegion(out, 0, (jsize) sizeof(header), (const jbyte *) header);

    const size_t frameBytes = (total - sizeof(header)) / (size_t) frameCount;
    std::vector<uint8_t> rgba(frameBytes);
    for (int i = 0; i < frameCount; i++) {
        llamatik::write_rgba(frames[i], rgba.data());
        env->SetByteArrayRegion(out, (jsize) (sizeof(header) + (size_t) i * frameBytes), (jsize) frameBytes,
                                (const jbyte *) rgba.data());
    }
    return out;
}

// ---- generation progress (stable-diffusion.cpp sd_set_generation_progress_callback) ----
//
// The callback is invoked synchronously on the thread running the generation, which is a JVM
// thread, so GetEnv() succeeds. The listener is a global ref to a Kotlin object exposing
// onNative(String?, String?, String?, int, long, long).
static JavaVM *   g_sd_jvm = nullptr;
static jobject    g_sd_progress_listener = nullptr;
static jmethodID  g_sd_progress_mid = nullptr;

static jstring new_jstring_or_null(JNIEnv * env, const char * s) {
    return s ? env->NewStringUTF(s) : nullptr;
}

static void sd_progress_trampoline(const sd_generation_progress_t * p, void * /*data*/) {
    if (!p || !g_sd_jvm || !g_sd_progress_listener || !g_sd_progress_mid) return;
    JNIEnv * env = nullptr;
    if (g_sd_jvm->GetEnv((void **) &env, JNI_VERSION_1_6) != JNI_OK || !env) return;
    // The callback runs once per sampling step inside a native call that does not return to Java
    // in between, so its local references are freed with the frame rather than piling up.
    if (env->PushLocalFrame(4) != JNI_OK) {
        env->ExceptionClear();
        return;
    }

    jstring stage  = new_jstring_or_null(env, p->stage);
    jstring detail = new_jstring_or_null(env, p->detail);
    jstring unit   = new_jstring_or_null(env, p->unit);
    if (!env->ExceptionCheck()) {
        env->CallVoidMethod(g_sd_progress_listener, g_sd_progress_mid,
                            stage, detail, unit,
                            (jint) p->sample_pass, (jlong) p->completed, (jlong) p->total);
    }
    // A listener that throws must not stop the generation: progress is advisory.
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->PopLocalFrame(nullptr);
}

extern "C" JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_setProgressCallbackNative(
        JNIEnv * env, jobject, jobject listener) {
    if (!g_sd_jvm) env->GetJavaVM(&g_sd_jvm);
    if (g_sd_progress_listener) {
        env->DeleteGlobalRef(g_sd_progress_listener);
        g_sd_progress_listener = nullptr;
        g_sd_progress_mid = nullptr;
    }
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        jmethodID mid = env->GetMethodID(cls, "onNative",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IJJ)V");
        env->DeleteLocalRef(cls);
        if (!mid) { env->ExceptionClear(); return; }
        g_sd_progress_mid = mid;
        g_sd_progress_listener = env->NewGlobalRef(listener);
    }
    // The context-level callback itself is registered once per context in initModelNative;
    // the trampoline is a no-op while no listener is set.
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_initModelNative(
        JNIEnv * env,
        jobject,
        jstring modelPath,
        jint threads,
        jstring vaePath,
        jstring t5xxlPath,
        jstring clipVisionPath
) {
    const std::string path       = jstring_to_utf8(env, modelPath);
    const std::string vae        = jstring_to_utf8(env, vaePath);
    const std::string t5xxl      = jstring_to_utf8(env, t5xxlPath);
    const std::string clipVision = jstring_to_utf8(env, clipVisionPath);
    if (path.empty()) return JNI_FALSE;

    // Skip free/reload if the exact same model files are already loaded.
    // Repeated init with the same model fragments the heap and exhausts Metal
    // memory, eventually causing ggml_new_tensor_impl to assert when T5 tries
    // to reserve its compute workspace.
    if (g_sd_ctx
            && path       == g_sd_model_path
            && vae        == g_sd_vae_path
            && t5xxl      == g_sd_t5xxl_path
            && clipVision == g_sd_clip_vision_path) {
        return JNI_TRUE;
    }

    if (g_sd_ctx) {
        free_sd_ctx(g_sd_ctx);
        g_sd_ctx = nullptr;
    }

    g_sd_ctx = llamatik::create_sd_ctx(path, (int) threads, vae, t5xxl, clipVision);

    if (g_sd_ctx) {
        sd_set_generation_progress_callback(g_sd_ctx, sd_progress_trampoline, nullptr);
        g_sd_model_path       = path;
        g_sd_vae_path         = vae;
        g_sd_t5xxl_path       = t5xxl;
        g_sd_clip_vision_path = clipVision;
    }

    return g_sd_ctx ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_txt2img(
        JNIEnv * env,
        jobject,
        jstring prompt,
        jstring negativePrompt,
        jint width,
        jint height,
        jint steps,
        jfloat cfgScale,
        jlong seed
) {
    std::string p, n;
    if (!read_prompts(env, prompt, negativePrompt, p, n)) return empty_byte_array(env);

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);

    gen.prompt = p.c_str();
    gen.negative_prompt = n.c_str();
    gen.width  = (int) width;
    gen.height = (int) height;
    gen.seed   = (int64_t) seed;

    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfgScale;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    if (!ok) return empty_byte_array(env);
    return first_image_to_java(env, result);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_img2img(
        JNIEnv * env,
        jobject,
        jbyteArray initImageRgba,
        jint initImageW,
        jint initImageH,
        jstring prompt,
        jstring negativePrompt,
        jint width,
        jint height,
        jint steps,
        jfloat cfgScale,
        jfloat strength,
        jlong seed
) {
    std::string p, n;
    if (!read_prompts(env, prompt, negativePrompt, p, n)) return empty_byte_array(env);

    // The array must hold initImageW * initImageH RGBA pixels: the dimensions come from the caller
    // (an HTTP request on the server), so a short array would otherwise be read past its end.
    const size_t initBytes = llamatik::rgba_size(initImageW, initImageH);
    std::vector<uint8_t> initCopy;
    if (!llamatik::copy_byte_array(env, initImageRgba, initBytes, initCopy)) {
        return empty_byte_array(env);
    }

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);

    gen.prompt = p.c_str();
    gen.negative_prompt = n.c_str();
    gen.width    = (int) width;
    gen.height   = (int) height;
    gen.seed     = (int64_t) seed;
    gen.strength = (float) strength;

    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfgScale;

    gen.init_image.data    = initCopy.data();
    gen.init_image.width   = (uint32_t) initImageW;
    gen.init_image.height  = (uint32_t) initImageH;
    gen.init_image.channel = 4;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    if (!ok) return empty_byte_array(env);
    return first_image_to_java(env, result);
}

extern "C" JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_release(
        JNIEnv *,
        jobject
) {
    if (g_sd_ctx) {
        free_sd_ctx(g_sd_ctx);
        g_sd_ctx = nullptr;
    }
    g_sd_model_path.clear();
    g_sd_vae_path.clear();
    g_sd_t5xxl_path.clear();
    g_sd_clip_vision_path.clear();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_supportsVideoGeneration(
        JNIEnv *, jobject
) {
    if (!g_sd_ctx) return JNI_FALSE;
    return sd_ctx_supports_video_generation(g_sd_ctx) ? JNI_TRUE : JNI_FALSE;
}

// Returns a packed byte array: [frameCount int32 LE][width int32 LE][height int32 LE][fps int32 LE]
// followed by frameCount * (width * height * 4) bytes of RGBA data.
// Returns an empty array on failure.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_txt2video(
        JNIEnv * env,
        jobject,
        jstring prompt,
        jstring negativePrompt,
        jint width,
        jint height,
        jint videoFrames,
        jint fps,
        jfloat cfgScale,
        jlong seed
) {
    std::string p, n;
    if (!read_prompts(env, prompt, negativePrompt, p, n)) return empty_byte_array(env);

    sd_vid_gen_params_t gen;
    sd_vid_gen_params_init(&gen);
    gen.prompt = p.c_str();
    gen.negative_prompt = n.c_str();
    gen.width = (int) width;
    gen.height = (int) height;
    gen.video_frames = (int) videoFrames;
    gen.fps = (int) fps;
    gen.seed = (int64_t) seed;
    gen.sample_params.guidance.txt_cfg = (float) cfgScale;

    sd_video_generation_result_t * raw_result = nullptr;
    const bool ok = generate_video(g_sd_ctx, &gen, &raw_result);
    const SdVideoResult result(raw_result);
    if (!ok || !result) return empty_byte_array(env);
    return frames_to_java(env, result->frames, result->frame_count, result->fps);
}


// -----------------------------------------------------------------------------
// ControlNet
// -----------------------------------------------------------------------------

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_loadControlNet(
        JNIEnv * env, jobject, jstring path) {
    if (!g_sd_ctx) return JNI_FALSE;
    const std::string p = jstring_to_utf8(env, path);
    if (p.empty()) return JNI_FALSE;
    return sd_ctx_load_control_net(g_sd_ctx, p.c_str()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_unloadControlNet(
        JNIEnv *, jobject) {
    if (!g_sd_ctx) return JNI_FALSE;
    return sd_ctx_unload_control_net(g_sd_ctx) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_hasControlNet(
        JNIEnv *, jobject) {
    if (!g_sd_ctx) return JNI_FALSE;
    return sd_ctx_has_control_net(g_sd_ctx) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_llamatik_core_platform_StableDiffusionBridge_generateWithControlNative(
        JNIEnv * env,
        jobject,
        jbyteArray controlImageRgba,
        jint controlW,
        jint controlH,
        jint controlType,
        jstring prompt,
        jstring negativePrompt,
        jint width,
        jint height,
        jint steps,
        jfloat cfgScale,
        jfloat controlStrength,
        jlong seed
) {
    if (!g_sd_ctx || !sd_ctx_has_control_net(g_sd_ctx)) return empty_byte_array(env);
    if (controlType < 0 || controlType >= (jint) SD_CONTROL_TYPE_COUNT) return empty_byte_array(env);

    std::string p, n;
    if (!read_prompts(env, prompt, negativePrompt, p, n) || controlW <= 0 || controlH <= 0) {
        return empty_byte_array(env);
    }

    std::vector<uint8_t> control;
    if (!llamatik::copy_byte_array(env, controlImageRgba, llamatik::rgba_size(controlW, controlH), control)) {
        return empty_byte_array(env);
    }

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);
    gen.prompt = p.c_str();
    gen.negative_prompt = n.c_str();
    gen.width  = (int) width;
    gen.height = (int) height;
    gen.seed   = (int64_t) seed;
    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfgScale;

    gen.control_image.data    = control.data();
    gen.control_image.width   = (uint32_t) controlW;
    gen.control_image.height  = (uint32_t) controlH;
    gen.control_image.channel = 4;
    gen.control_strength      = (float) controlStrength;
    gen.control_type          = (enum sd_control_type_t) controlType;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    if (!ok) return empty_byte_array(env);
    return first_image_to_java(env, result);
}

// -----------------------------------------------------------------------------
// Video upscaler (VideoUpscalerBridge)
// -----------------------------------------------------------------------------

static video_upscaler_ctx_t * g_vu_ctx = nullptr;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_VideoUpscalerBridge_initModelNative(
        JNIEnv * env, jobject, jstring diffusionModelPath, jstring vaePath, jint upscaleFactor, jint threads) {
    const std::string model = jstring_to_utf8(env, diffusionModelPath);
    const std::string vae   = jstring_to_utf8(env, vaePath);
    if (model.empty() || vae.empty()) return JNI_FALSE;

    if (g_vu_ctx) {
        free_video_upscaler_ctx(g_vu_ctx);
        g_vu_ctx = nullptr;
    }

    sd_video_upscaler_ctx_params_t params;
    sd_video_upscaler_ctx_params_init(&params);
    params.diffusion_model_path = model.c_str();
    params.vae_path             = vae.c_str();
    params.upscale_factor       = (int) upscaleFactor;
    if (threads > 0) params.n_threads = (int) threads;

    g_vu_ctx = new_video_upscaler_ctx(&params);
    return g_vu_ctx ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_llamatik_core_platform_VideoUpscalerBridge_isLoaded(JNIEnv *, jobject) {
    return g_vu_ctx ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_llamatik_core_platform_VideoUpscalerBridge_release(JNIEnv *, jobject) {
    if (g_vu_ctx) {
        free_video_upscaler_ctx(g_vu_ctx);
        g_vu_ctx = nullptr;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_llamatik_core_platform_VideoUpscalerBridge_upscale(
        JNIEnv * env, jobject, jbyteArray packedFrames, jlong seed, jint windowSize, jint temporalChunkSize) {
    if (!g_vu_ctx || !packedFrames) return empty_byte_array(env);

    const jsize total = env->GetArrayLength(packedFrames);
    if (total < (jsize) llamatik::kPackedHeaderBytes) return empty_byte_array(env);

    uint8_t headerBytes[llamatik::kPackedHeaderBytes];
    env->GetByteArrayRegion(packedFrames, 0, (jsize) llamatik::kPackedHeaderBytes, (jbyte *) headerBytes);
    llamatik::PackedFramesHeader header;
    if (!llamatik::read_packed_header(headerBytes, sizeof(headerBytes), header)) return empty_byte_array(env);

    // 64-bit arithmetic: the header comes from the caller, and a size_t product wraps on 32-bit ABIs.
    const size_t inFrameBytes = llamatik::rgba_size(header.width, header.height);
    if (inFrameBytes == 0
            || (uint64_t) total < llamatik::kPackedHeaderBytes + (uint64_t) header.frame_count * inFrameBytes) {
        return empty_byte_array(env);
    }

    // The upscaler takes RGB frames: they are converted into one buffer, so the frames stay contiguous.
    const size_t pixels = (size_t) header.width * (size_t) header.height;
    const size_t rgbFrameBytes = pixels * 3;
    std::vector<uint8_t> rgb((size_t) header.frame_count * rgbFrameBytes);
    std::vector<sd_image_t> frames((size_t) header.frame_count);
    std::vector<uint8_t> rgba(inFrameBytes);
    for (int32_t i = 0; i < header.frame_count; i++) {
        env->GetByteArrayRegion(packedFrames,
                                (jsize) (llamatik::kPackedHeaderBytes + (size_t) i * inFrameBytes),
                                (jsize) inFrameBytes, (jbyte *) rgba.data());
        uint8_t * dst = rgb.data() + (size_t) i * rgbFrameBytes;
        llamatik::write_rgb_from_rgba(rgba.data(), pixels, dst);
        frames[(size_t) i].width   = (uint32_t) header.width;
        frames[(size_t) i].height  = (uint32_t) header.height;
        frames[(size_t) i].channel = 3;
        frames[(size_t) i].data    = dst;
    }

    sd_video_upscale_params_t params;
    sd_video_upscale_params_init(&params);
    params.frames      = frames.data();
    params.frame_count = header.frame_count;
    params.fps         = header.fps;
    if (seed >= 0) params.seed = (int64_t) seed;
    if (windowSize > 0)        params.window_size         = (int) windowSize;
    if (temporalChunkSize > 0) params.temporal_chunk_size = (int) temporalChunkSize;

    sd_video_generation_result_t * raw_result = nullptr;
    const bool ok = upscale_video(g_vu_ctx, &params, &raw_result);
    const SdVideoResult result(raw_result);
    if (!ok || !result) return empty_byte_array(env);
    return frames_to_java(env, result->frames, result->frame_count,
                          result->fps > 0 ? result->fps : header.fps);
}
