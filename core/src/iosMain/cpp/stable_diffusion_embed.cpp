#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

#include "stable-diffusion.h"
#include "../../commonMain/cpp/sd_context.h"
#include "../../commonMain/cpp/sd_results.h"

using llamatik::SdImageResult;
using llamatik::SdVideoResult;


// iOS wrapper similar to your whisper_stt.cpp / llama_embed.cpp style.
//
// Exposes a very small C ABI for Kotlin/Native cinterop:
//
//  - sd_init(model_path, threads) -> 1 success, 0 fail
//  - sd_txt2img_rgba(prompt, negative, w,h, steps, cfgScale, seed,
//                    outW, outH, outSize) -> malloc'd RGBA bytes (outSize bytes)
//  - sd_free_bytes(ptr)
//  - sd_release()

static sd_ctx_t * g_sd_ctx = nullptr;

// Cached model paths — used to skip unnecessary free/reload when the same files are requested.
static std::string g_sd_model_path;
static std::string g_sd_vae_path;
static std::string g_sd_t5xxl_path;
static std::string g_sd_clip_vision_path;

// ---- generation progress ----
typedef void (*sd_bridge_progress_cb)(const char * stage, const char * detail, const char * unit,
                               int32_t sample_pass, int64_t completed, int64_t total, void * user);
static sd_bridge_progress_cb g_sd_progress_cb   = nullptr;
static void *         g_sd_progress_user = nullptr;

static void sd_progress_trampoline(const sd_generation_progress_t * p, void * /*data*/) {
    if (!p || !g_sd_progress_cb) return;
    g_sd_progress_cb(p->stage, p->detail, p->unit, (int32_t) p->sample_pass,
                     (int64_t) p->completed, (int64_t) p->total, g_sd_progress_user);
}

extern "C" {

// Returns 1 on success, 0 on failure.
int32_t sd_init(const char * model_path, int32_t threads,
                const char * vae_path, const char * t5xxl_path,
                const char * clip_vision_path) {
    if (!model_path || model_path[0] == '\0') {
        std::fprintf(stderr, "sd_init: model_path is null/empty\n");
        return 0;
    }

    const std::string path       = model_path;
    const std::string vae        = vae_path         ? vae_path         : "";
    const std::string t5xxl      = t5xxl_path       ? t5xxl_path       : "";
    const std::string clipVision = clip_vision_path ? clip_vision_path : "";

    // Skip free/reload if the exact same model files are already loaded.
    // Repeated init with the same model fragments the heap and exhausts Metal
    // memory, eventually causing ggml_new_tensor_impl to assert when T5 tries
    // to reserve its compute workspace.
    if (g_sd_ctx
            && path       == g_sd_model_path
            && vae        == g_sd_vae_path
            && t5xxl      == g_sd_t5xxl_path
            && clipVision == g_sd_clip_vision_path) {
        return 1;
    }

    if (g_sd_ctx) {
        free_sd_ctx(g_sd_ctx);
        g_sd_ctx = nullptr;
    }

    g_sd_ctx = llamatik::create_sd_ctx(path, (int) threads, vae, t5xxl, clipVision);

    if (!g_sd_ctx) {
        std::fprintf(stderr, "sd_init: FAILED to create sd context for '%s'\n", model_path);
        return 0;
    }

    sd_set_generation_progress_callback(g_sd_ctx, sd_progress_trampoline, nullptr);

    g_sd_model_path       = path;
    g_sd_vae_path         = vae;
    g_sd_t5xxl_path       = t5xxl;
    g_sd_clip_vision_path = clipVision;

    return 1;
}

// The first image of a generation result as a malloc'ed RGBA buffer, or nullptr when there is none.
// Results go to Kotlin, which frees them with sd_free_bytes(), sd_free_video_frames() or vu_free().
static uint8_t * first_image_to_malloc(const char * fn, bool ok, const SdImageResult & result,
                                       int32_t * out_w, int32_t * out_h, int32_t * out_size_bytes) {
    const sd_image_t * img = ok ? llamatik::first_image(result) : nullptr;
    if (!img) {
        std::fprintf(stderr, "%s: generate_image failed\n", fn);
        return nullptr;
    }
    if (!llamatik::is_known_channel_count(img->channel)) {
        std::fprintf(stderr, "%s: unknown channel count=%d\n", fn, (int) img->channel);
        return nullptr;
    }
    const size_t size = (size_t) img->width * (size_t) img->height * 4;
    uint8_t * out = (uint8_t *) std::malloc(size);
    if (!out) return nullptr;
    llamatik::write_rgba(*img, out);
    if (out_w) *out_w = (int32_t) img->width;
    if (out_h) *out_h = (int32_t) img->height;
    if (out_size_bytes) *out_size_bytes = (int32_t) size;
    return out;
}

// Video frames in the packed layout of sd_results.h, malloc'ed, or nullptr when they cannot be
// packed. Frames are converted straight into the buffer, so the video is held only once.
static uint8_t * frames_to_malloc(const sd_image_t * frames, int frame_count, int fps, int32_t * out_total_size) {
    const size_t total = llamatik::packed_frames_size(frames, frame_count);
    if (total == 0) return nullptr;
    uint8_t * out = (uint8_t *) std::malloc(total);
    if (!out) return nullptr;
    llamatik::write_packed_header(out, frames, frame_count, fps);
    const size_t frame_bytes = (total - llamatik::kPackedHeaderBytes) / (size_t) frame_count;
    for (int i = 0; i < frame_count; i++) {
        llamatik::write_rgba(frames[i], out + llamatik::kPackedHeaderBytes + (size_t) i * frame_bytes);
    }
    if (out_total_size) *out_total_size = (int32_t) total;
    return out;
}

// Zeroes the out-parameters before any work, so that a failed generation reports no image.
static void zero_outputs(int32_t * out_w, int32_t * out_h, int32_t * out_size_bytes) {
    if (out_w) *out_w = 0;
    if (out_h) *out_h = 0;
    if (out_size_bytes) *out_size_bytes = 0;
}

// Returns a malloc'ed RGBA buffer and sets output sizes.
// Caller MUST free via sd_free_bytes().
uint8_t * sd_txt2img_rgba(
        const char * prompt,
        const char * negative_prompt,
        int32_t width,
        int32_t height,
        int32_t steps,
        float cfg_scale,
        int64_t seed,
        int32_t * out_w,
        int32_t * out_h,
        int32_t * out_size_bytes
) {
    zero_outputs(out_w, out_h, out_size_bytes);

    if (!g_sd_ctx) {
        std::fprintf(stderr, "sd_txt2img_rgba: ctx not initialized\n");
        return nullptr;
    }
    if (!prompt || prompt[0] == '\0') {
        std::fprintf(stderr, "sd_txt2img_rgba: prompt null/empty\n");
        return nullptr;
    }

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);

    gen.prompt = prompt;
    gen.negative_prompt = (negative_prompt && negative_prompt[0]) ? negative_prompt : "";

    gen.width  = (int) width;
    gen.height = (int) height;
    gen.seed   = (int64_t) seed;

    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfg_scale;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    return first_image_to_malloc("sd_txt2img_rgba", ok, result, out_w, out_h, out_size_bytes);
}

