#pragma once

// Ownership and pixel conversion for stable-diffusion.cpp results, shared by the JNI glue and the
// iOS C API.

#include <cstddef>
#include <cstdint>
#include <memory>
#include <vector>

#include "stable-diffusion.h"

namespace llamatik {

struct SdImageResultDeleter {
    void operator()(sd_image_generation_result_t *r) const { free_sd_image_generation_result(r); }
};
struct SdVideoResultDeleter {
    void operator()(sd_video_generation_result_t *r) const { free_sd_video_generation_result(r); }
};
using SdImageResult = std::unique_ptr<sd_image_generation_result_t, SdImageResultDeleter>;
using SdVideoResult = std::unique_ptr<sd_video_generation_result_t, SdVideoResultDeleter>;

// The first image of a result, or nullptr when generation produced none.
inline const sd_image_t *first_image(const SdImageResult &result) {
    if (!result || result->count == 0) return nullptr;
    const sd_image_t &img = result->items[0].image;
    if (!img.data || img.width == 0 || img.height == 0) return nullptr;
    return &img;
}

inline bool is_known_channel_count(uint32_t channel) { return channel == 1 || channel == 3 || channel == 4; }

// Writes a 1-, 3- or 4-channel image as RGBA into `dst`, which must hold width * height * 4 bytes.
// The caller checks the channel count with is_known_channel_count() first.
inline void write_rgba(const sd_image_t &img, uint8_t *dst) {
    const size_t pixels = (size_t) img.width * (size_t) img.height;
    const uint8_t *src = img.data;
    for (size_t i = 0; i < pixels; i++) {
        uint8_t *px = dst + i * 4;
        switch (img.channel) {
            case 4: px[0] = src[i * 4]; px[1] = src[i * 4 + 1]; px[2] = src[i * 4 + 2]; px[3] = src[i * 4 + 3]; break;
            case 3: px[0] = src[i * 3]; px[1] = src[i * 3 + 1]; px[2] = src[i * 3 + 2]; px[3] = 255; break;
            default: px[0] = px[1] = px[2] = src[i]; px[3] = 255; break;
        }
    }
}

// Packs `pixels` RGBA pixels at `src` into RGB at `dst`, which must hold pixels * 3 bytes.
inline void write_rgb_from_rgba(const uint8_t *src, size_t pixels, uint8_t *dst) {
    for (size_t i = 0; i < pixels; i++) {
        dst[i * 3 + 0] = src[i * 4 + 0];
        dst[i * 3 + 1] = src[i * 4 + 1];
        dst[i * 3 + 2] = src[i * 4 + 2];
    }
}

inline void write_le_i32(uint8_t *b, int32_t v) {
    b[0] = (uint8_t) (v & 0xFF);
    b[1] = (uint8_t) ((v >> 8) & 0xFF);
    b[2] = (uint8_t) ((v >> 16) & 0xFF);
    b[3] = (uint8_t) ((v >> 24) & 0xFF);
}

inline int32_t read_le_i32(const uint8_t *b) {
    return (int32_t) ((uint32_t) b[0] | ((uint32_t) b[1] << 8) | ((uint32_t) b[2] << 16) | ((uint32_t) b[3] << 24));
}

// Video frames are packed as [frameCount int32 LE][width int32 LE][height int32 LE][fps int32 LE]
// followed by frameCount * (width * height * 4) bytes of RGBA.
constexpr size_t kPackedHeaderBytes = 16;

// The header of that layout, as read back by a consumer such as the video upscaler.
struct PackedFramesHeader {
    int32_t frame_count;
    int32_t width;
    int32_t height;
    int32_t fps;
};

// Reads the header at the start of `bytes`. False when the buffer is too short or the frame count or
// a dimension is not positive.
inline bool read_packed_header(const uint8_t *bytes, size_t size, PackedFramesHeader &out) {
    if (!bytes || size < kPackedHeaderBytes) return false;
    out.frame_count = read_le_i32(bytes + 0);
    out.width       = read_le_i32(bytes + 4);
    out.height      = read_le_i32(bytes + 8);
    out.fps         = read_le_i32(bytes + 12);
    return out.frame_count > 0 && out.width > 0 && out.height > 0;
}

// The packed size of `frames`, or 0 when they cannot be packed: no frames, an empty frame, a frame
// of another size than the first one, an unknown channel count, or more than a Java array holds.
// Callers allocate this many bytes once and write the frames straight into it, so that a video is
// never held twice.
inline size_t packed_frames_size(const sd_image_t *frames, int frame_count) {
    if (!frames || frame_count <= 0) return 0;
    const uint32_t w = frames[0].width;
    const uint32_t h = frames[0].height;
    if (w == 0 || h == 0) return 0;
    for (int i = 0; i < frame_count; i++) {
        const sd_image_t &img = frames[i];
        if (!img.data || img.width != w || img.height != h || !is_known_channel_count(img.channel)) return 0;
    }
    const uint64_t total = kPackedHeaderBytes + (uint64_t) frame_count * w * h * 4;
    return total > (uint64_t) INT32_MAX ? 0 : (size_t) total;
}

// Writes the header for frames that packed_frames_size() accepted.
inline void write_packed_header(uint8_t *header, const sd_image_t *frames, int frame_count, int fps) {
    write_le_i32(header + 0, (int32_t) frame_count);
    write_le_i32(header + 4, (int32_t) frames[0].width);
    write_le_i32(header + 8, (int32_t) frames[0].height);
    write_le_i32(header + 12, (int32_t) fps);
}

// width * height * 4 for a caller-supplied RGBA image, or 0 when a dimension is not positive or the
// size does not fit in a Java array. Computed in 64 bits: on 32-bit Android ABIs a size_t product
// would wrap and accept an array far shorter than the image.
inline size_t rgba_size(int32_t width, int32_t height) {
    if (width <= 0 || height <= 0) return 0;
    const uint64_t bytes = (uint64_t) width * (uint64_t) height * 4;
    return bytes > (uint64_t) INT32_MAX ? 0 : (size_t) bytes;
}

} // namespace llamatik
