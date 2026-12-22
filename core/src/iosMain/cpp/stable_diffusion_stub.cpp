// Stub implementation of the stable_diffusion_bridge C API (sd_* and vu_*), compiled instead of
// stable_diffusion_embed.cpp when the library is built with -Pllamatik.stableDiffusion=false
// (LLAMATIK_STABLE_DIFFUSION=OFF). It keeps the Kotlin/Native cinterop bindings linkable while
// reporting that image/video generation is unavailable.
#include <cstdlib>

#include "stable_diffusion_bridge.h"

extern "C" {

int32_t sd_init(const char *, int32_t, const char *, const char *, const char *) { return 0; }

uint8_t *sd_txt2img_rgba(const char *, const char *, int32_t, int32_t, int32_t, float, int64_t,
                         int32_t *out_w, int32_t *out_h, int32_t *out_size_bytes) {
    if (out_w) *out_w = 0;
    if (out_h) *out_h = 0;
    if (out_size_bytes) *out_size_bytes = 0;
    return nullptr;
}

uint8_t *sd_img2img_rgba(const uint8_t *, int32_t, int32_t, const char *, const char *, int32_t, int32_t,
                         int32_t, float, float, int64_t, int32_t *out_w, int32_t *out_h,
                         int32_t *out_size_bytes) {
    if (out_w) *out_w = 0;
    if (out_h) *out_h = 0;
    if (out_size_bytes) *out_size_bytes = 0;
    return nullptr;
}

void sd_free_bytes(uint8_t *p) { std::free(p); }
void sd_release(void) {}

int32_t sd_supports_video_generation(void) { return 0; }

uint8_t *sd_txt2video_frames(const char *, const char *, int32_t, int32_t, int32_t, int32_t, float, int64_t,
                             int32_t *out_total_size) {
    if (out_total_size) *out_total_size = 0;
    return nullptr;
}

void sd_free_video_frames(uint8_t *p) { std::free(p); }

void sd_bridge_set_progress_callback(sd_bridge_progress_cb, void *) {}

int32_t sd_load_control_net(const char *) { return 0; }
int32_t sd_unload_control_net(void) { return 0; }
int32_t sd_has_control_net(void) { return 0; }

uint8_t *sd_generate_with_control_rgba(const uint8_t *, int32_t, int32_t, int32_t, const char *, const char *,
                                       int32_t, int32_t, int32_t, float, float, int64_t, int32_t *out_w,
                                       int32_t *out_h, int32_t *out_size_bytes) {
    if (out_w) *out_w = 0;
    if (out_h) *out_h = 0;
    if (out_size_bytes) *out_size_bytes = 0;
    return nullptr;
}

int32_t vu_init(const char *, const char *, int32_t, int32_t) { return 0; }
int32_t vu_is_loaded(void) { return 0; }
void vu_release(void) {}

uint8_t *vu_upscale(const uint8_t *, int32_t, int64_t, int32_t, int32_t, int32_t *out_total_size) {
    if (out_total_size) *out_total_size = 0;
    return nullptr;
}

void vu_free(uint8_t *p) { std::free(p); }

} // extern "C"