uint8_t * sd_img2img_rgba(
        const uint8_t * init_image_rgba,
        int32_t init_image_w,
        int32_t init_image_h,
        const char * prompt,
        const char * negative_prompt,
        int32_t width,
        int32_t height,
        int32_t steps,
        float cfg_scale,
        float strength,
        int64_t seed,
        int32_t * out_w,
        int32_t * out_h,
        int32_t * out_size_bytes
) {
    zero_outputs(out_w, out_h, out_size_bytes);

    if (!g_sd_ctx) {
        std::fprintf(stderr, "sd_img2img_rgba: ctx not initialized\n");
        return nullptr;
    }
    if (!init_image_rgba || init_image_w <= 0 || init_image_h <= 0) {
        std::fprintf(stderr, "sd_img2img_rgba: invalid init image\n");
        return nullptr;
    }
    if (!prompt || prompt[0] == '\0') {
        std::fprintf(stderr, "sd_img2img_rgba: prompt null/empty\n");
        return nullptr;
    }

    // The caller guarantees init_image_w * init_image_h RGBA pixels (the Kotlin side checks it).
    const size_t init_bytes = llamatik::rgba_size(init_image_w, init_image_h);
    if (init_bytes == 0) {
        std::fprintf(stderr, "sd_img2img_rgba: init image too large\n");
        return nullptr;
    }
    const std::vector<uint8_t> initCopy(init_image_rgba, init_image_rgba + init_bytes);

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);

    gen.prompt = prompt;
    gen.negative_prompt = (negative_prompt && negative_prompt[0]) ? negative_prompt : "";
    gen.width  = (int) width;
    gen.height = (int) height;
    gen.seed   = (int64_t) seed;
    gen.strength = strength;

    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfg_scale;

    gen.init_image.data    = const_cast<uint8_t *>(initCopy.data());
    gen.init_image.width   = (uint32_t) init_image_w;
    gen.init_image.height  = (uint32_t) init_image_h;
    gen.init_image.channel = 4;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    return first_image_to_malloc("sd_img2img_rgba", ok, result, out_w, out_h, out_size_bytes);
}

