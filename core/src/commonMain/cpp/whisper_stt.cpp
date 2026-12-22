#include "whisper_stt.h"

#include <string>
#include <mutex>

#include <vector>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <cstdlib>

#include "whisper.h"

static std::mutex g_mu;
static whisper_context* g_ctx = nullptr;
static std::string g_model_path;  // path of the model in g_ctx

int whisper_stt_init(const char* model_path) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (!model_path) return 0;
    if (g_ctx && g_model_path == model_path) return 1;

    whisper_context_params cparams = whisper_context_default_params();
    // Keep defaults; you can customize later (GPU/Metal/etc)

    // A call with another path switches models. The current model is freed only once the new one has
    // loaded, so a failed load keeps it.
    whisper_context* new_ctx = whisper_init_from_file_with_params(model_path, cparams);
    if (!new_ctx) return 0;

    if (g_ctx) whisper_free(g_ctx);
    g_ctx = new_ctx;
    g_model_path = model_path;
    return 1;
}

// Minimal WAV loader: only PCM16 mono 16kHz. Accepts plain PCM and WAVE_FORMAT_EXTENSIBLE with the
// PCM subformat, skips unknown chunks (with the pad byte RIFF adds after an odd-sized chunk), and reads
// no more samples than the file holds, so a header that was never patched (data size 0 or 0xFFFFFFFF,
// as streaming recorders write it) neither over-allocates nor fails.
static bool load_wav_pcm16_mono_16k(const char* path, std::vector<float>& out) {
    FILE* f = std::fopen(path, "rb");
    if (!f) return false;

    std::fseek(f, 0, SEEK_END);
    const long fileSize = std::ftell(f);
    if (fileSize < 0) { std::fclose(f); return false; }
    std::fseek(f, 0, SEEK_SET);

    auto read_u32 = [&](uint32_t& v) {
        return std::fread(&v, 4, 1, f) == 1;
    };
    auto read_u16 = [&](uint16_t& v) {
        return std::fread(&v, 2, 1, f) == 1;
    };

    char riff[4];
    if (std::fread(riff, 1, 4, f) != 4) { std::fclose(f); return false; }
    uint32_t riffSize;
    if (!read_u32(riffSize)) { std::fclose(f); return false; }
    char wave[4];
    if (std::fread(wave, 1, 4, f) != 4) { std::fclose(f); return false; }

    if (std::memcmp(riff, "RIFF", 4) != 0 || std::memcmp(wave, "WAVE", 4) != 0) {
        std::fclose(f);
        return false;
    }

    bool fmtFound = false, dataFound = false;
    uint16_t audioFormat = 0, numChannels = 0, bitsPerSample = 0;
    uint32_t sampleRate = 0;
    long dataPos = 0;
    int64_t dataSize = 0;

    while (!dataFound) {
        char id[4];
        if (std::fread(id, 1, 4, f) != 4) break;

        uint32_t size;
        if (!read_u32(size)) break;
        const long chunkPos = std::ftell(f);

        if (std::memcmp(id, "fmt ", 4) == 0 && size >= 16) {
            fmtFound = true;

            read_u16(audioFormat);
            read_u16(numChannels);
            read_u32(sampleRate);

            uint32_t byteRate;
            read_u32(byteRate);

            uint16_t blockAlign;
            read_u16(blockAlign);

            read_u16(bitsPerSample);

            // WAVE_FORMAT_EXTENSIBLE: the real format is the first two bytes of the subformat GUID.
            if (audioFormat == 0xFFFE && size >= 40) {
                std::fseek(f, chunkPos + 24, SEEK_SET);
                read_u16(audioFormat);
            }
        } else if (std::memcmp(id, "data", 4) == 0) {
            // The data chunk runs to the end of the file at most, whatever its header says.
            dataFound = true;
            dataPos = chunkPos;
            // Compared in 64 bits: long is 32-bit on Windows and 32-bit Android.
            const int64_t remaining = (int64_t)fileSize - chunkPos;
            dataSize = (size == 0 || (int64_t)size > remaining) ? remaining : (int64_t)size;
            break;
        }

        // Chunks are padded to an even size. Stop at a chunk that claims to run past the end.
        const int64_t next = (int64_t)chunkPos + size + (size & 1);
        if (next > fileSize) break;
        std::fseek(f, (long)next, SEEK_SET);
    }

    if (!fmtFound || !dataFound) { std::fclose(f); return false; }

    // PCM = 1, mono, 16kHz, 16-bit
    if (audioFormat != 1) { std::fclose(f); return false; }
    if (numChannels != 1) { std::fclose(f); return false; }
    if (sampleRate != 16000) { std::fclose(f); return false; }
    if (bitsPerSample != 16) { std::fclose(f); return false; }

    std::fseek(f, dataPos, SEEK_SET);

    const size_t n = (size_t)(dataSize / 2);
    std::vector<int16_t> samples(n);
    const size_t got = n ? std::fread(samples.data(), 2, n, f) : 0;
    std::fclose(f);

    out.resize(got);
    for (size_t i = 0; i < got; i++) {
        out[i] = (float)samples[i] / 32768.0f;
    }
    return true;
}

