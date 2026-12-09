#include "whisper.h"

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#if defined(__APPLE__)
#include <TargetConditionals.h>
#endif

static struct whisper_context *g_whisper_ctx = nullptr;

// Minimal WAV reader for PCM16 LE.
// Converts to mono float32 [-1, 1]. Returns true on success.
static bool read_wav_pcm16le_to_f32_mono(const char *path, std::vector<float> &out) {
    out.clear();

    if (!path || path[0] == '\0') return false;

    FILE *f = std::fopen(path, "rb");
    if (!f) return false;

    std::fseek(f, 0, SEEK_END);
    const long file_size = std::ftell(f);
    if (file_size < 0) { std::fclose(f); return false; }
    std::fseek(f, 0, SEEK_SET);

    auto rd_u32 = [&](uint32_t &v) -> bool {
        uint8_t b[4];
        if (std::fread(b, 1, 4, f) != 4) return false;
        v = (uint32_t)b[0] | ((uint32_t)b[1] << 8) | ((uint32_t)b[2] << 16) | ((uint32_t)b[3] << 24);
        return true;
    };

    auto rd_u16 = [&](uint16_t &v) -> bool {
        uint8_t b[2];
        if (std::fread(b, 1, 2, f) != 2) return false;
        v = (uint16_t)b[0] | ((uint16_t)b[1] << 8);
        return true;
    };

    char riff[4];
    if (std::fread(riff, 1, 4, f) != 4 || std::memcmp(riff, "RIFF", 4) != 0) {
        std::fclose(f);
        return false;
    }

    uint32_t riff_size = 0;
    if (!rd_u32(riff_size)) { std::fclose(f); return false; }

    char wave[4];
    if (std::fread(wave, 1, 4, f) != 4 || std::memcmp(wave, "WAVE", 4) != 0) {
        std::fclose(f);
        return false;
    }

    bool have_fmt = false;
    bool have_data = false;

    uint16_t audio_format = 0;   // 1 = PCM
    uint16_t num_channels = 0;
    uint32_t sample_rate = 0;
    uint16_t bits_per_sample = 0;

    std::vector<uint8_t> data_bytes;

    while (!have_data) {
        char chunk_id[4];
        if (std::fread(chunk_id, 1, 4, f) != 4) break;

        uint32_t chunk_size = 0;
        if (!rd_u32(chunk_size)) break;
        const long body = std::ftell(f);

        if (std::memcmp(chunk_id, "fmt ", 4) == 0) {
            if (chunk_size < 16) { std::fclose(f); return false; }

            if (!rd_u16(audio_format)) { std::fclose(f); return false; }
            if (!rd_u16(num_channels)) { std::fclose(f); return false; }
            if (!rd_u32(sample_rate))  { std::fclose(f); return false; }

            uint32_t byte_rate = 0;
            uint16_t block_align = 0;
            if (!rd_u32(byte_rate))   { std::fclose(f); return false; }
            if (!rd_u16(block_align)) { std::fclose(f); return false; }

            if (!rd_u16(bits_per_sample)) { std::fclose(f); return false; }

            // WAVE_FORMAT_EXTENSIBLE: the real format is the first two bytes of the subformat GUID.
            if (audio_format == 0xFFFE && chunk_size >= 40) {
                std::fseek(f, body + 24, SEEK_SET);
                if (!rd_u16(audio_format)) { std::fclose(f); return false; }
            }
            std::fseek(f, body + (long)chunk_size, SEEK_SET);

            have_fmt = true;
        } else if (std::memcmp(chunk_id, "data", 4) == 0) {
            // The data chunk runs to the end of the file at most, whatever its header says: a
            // header that was never patched (size 0 or 0xFFFFFFFF, as streaming recorders write it)
            // would otherwise read nothing or allocate 4 GB.
            const long remaining = file_size - body;
            const size_t n = (chunk_size == 0 || (long)chunk_size > remaining) ? (size_t)remaining : chunk_size;
            data_bytes.resize(n);
            if (n > 0 && std::fread(data_bytes.data(), 1, n, f) != n) {
                std::fclose(f);
                return false;
            }
            have_data = true;
        } else {
            std::fseek(f, (long)chunk_size, SEEK_CUR);
        }

        if (chunk_size & 1) std::fseek(f, 1, SEEK_CUR);
    }

    std::fclose(f);

    if (!have_fmt || !have_data) return false;
    if (audio_format != 1) return false;      // PCM only
    if (bits_per_sample != 16) return false;  // PCM16 only
    if (sample_rate != 16000) return false;   // whisper requires 16kHz
    if (num_channels < 1 || num_channels > 2) return false;

    const size_t frame_size = (size_t)num_channels * 2;
    if (data_bytes.size() < frame_size) return false;

    const size_t n_frames = data_bytes.size() / frame_size;
    out.reserve(n_frames);

    auto s16_at = [&](size_t byte_index) -> int16_t {
        const uint8_t lo = data_bytes[byte_index + 0];
        const uint8_t hi = data_bytes[byte_index + 1];
        return (int16_t)((hi << 8) | lo);
    };

    for (size_t i = 0; i < n_frames; ++i) {
        const size_t base = i * frame_size;

        if (num_channels == 1) {
            const int16_t s = s16_at(base);
            out.push_back((float)s / 32768.0f);
        } else {
            const int16_t l = s16_at(base);
            const int16_t r = s16_at(base + 2);
            const float mono = (((float)l + (float)r) * 0.5f) / 32768.0f;
            out.push_back(mono);
        }
    }

    return !out.empty();
}