void sd_free_bytes(uint8_t * p) {
    if (p) std::free(p);
}

void sd_release(void) {
    if (g_sd_ctx) {
        free_sd_ctx(g_sd_ctx);
        g_sd_ctx = nullptr;
    }
    g_sd_model_path.clear();
    g_sd_vae_path.clear();
    g_sd_t5xxl_path.clear();
    g_sd_clip_vision_path.clear();
}

int32_t sd_supports_video_generation(void) {
    if (!g_sd_ctx) return 0;
    return sd_ctx_supports_video_generation(g_sd_ctx) ? 1 : 0;
}

// Returns a malloc'd packed buffer: [frameCount LE][width LE][height LE][fps LE][RGBA frames...]
// Caller must free with sd_free_video_frames().
uint8_t * sd_txt2video_frames(
        const char * prompt,
        const char * negative_prompt,
        int32_t width,
        int32_t height,
        int32_t video_frames,
        int32_t fps,
        float cfg_scale,
        int64_t seed,
        int32_t * out_total_size
) {
    if (out_total_size) *out_total_size = 0;
    if (!g_sd_ctx || !prompt || prompt[0] == '\0') return nullptr;

    sd_vid_gen_params_t gen;
    sd_vid_gen_params_init(&gen);
    gen.prompt = prompt;
    gen.negative_prompt = (negative_prompt && negative_prompt[0]) ? negative_prompt : "";
    gen.width = (int) width;
    gen.height = (int) height;
    gen.video_frames = (int) video_frames;
    gen.fps = (int) fps;
    gen.seed = seed;
    gen.sample_params.guidance.txt_cfg = cfg_scale;

    sd_video_generation_result_t * raw_result = nullptr;
    const bool ok = generate_video(g_sd_ctx, &gen, &raw_result);
    const SdVideoResult result(raw_result);
    if (!ok || !result) return nullptr;
    return frames_to_malloc(result->frames, result->frame_count, result->fps, out_total_size);
}

void sd_free_video_frames(uint8_t * p) {
    if (p) std::free(p);
}

} // extern "C"


// -----------------------------------------------------------------------------
// Progress, ControlNet, video upscaler (see stable_diffusion_bridge.h)
// -----------------------------------------------------------------------------

