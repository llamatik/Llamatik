#pragma once

// Context creation for stable-diffusion.cpp, shared by the JNI glue and the iOS C API.

#include <string>

#include "stable-diffusion.h"

namespace llamatik {

// A full checkpoint (SD1.x, SDXL, SVD) has no companion files and loads from model_path. A DiT-only
// model (Wan, LTX-Video, HunyuanVideo) always comes with companion files and must load from
// diffusion_model_path, so that its tensors receive the "model.diffusion_model." prefix that
// WanRunner/LTXRunner expects.
inline sd_ctx_t *create_sd_ctx(const std::string &model_path, int threads, const std::string &vae,
                               const std::string &t5xxl, const std::string &clip_vision) {
    const bool has_companion_files = !vae.empty() || !t5xxl.empty() || !clip_vision.empty();

    sd_ctx_t *ctx = nullptr;
    if (!has_companion_files) {
        sd_ctx_params_t params;
        sd_ctx_params_init(&params);
        params.model_path  = model_path.c_str();
        params.n_threads   = threads;
        params.enable_mmap = true;
        ctx = new_sd_ctx(&params);
    }

    if (!ctx) {
        sd_ctx_params_t params;
        sd_ctx_params_init(&params);
        params.diffusion_model_path = model_path.c_str();
        params.n_threads            = threads;
        params.enable_mmap          = true;
        params.vae_path             = vae.empty() ? nullptr : vae.c_str();
        params.t5xxl_path           = t5xxl.empty() ? nullptr : t5xxl.c_str();
        params.clip_vision_path     = clip_vision.empty() ? nullptr : clip_vision.c_str();
        ctx = new_sd_ctx(&params);
    }
    return ctx;
}

} // namespace llamatik