extern "C" {

// Returns 1 on success, 0 on failure.
int32_t whisper_stt_init(const char *model_path) {
    if (g_whisper_ctx) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
    }

    if (!model_path || model_path[0] == '\0') {
        std::fprintf(stderr, "whisper_stt_init: model_path is null/empty\n");
        return 0;
    }

    std::fprintf(stderr, "whisper_stt_init: loading model from '%s'\n", model_path);

    struct whisper_context_params cparams = whisper_context_default_params();

    // Simulator: disable GPU/flash_attn (Metal simulator can be flaky)
#if defined(__APPLE__) && defined(TARGET_OS_SIMULATOR) && TARGET_OS_SIMULATOR
    cparams.use_gpu = false;
    cparams.flash_attn = false;
#else
    cparams.use_gpu = true;
    cparams.flash_attn = true;
#endif

    g_whisper_ctx = whisper_init_from_file_with_params(model_path, cparams);
    if (!g_whisper_ctx) {
        std::fprintf(stderr, "whisper_stt_init: FAILED to load model from '%s'\n", model_path);
        return 0;
    }

    return 1;
}

// Returns malloc'ed UTF-8 string. Caller must free via whisper_stt_free_string.
char *whisper_stt_transcribe_wav(const char *wav_path, const char *language, const char *initial_prompt) {
    if (!g_whisper_ctx) {
        std::fprintf(stderr, "whisper_stt_transcribe_wav: context not initialized\n");
        return ::strdup("");
    }
    if (!wav_path || wav_path[0] == '\0') {
        std::fprintf(stderr, "whisper_stt_transcribe_wav: wav_path is null/empty\n");
        return ::strdup("");
    }

    std::vector<float> pcmf32;
    if (!read_wav_pcm16le_to_f32_mono(wav_path, pcmf32)) {
        std::fprintf(stderr, "whisper_stt_transcribe_wav: failed to read wav '%s'\n", wav_path);
        return ::strdup("");
    }

    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;

    if (language && language[0] != '\0') {
        params.language = language;   // "en", "es", "fr", "de", "ru", "zh", ...
        params.translate = false;
    } else {
        params.language = "auto";
        params.translate = false;
    }

    if (initial_prompt && initial_prompt[0] != '\0') {
        params.initial_prompt = initial_prompt;
    }

    const int rc = whisper_full(g_whisper_ctx, params, pcmf32.data(), (int)pcmf32.size());
    if (rc != 0) {
        std::fprintf(stderr, "whisper_stt_transcribe_wav: whisper_full failed rc=%d\n", rc);
        return ::strdup("");
    }

    std::string out;
    const int n_segments = whisper_full_n_segments(g_whisper_ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char *txt = whisper_full_get_segment_text(g_whisper_ctx, i);
        if (txt) out += txt;
    }

    return ::strdup(out.c_str());
}

