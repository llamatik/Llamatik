// Stub implementation of the whisper_stt C API, compiled instead of whisper_stt.cpp when the
// library is built with -Pllamatik.whisper=false (LLAMATIK_WHISPER=OFF). It keeps the Kotlin/Native
// cinterop bindings linkable while reporting that speech-to-text is unavailable.
#include <cstdlib>

#include "whisper_stt.h"

extern "C" {

int32_t whisper_stt_init(const char * /*model_path*/) { return 0; }

char *whisper_stt_transcribe_wav(const char * /*wav_path*/, const char * /*language*/, const char * /*initial_prompt*/) {
    return nullptr;
}

char *whisper_stt_transcribe_wav_segments(const char * /*wav_path*/, const char * /*language*/,
                                          const char * /*initial_prompt*/, int /*translate*/, int /*diarize*/) {
    return nullptr;
}

void whisper_stt_release(void) {}

void whisper_stt_free_string(char *p) { std::free(p); }

} // extern "C"