char* whisper_stt_transcribe_wav(const char* wav_path, const char* language, const char* initial_prompt) {
    std::lock_guard<std::mutex> lock(g_mu);

    if (!g_ctx) {
        return ::strdup("ERROR: Whisper not initialized");
    }

    std::vector<float> pcmf;
    if (!load_wav_pcm16_mono_16k(wav_path, pcmf)) {
        return ::strdup("ERROR: WAV must be PCM16 mono 16kHz");
    }
    // whisper_full returns at once for empty input and leaves the previous call's segments in place.
    if (pcmf.empty()) {
        return ::strdup("ERROR: WAV has no audio samples");
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.translate = false;

    if (language && language[0]) {
        params.language = language;
    } else {
        params.language = "auto";
    }

    if (initial_prompt && initial_prompt[0]) {
        params.initial_prompt = initial_prompt;
    }

    if (whisper_full(g_ctx, params, pcmf.data(), (int)pcmf.size()) != 0) {
        return ::strdup("ERROR: whisper_full failed");
    }

    std::string result;
    const int n = whisper_full_n_segments(g_ctx);
    for (int i = 0; i < n; i++) {
        const char* seg = whisper_full_get_segment_text(g_ctx, i);
        if (seg) result += seg;
    }

    return ::strdup(result.c_str());
}

// Minimal JSON string-content escaper (appends escaped [s] into [out]).
static void json_escape(const char* s, std::string& out) {
    if (!s) return;
    for (const char* p = s; *p; ++p) {
        const unsigned char c = static_cast<unsigned char>(*p);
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
                    out += static_cast<char>(c);
                }
        }
    }
}

// Segment-aware transcription. Same whisper_full call as
// whisper_stt_transcribe_wav (translate=false — language-PRESERVING), but returns
// a JSON document exposing per-segment text + timestamps (ms) + the tinydiarize
// speaker-turn flag, plus the whole-audio detected language code. This is the
// surface FR-20 (language-aware original + code-switch structuring) and FR-21
// (diarization / conversation view) consume — the flat transcribeWav concatenates
// segments and drops all of this.
//
// Shape:
//   {"language":"de","segments":[
//       {"text":"Guten Morgen.","t0":0,"t1":1200,"speaker_turn_next":false}, ...
//   ]}
// t0/t1 are milliseconds. speaker_turn_next is meaningful only with a tinydiarize
// (…-tdrz) model; it is always false for regular models (never throws).
char* whisper_stt_transcribe_wav_segments(const char* wav_path, const char* language, const char* initial_prompt, int translate, int diarize) {
    std::lock_guard<std::mutex> lock(g_mu);

    if (!g_ctx) {
        return ::strdup("{\"error\":\"Whisper not initialized\"}");
    }

    std::vector<float> pcmf;
    if (!load_wav_pcm16_mono_16k(wav_path, pcmf)) {
        return ::strdup("{\"error\":\"WAV must be PCM16 mono 16kHz\"}");
    }
    if (pcmf.empty()) {
        return ::strdup("{\"error\":\"WAV has no audio samples\"}");
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.translate = translate != 0;
    params.tdrz_enable = diarize != 0;

    if (language && language[0]) {
        params.language = language;
    } else {
        params.language = "auto";
    }
    if (initial_prompt && initial_prompt[0]) {
        params.initial_prompt = initial_prompt;
    }

    if (whisper_full(g_ctx, params, pcmf.data(), (int)pcmf.size()) != 0) {
        return ::strdup("{\"error\":\"whisper_full failed\"}");
    }

    const int lang_id = whisper_full_lang_id(g_ctx);
    const char* lang_str = (lang_id >= 0) ? whisper_lang_str(lang_id) : "";

    std::string result = "{\"language\":\"";
    json_escape(lang_str ? lang_str : "", result);
    result += "\",\"segments\":[";

    const int n = whisper_full_n_segments(g_ctx);
    for (int i = 0; i < n; i++) {
        if (i > 0) result += ",";
        const char* seg = whisper_full_get_segment_text(g_ctx, i);
        const long long t0 = static_cast<long long>(whisper_full_get_segment_t0(g_ctx, i)) * 10; // csec → msec
        const long long t1 = static_cast<long long>(whisper_full_get_segment_t1(g_ctx, i)) * 10;
        const bool turn = whisper_full_get_segment_speaker_turn_next(g_ctx, i);

        result += "{\"text\":\"";
        json_escape(seg ? seg : "", result);
        char buf[96];
        std::snprintf(buf, sizeof(buf),
                      "\",\"t0\":%lld,\"t1\":%lld,\"speaker_turn_next\":%s}",
                      t0, t1, turn ? "true" : "false");
        result += buf;
    }
    result += "]}";

    return ::strdup(result.c_str());
}

void whisper_stt_release(void) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (g_ctx) {
        whisper_free(g_ctx);
        g_ctx = nullptr;
    }
    g_model_path.clear();
}

void whisper_stt_free_string(char* p) {
    if (p) std::free(p);
}