extern "C" {

void sd_bridge_set_progress_callback(sd_bridge_progress_cb cb, void * user) {
    g_sd_progress_cb   = cb;
    g_sd_progress_user = user;
}

int32_t sd_load_control_net(const char * path) {
    if (!g_sd_ctx || !path || path[0] == '\0') return 0;
    return sd_ctx_load_control_net(g_sd_ctx, path) ? 1 : 0;
}

int32_t sd_unload_control_net(void) {
    if (!g_sd_ctx) return 0;
    return sd_ctx_unload_control_net(g_sd_ctx) ? 1 : 0;
}

int32_t sd_has_control_net(void) {
    if (!g_sd_ctx) return 0;
    return sd_ctx_has_control_net(g_sd_ctx) ? 1 : 0;
}

uint8_t * sd_generate_with_control_rgba(
        const uint8_t * control_image_rgba,
        int32_t control_w,
        int32_t control_h,
        int32_t control_type,
        const char * prompt,
        const char * negative_prompt,
        int32_t width,
        int32_t height,
        int32_t steps,
        float cfg_scale,
        float control_strength,
        int64_t seed,
        int32_t * out_w,
        int32_t * out_h,
        int32_t * out_size_bytes
) {
    zero_outputs(out_w, out_h, out_size_bytes);

    if (!g_sd_ctx || !sd_ctx_has_control_net(g_sd_ctx)) {
        std::fprintf(stderr, "sd_generate_with_control_rgba: no context or control net\n");
        return nullptr;
    }
    if (!prompt || prompt[0] == '\0' || !control_image_rgba || control_w <= 0 || control_h <= 0) return nullptr;
    if (control_type < 0 || control_type >= (int32_t) SD_CONTROL_TYPE_COUNT) return nullptr;

    // Copy: the caller's buffer is only valid for the duration of this call.
    std::vector<uint8_t> control(control_image_rgba, control_image_rgba + (size_t) control_w * (size_t) control_h * 4);

    sd_img_gen_params_t gen;
    sd_img_gen_params_init(&gen);
    gen.prompt = prompt;
    gen.negative_prompt = (negative_prompt && negative_prompt[0]) ? negative_prompt : "";
    gen.width  = (int) width;
    gen.height = (int) height;
    gen.seed   = (int64_t) seed;
    gen.sample_params.sample_steps = (int) steps;
    gen.sample_params.guidance.txt_cfg = (float) cfg_scale;

    gen.control_image.data    = control.data();
    gen.control_image.width   = (uint32_t) control_w;
    gen.control_image.height  = (uint32_t) control_h;
    gen.control_image.channel = 4;
    gen.control_strength      = control_strength;
    gen.control_type          = (enum sd_control_type_t) control_type;

    sd_image_generation_result_t * raw_result = nullptr;
    const bool ok = generate_image(g_sd_ctx, &gen, &raw_result);
    const SdImageResult result(raw_result);
    return first_image_to_malloc("sd_generate_with_control_rgba", ok, result, out_w, out_h, out_size_bytes);
}

// ---- video upscaler ----

static video_upscaler_ctx_t * g_vu_ctx = nullptr;

int32_t vu_init(const char * diffusion_model_path, const char * vae_path, int32_t upscale_factor, int32_t threads) {
    if (!diffusion_model_path || !diffusion_model_path[0] || !vae_path || !vae_path[0]) return 0;
    if (g_vu_ctx) {
        free_video_upscaler_ctx(g_vu_ctx);
        g_vu_ctx = nullptr;
    }
    sd_video_upscaler_ctx_params_t params;
    sd_video_upscaler_ctx_params_init(&params);
    params.diffusion_model_path = diffusion_model_path;
    params.vae_path             = vae_path;
    params.upscale_factor       = (int) upscale_factor;
    if (threads > 0) params.n_threads = (int) threads;
    g_vu_ctx = new_video_upscaler_ctx(&params);
    return g_vu_ctx ? 1 : 0;
}

int32_t vu_is_loaded(void) {
    return g_vu_ctx ? 1 : 0;
}

void vu_release(void) {
    if (g_vu_ctx) {
        free_video_upscaler_ctx(g_vu_ctx);
        g_vu_ctx = nullptr;
    }
}

uint8_t * vu_upscale(const uint8_t * packed, int32_t packed_size, int64_t seed,
                     int32_t window_size, int32_t temporal_chunk_size, int32_t * out_total_size) {
    if (out_total_size) *out_total_size = 0;
    if (!g_vu_ctx || !packed || packed_size < (int32_t) llamatik::kPackedHeaderBytes) return nullptr;

    llamatik::PackedFramesHeader header;
    if (!llamatik::read_packed_header(packed, (size_t) packed_size, header)) return nullptr;

    const size_t in_frame_bytes = llamatik::rgba_size(header.width, header.height);
    if (in_frame_bytes == 0
            || (uint64_t) packed_size < llamatik::kPackedHeaderBytes + (uint64_t) header.frame_count * in_frame_bytes) {
        return nullptr;
    }

    // The upscaler takes RGB frames: they are converted into one buffer, so the frames stay contiguous.
    const size_t pixels = (size_t) header.width * (size_t) header.height;
    const size_t rgb_frame_bytes = pixels * 3;
    std::vector<uint8_t> rgb((size_t) header.frame_count * rgb_frame_bytes);
    std::vector<sd_image_t> frames((size_t) header.frame_count);
    for (int32_t i = 0; i < header.frame_count; i++) {
        uint8_t * dst = rgb.data() + (size_t) i * rgb_frame_bytes;
        llamatik::write_rgb_from_rgba(packed + llamatik::kPackedHeaderBytes + (size_t) i * in_frame_bytes,
                                      pixels, dst);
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
    if (seed >= 0) params.seed = seed;
    if (window_size > 0)         params.window_size         = (int) window_size;
    if (temporal_chunk_size > 0) params.temporal_chunk_size = (int) temporal_chunk_size;

    sd_video_generation_result_t * raw_result = nullptr;
    const bool ok = upscale_video(g_vu_ctx, &params, &raw_result);
    const SdVideoResult result(raw_result);
    if (!ok || !result) {
        std::fprintf(stderr, "vu_upscale: upscale_video failed\n");
        return nullptr;
    }
    return frames_to_malloc(result->frames, result->frame_count, result->fps > 0 ? result->fps : header.fps,
                            out_total_size);
}

void vu_free(uint8_t * p) {
    if (p) std::free(p);
}

} // extern "C"