// Minimal JSON string-content escaper (appends escaped [s] into [out]).
static void json_escape(const char *s, std::string &out) {
    if (!s) return;
    for (const char *p = s; *p; ++p) {
        const unsigned char c = (unsigned char)*p;
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += (char)c;
                }
        }
    }
}

// Segment-aware transcription (see the header). Returns a malloc'ed JSON string:
//   {"language":"de","segments":[{"text":"…","t0":0,"t1":1200,"speaker_turn_next":false}]}
// t0/t1 are milliseconds; speaker_turn_next is meaningful only with a tinydiarize model.
// Caller must free via whisper_stt_free_string.
char *whisper_stt_transcribe_wav_segments(const char *wav_path, const char *language, const char *initial_prompt, int translate, int diarize) {
    if (!g_whisper_ctx) {
        return ::strdup("{\"error\":\"context not initialized\"}");
    }
    if (!wav_path || wav_path[0] == '\0') {
        return ::strdup("{\"error\":\"wav_path is null/empty\"}");
    }

    std::vector<float> pcmf32;
    if (!read_wav_pcm16le_to_f32_mono(wav_path, pcmf32)) {
        return ::strdup("{\"error\":\"failed to read wav\"}");
    }

    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    // [translate] whisper's built-in ORIGINAL→ENGLISH translation task (real Whisper
    // translation, not an LLM paraphrase). Off = language-preserving.
    params.translate = translate != 0;
    // [EXPERIMENTAL][TDRZ] tinydiarize speaker-turn detection (off by default;
    // only meaningful with a `…-tdrz` model).
    params.tdrz_enable = diarize != 0;

    if (language && language[0] != '\0') {
        params.language = language;
    } else {
        params.language = "auto";
    }
    if (initial_prompt && initial_prompt[0] != '\0') {
        params.initial_prompt = initial_prompt;
    }

    const int rc = whisper_full(g_whisper_ctx, params, pcmf32.data(), (int)pcmf32.size());
    if (rc != 0) {
        return ::strdup("{\"error\":\"whisper_full failed\"}");
    }

    const int lang_id = whisper_full_lang_id(g_whisper_ctx);
    const char *lang_str = (lang_id >= 0) ? whisper_lang_str(lang_id) : "";

    std::string out = "{\"language\":\"";
    json_escape(lang_str ? lang_str : "", out);
    out += "\",\"segments\":[";

    const int n_segments = whisper_full_n_segments(g_whisper_ctx);
    for (int i = 0; i < n_segments; ++i) {
        if (i > 0) out += ",";
        const char *txt = whisper_full_get_segment_text(g_whisper_ctx, i);
        const long long t0 = (long long)whisper_full_get_segment_t0(g_whisper_ctx, i) * 10; // csec → msec
        const long long t1 = (long long)whisper_full_get_segment_t1(g_whisper_ctx, i) * 10;
        const bool turn = whisper_full_get_segment_speaker_turn_next(g_whisper_ctx, i);

        out += "{\"text\":\"";
        json_escape(txt ? txt : "", out);
        char buf[96];
        std::snprintf(buf, sizeof(buf),
                      "\",\"t0\":%lld,\"t1\":%lld,\"speaker_turn_next\":%s}",
                      t0, t1, turn ? "true" : "false");
        out += buf;
    }
    out += "]}";

    return ::strdup(out.c_str());
}

void whisper_stt_release(void) {
    if (g_whisper_ctx) {
        whisper_free(g_whisper_ctx);
        g_whisper_ctx = nullptr;
    }
}

void whisper_stt_free_string(char *p) {
    if (p) std::free(p);
}

} // extern "C"
