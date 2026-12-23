cmake_minimum_required(VERSION 3.16)
project(llama_kmp_bridge C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# ---- iOS defaults (only if not passed in by Gradle) -------------------------
if(NOT DEFINED CMAKE_OSX_DEPLOYMENT_TARGET)
    set(CMAKE_OSX_DEPLOYMENT_TARGET "14.0" CACHE STRING "Min iOS version" FORCE)
endif()

# ---- Threading --------------------------------------------------------------
if(CMAKE_SYSTEM_NAME STREQUAL "iOS")
    set(THREADS_PREFER_PTHREAD_FLAG ON)
    set(CMAKE_THREAD_LIBS_INIT "-lpthread")
    set(CMAKE_HAVE_THREADS_LIBRARY 1)
    set(CMAKE_USE_WIN32_THREADS_INIT 0)
    set(CMAKE_USE_PTHREADS_INIT 1)
endif()
find_package(Threads REQUIRED)

# ---- Point to llama.cpp -----------------------------------------------------
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../llama.cpp")
set(MTMD_DIR "${LLAMA_CPP_DIR}/tools/mtmd")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found at: ${LLAMA_CPP_DIR}")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "Build llama as static library" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

# stable-diffusion.cpp compiles itself with GGML_MAX_NAME=160 (see its CMakeLists) but links
# against llama.cpp's ggml here. Every translation unit that touches struct ggml_tensor (ggml,
# llama, mtmd, whisper, SD, our JNI) must agree on its size, otherwise SD's tensor copies overrun
# ggml contexts and corrupt neighbouring tensors (GGML_ASSERT/abort crashes in image generation).
# Set directory-wide, before any subproject is added, so object libraries get it too.
add_compile_definitions(GGML_MAX_NAME=160)
add_subdirectory(${LLAMA_CPP_DIR} llama-local-build EXCLUDE_FROM_ALL)

set(LLAMA_COMMON_CPP           "${LLAMA_CPP_DIR}/common/common.cpp")
set(LLAMA_SAMPLING_CPP         "${LLAMA_CPP_DIR}/common/sampling.cpp")
set(LLAMA_LOG_CPP              "${LLAMA_CPP_DIR}/common/log.cpp")
set(LLAMA_SCHEMA_CPP           "${LLAMA_CPP_DIR}/common/json-schema-to-grammar.cpp")
set(LLAMA_JSON_CPP             "${LLAMA_CPP_DIR}/common/json.cpp")
set(LLAMA_REASONING_BUDGET_CPP "${LLAMA_CPP_DIR}/common/reasoning-budget.cpp")
set(LLAMA_UNICODE_CPP          "${LLAMA_CPP_DIR}/common/unicode.cpp")
set(LLAMA_FIT_CPP              "${LLAMA_CPP_DIR}/common/fit.cpp")
set(LLAMA_DEBUG_CPP            "${LLAMA_CPP_DIR}/common/debug.cpp")
set(LLAMA_SPECULATIVE_CPP      "${LLAMA_CPP_DIR}/common/speculative.cpp")
set(LLAMA_NGRAM_CACHE_CPP      "${LLAMA_CPP_DIR}/common/ngram-cache.cpp")
set(LLAMA_NGRAM_MAP_CPP        "${LLAMA_CPP_DIR}/common/ngram-map.cpp")
set(LLAMA_NGRAM_MOD_CPP        "${LLAMA_CPP_DIR}/common/ngram-mod.cpp")
set(LLAMA_BUILDINFO_IN    "${LLAMA_CPP_DIR}/common/build-info.cpp.in")

# New in llama.cpp v0.4.1
set(LLAMA_TRIE_CPP                     "${LLAMA_CPP_DIR}/common/trie.cpp")
set(LLAMA_PEG_PARSER_CPP               "${LLAMA_CPP_DIR}/common/peg-parser.cpp")
set(LLAMA_JSON_SCHEMA_CPP              "${LLAMA_CPP_DIR}/common/json-schema.cpp")
set(LLAMA_CHAT_CPP                     "${LLAMA_CPP_DIR}/common/chat.cpp")
set(LLAMA_CHAT_AUTO_HELPERS_CPP        "${LLAMA_CPP_DIR}/common/chat-auto-parser-helpers.cpp")
set(LLAMA_CHAT_AUTO_GEN_CPP            "${LLAMA_CPP_DIR}/common/chat-auto-parser-generator.cpp")
set(LLAMA_CHAT_DIFF_CPP                "${LLAMA_CPP_DIR}/common/chat-diff-analyzer.cpp")
set(LLAMA_CHAT_PEG_CPP                 "${LLAMA_CPP_DIR}/common/chat-peg-parser.cpp")
set(LLAMA_JINJA_DIR                    "${LLAMA_CPP_DIR}/common/jinja")
set(LLAMA_PARSERS_DIR                  "${LLAMA_CPP_DIR}/common/parsers")
set(LLAMA_VENDOR_HASH_CPP              "${LLAMA_CPP_DIR}/vendor/hash/hash.cpp")
set(LLAMA_VENDOR_SHA256_C              "${LLAMA_CPP_DIR}/vendor/hash/sha256/sha256.c")
set(LLAMA_VENDOR_SHA1_C               "${LLAMA_CPP_DIR}/vendor/hash/sha1/sha1.c")
set(LLAMA_VENDOR_XXHASH_C             "${LLAMA_CPP_DIR}/vendor/hash/xxhash/xxhash.c")

if(NOT EXISTS "${LLAMA_COMMON_CPP}")
    message(FATAL_ERROR "Expected llama common source not found: ${LLAMA_COMMON_CPP}")
endif()

if(NOT EXISTS "${LLAMA_SAMPLING_CPP}")
    message(FATAL_ERROR "Expected llama sampling source not found: ${LLAMA_SAMPLING_CPP}")
endif()

if(NOT EXISTS "${LLAMA_SCHEMA_CPP}")
    message(FATAL_ERROR "Expected schema source not found: ${LLAMA_SCHEMA_CPP}")
endif()

set(GENERATED_DIR "${CMAKE_BINARY_DIR}/generated")
file(MAKE_DIRECTORY "${GENERATED_DIR}")

set(LLAMA_BUILDINFO_CPP "${GENERATED_DIR}/build-info.cpp")

set(LLAMA_BUILD_COMMIT "unknown")
execute_process(
        COMMAND git -C "${LLAMA_CPP_DIR}" rev-parse --short HEAD
        OUTPUT_VARIABLE _GIT_SHA
        OUTPUT_STRIP_TRAILING_WHITESPACE
        ERROR_QUIET
)
if(_GIT_SHA)
    set(LLAMA_BUILD_COMMIT "${_GIT_SHA}")
endif()

set(LLAMA_BUILD_NUMBER 0)

set(BUILD_COMPILER "${CMAKE_CXX_COMPILER_ID} ${CMAKE_CXX_COMPILER_VERSION}")
set(BUILD_TARGET "${CMAKE_SYSTEM_NAME}")

if(DEFINED CMAKE_OSX_SYSROOT)
    set(BUILD_TARGET "${BUILD_TARGET} ${CMAKE_OSX_SYSROOT}")
endif()

if(DEFINED CMAKE_OSX_ARCHITECTURES)
    set(BUILD_TARGET "${BUILD_TARGET} ${CMAKE_OSX_ARCHITECTURES}")
elseif(DEFINED CMAKE_SYSTEM_PROCESSOR)
    set(BUILD_TARGET "${BUILD_TARGET} ${CMAKE_SYSTEM_PROCESSOR}")
endif()

if(EXISTS "${LLAMA_BUILDINFO_IN}")
    set(LLAMA_BUILD_COMMIT "${LLAMA_BUILD_COMMIT}")
    configure_file("${LLAMA_BUILDINFO_IN}" "${LLAMA_BUILDINFO_CPP}" @ONLY)
else()
    message(WARNING "build-info.cpp.in not found at ${LLAMA_BUILDINFO_IN}; generating minimal build-info.cpp")
    file(WRITE "${LLAMA_BUILDINFO_CPP}"
            "int LLAMA_BUILD_NUMBER = ${LLAMA_BUILD_NUMBER};\n"
            "char const *LLAMA_COMMIT = \"${LLAMA_BUILD_COMMIT}\";\n"
            "char const *LLAMA_COMPILER = \"${BUILD_COMPILER}\";\n"
            "char const *LLAMA_BUILD_TARGET = \"${BUILD_TARGET}\";\n"
    )
endif()

# ---- Optional native components ---------------------------------------------
# Both default to ON; turn them off to build a smaller library (set from Gradle with
# -Pllamatik.whisper=false / -Pllamatik.stableDiffusion=false). When off, small stub
# implementations of the C API are compiled instead so the Kotlin cinterops still link.
option(LLAMATIK_WHISPER "Build whisper.cpp speech-to-text support" ON)
option(LLAMATIK_STABLE_DIFFUSION "Build stable-diffusion.cpp image/video generation support" ON)

# ---- whisper.cpp ------------------------------------------------------------
set(WHISPER_CPP_DIR "${CMAKE_SOURCE_DIR}/../../../whisper.cpp")

if(LLAMATIK_WHISPER)
    set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)

    add_subdirectory("${WHISPER_CPP_DIR}" "${CMAKE_BINARY_DIR}/whisper")
else()
    message(STATUS "whisper.cpp disabled (LLAMATIK_WHISPER=OFF); using stub whisper_stt")
endif()

# ---- stable-diffusion.cpp ---------------------------------------------------
set(STABLE_DIFFUSION_CPP_DIR "${CMAKE_SOURCE_DIR}/../../../stable-diffusion.cpp")
set(HAVE_SD OFF)
if(NOT LLAMATIK_STABLE_DIFFUSION)
    message(STATUS "stable-diffusion.cpp disabled (LLAMATIK_STABLE_DIFFUSION=OFF); using stub sd bridge")
elseif(EXISTS "${STABLE_DIFFUSION_CPP_DIR}/CMakeLists.txt")
    set(SD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
    set(SD_USE_SYSTEM_GGML OFF CACHE BOOL "" FORCE)
    # Tell SD to skip patched ggml extensions (sage-attn, INT8 convrot, FP8
    # types) that are CUDA-only and absent from llama.cpp's upstream ggml.
    set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)
    add_subdirectory("${STABLE_DIFFUSION_CPP_DIR}" "${CMAKE_BINARY_DIR}/stable-diffusion")
    # Provide SD-specific ggml symbols absent from llama.cpp's ggml.
    # stable-diffusion.cpp reuses llama.cpp's ggml target (CMake "NOT TARGET ggml"
    # guard fires first), so its own extended ggml is never built. The shim
    # wrapper header (sd_ggml_shim/ggml.h) uses #include_next to extend
    # llama.cpp's ggml.h with the missing FP8 types and function declarations;
    # sd_ggml_shim.cpp provides stub implementations for the missing ops.
    set(SD_GGML_SHIM_DIR "${CMAKE_CURRENT_SOURCE_DIR}/sd_ggml_shim")
    target_include_directories(stable-diffusion BEFORE PRIVATE "${SD_GGML_SHIM_DIR}")
    target_sources(stable-diffusion PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/sd_ggml_shim.cpp")
    set(HAVE_SD ON)
else()
    message(WARNING "stable-diffusion.cpp not found at: ${STABLE_DIFFUSION_CPP_DIR}. iOS build will not include SD.")
endif()

add_library(llamatik_llama_common_obj OBJECT
        "${LLAMA_COMMON_CPP}"
        "${LLAMA_SAMPLING_CPP}"
        "${LLAMA_SCHEMA_CPP}"
        "${LLAMA_BUILDINFO_CPP}"
)

if(EXISTS "${LLAMA_JSON_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_JSON_CPP}")
endif()

if(EXISTS "${LLAMA_LOG_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_LOG_CPP}")
endif()

if(EXISTS "${LLAMA_REASONING_BUDGET_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_REASONING_BUDGET_CPP}")
endif()

if(EXISTS "${LLAMA_UNICODE_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_UNICODE_CPP}")
endif()

if(EXISTS "${LLAMA_FIT_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_FIT_CPP}")
endif()

if(EXISTS "${LLAMA_DEBUG_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_DEBUG_CPP}")
endif()

if(EXISTS "${LLAMA_SPECULATIVE_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_SPECULATIVE_CPP}")
endif()

if(EXISTS "${LLAMA_NGRAM_CACHE_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_NGRAM_CACHE_CPP}")
endif()

if(EXISTS "${LLAMA_NGRAM_MAP_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_NGRAM_MAP_CPP}")
endif()

if(EXISTS "${LLAMA_NGRAM_MOD_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_NGRAM_MOD_CPP}")
endif()

# New common sources added in llama.cpp v0.4.1
if(EXISTS "${LLAMA_TRIE_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_TRIE_CPP}")
endif()
if(EXISTS "${LLAMA_PEG_PARSER_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_PEG_PARSER_CPP}")
endif()
if(EXISTS "${LLAMA_JSON_SCHEMA_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_JSON_SCHEMA_CPP}")
endif()
if(EXISTS "${LLAMA_CHAT_AUTO_HELPERS_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_CHAT_AUTO_HELPERS_CPP}")
endif()
if(EXISTS "${LLAMA_CHAT_AUTO_GEN_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_CHAT_AUTO_GEN_CPP}")
endif()
if(EXISTS "${LLAMA_CHAT_DIFF_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_CHAT_DIFF_CPP}")
endif()
if(EXISTS "${LLAMA_CHAT_PEG_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_CHAT_PEG_CPP}")
endif()
if(EXISTS "${LLAMA_CHAT_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_CHAT_CPP}")
endif()
# Jinja template engine (required by chat.cpp)
foreach(_jinja_src IN ITEMS caps.cpp lexer.cpp parser.cpp runtime.cpp string.cpp value.cpp)
    if(EXISTS "${LLAMA_JINJA_DIR}/${_jinja_src}")
        target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_JINJA_DIR}/${_jinja_src}")
    endif()
endforeach()
# Chat-template parsers (required by chat.cpp via parsers/parsers.h)
foreach(_parser_src IN ITEMS
        parsers.cpp apertus.cpp cohere2moe.cpp deepseek.cpp functionary-v3-2.cpp gemma4.cpp
        gigachat-v3.cpp gpt-oss.cpp harmony-xml.cpp inkling.cpp k2-horizon.cpp kimi-k2.cpp
        kimi-k3.cpp ling3.cpp lfm2.cpp llm-jp-harmony.cpp minicpm5.cpp
        minimax-m3.cpp ministral3.cpp muse-glimmer.cpp muse-spark.cpp
        olala.cpp qwen3-coder.cpp translate-gemma.cpp)
    if(EXISTS "${LLAMA_PARSERS_DIR}/${_parser_src}")
        target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_PARSERS_DIR}/${_parser_src}")
    endif()
endforeach()
# vendor/hash (hash_sha256_hex used by mtmd-helper)
if(EXISTS "${LLAMA_VENDOR_HASH_CPP}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_VENDOR_HASH_CPP}")
endif()
if(EXISTS "${LLAMA_VENDOR_SHA256_C}")
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_VENDOR_SHA256_C}")
endif()
if(EXISTS "${LLAMA_VENDOR_SHA1_C}")
    set_source_files_properties("${LLAMA_VENDOR_SHA1_C}" PROPERTIES LANGUAGE CXX)
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_VENDOR_SHA1_C}")
endif()
if(EXISTS "${LLAMA_VENDOR_XXHASH_C}")
    set_source_files_properties("${LLAMA_VENDOR_XXHASH_C}" PROPERTIES LANGUAGE CXX)
    target_sources(llamatik_llama_common_obj PRIVATE "${LLAMA_VENDOR_XXHASH_C}")
endif()

target_include_directories(llamatik_llama_common_obj PRIVATE
        ${LLAMA_CPP_DIR}/common
        ${LLAMA_CPP_DIR}
        ${LLAMA_CPP_DIR}/include
        ${LLAMA_CPP_DIR}/src
        ${LLAMA_CPP_DIR}/vendor
        ${LLAMA_CPP_DIR}/vendor/hash
        ${LLAMA_CPP_DIR}/ggml/include
        ${LLAMA_CPP_DIR}/ggml/src
        ${WHISPER_CPP_DIR}
        ${WHISPER_CPP_DIR}/include
        ${STABLE_DIFFUSION_CPP_DIR}
        ${STABLE_DIFFUSION_CPP_DIR}/include
)

target_compile_features(llamatik_llama_common_obj PRIVATE cxx_std_17)

# Build mtmd sources as an object library for the iOS static wrapper
add_library(mtmd_ios_obj OBJECT
        ${MTMD_DIR}/mtmd.cpp
        ${MTMD_DIR}/mtmd-helper.cpp
        ${MTMD_DIR}/mtmd-audio.cpp
        ${MTMD_DIR}/mtmd-image.cpp
        ${MTMD_DIR}/mtmd-model.cpp
        ${MTMD_DIR}/mtmd-subcontext.cpp
        ${MTMD_DIR}/mtmd-graph.cpp
        ${MTMD_DIR}/models/cogvlm.cpp
        ${MTMD_DIR}/models/drama3-gen.cpp
        ${MTMD_DIR}/models/magevl.cpp
        ${MTMD_DIR}/models/conformer.cpp
        ${MTMD_DIR}/models/deepseekocr.cpp
        ${MTMD_DIR}/models/deepseekocr2.cpp
        ${MTMD_DIR}/models/dotsocr.cpp
        ${MTMD_DIR}/models/exaone4_5.cpp
        ${MTMD_DIR}/models/gemma4a.cpp
        ${MTMD_DIR}/models/gemma4ua.cpp
        ${MTMD_DIR}/models/gemma4uv.cpp
        ${MTMD_DIR}/models/gemma4v.cpp
        ${MTMD_DIR}/models/glm4v.cpp
        ${MTMD_DIR}/models/granite-speech.cpp
        ${MTMD_DIR}/models/granite4-vision.cpp
        ${MTMD_DIR}/models/hunyuanvl.cpp
        ${MTMD_DIR}/models/internvl.cpp
        ${MTMD_DIR}/models/kimik25.cpp
        ${MTMD_DIR}/models/kimivl.cpp
        ${MTMD_DIR}/models/llama4.cpp
        ${MTMD_DIR}/models/llava.cpp
        ${MTMD_DIR}/models/minicpmv.cpp
        ${MTMD_DIR}/models/mimovl.cpp
        ${MTMD_DIR}/models/mobilenetv5.cpp
        ${MTMD_DIR}/models/ling3vl.cpp
        ${MTMD_DIR}/models/nemotron-omni.cpp
        ${MTMD_DIR}/models/nemotron-v2-vl.cpp
        ${MTMD_DIR}/models/paddleocr.cpp
        ${MTMD_DIR}/models/pixtral.cpp
        ${MTMD_DIR}/models/deepseek4v.cpp
        ${MTMD_DIR}/models/dots3note.cpp
        ${MTMD_DIR}/models/mimo-audio.cpp
        ${MTMD_DIR}/models/minimax-m3.cpp
        ${MTMD_DIR}/models/muse-glimmer.cpp
        ${MTMD_DIR}/models/parakeet.cpp
        ${MTMD_DIR}/models/pockettts-gen.cpp
        ${MTMD_DIR}/models/pockettts-seanet.cpp
        ${MTMD_DIR}/models/pockettts-spkenc.cpp
        ${MTMD_DIR}/models/qwen2vl.cpp
        ${MTMD_DIR}/models/qwen3a.cpp
        ${MTMD_DIR}/models/qwen3tts-gen.cpp
        ${MTMD_DIR}/models/qwen3tts-spkenc.cpp
        ${MTMD_DIR}/models/qwen3vl.cpp
        ${MTMD_DIR}/models/siglip.cpp
        ${MTMD_DIR}/models/step3vl.cpp
        ${MTMD_DIR}/models/whisper-enc.cpp
        ${MTMD_DIR}/models/yasa2.cpp
        ${MTMD_DIR}/models/youtuvl.cpp
        ${MTMD_DIR}/models/chatterbox-gen.cpp
        ${MTMD_DIR}/models/chatterbox-spkenc.cpp
        ${MTMD_DIR}/models/lfm3a-gen.cpp
        ${MTMD_DIR}/models/lfm3a.cpp
        ${MTMD_DIR}/models/lfm3vl.cpp
        ${MTMD_DIR}/models/muse-spark-audio.cpp
        ${MTMD_DIR}/models/nemotron-transcribe.cpp
        ${MTMD_DIR}/models/sensenova-u1.cpp
        ${MTMD_DIR}/models/soprano.cpp
        ${MTMD_DIR}/models/voxtral-rt.cpp
        ${MTMD_DIR}/models/fish-s2-gen.cpp
        ${MTMD_DIR}/models/fish-s2-spkenc.cpp
        ${MTMD_DIR}/models/hy-v4.cpp
        ${MTMD_DIR}/models/inkling2v.cpp
        ${MTMD_DIR}/models/kokoro.cpp
        ${MTMD_DIR}/models/moshi.cpp
        ${MTMD_DIR}/models/music3-gen.cpp
        ${MTMD_DIR}/models/snake-vae.cpp
        ${MTMD_DIR}/models/tiny-voca.cpp
        ${MTMD_DIR}/models/vibevoice-asr.cpp
        ${MTMD_DIR}/models/voxcpm2-gen.cpp
        ${MTMD_DIR}/models/voxcpm2-spkenc.cpp
        ${MTMD_DIR}/models/yue2-gen.cpp
        ${MTMD_DIR}/models/zonos3-gen.cpp
        ${MTMD_DIR}/models/zonos3-spkenc.cpp
        ${MTMD_DIR}/deprecation-warning.cpp
)

target_include_directories(mtmd_ios_obj PRIVATE
        ${MTMD_DIR}
        ${LLAMA_CPP_DIR}/include
        ${LLAMA_CPP_DIR}/src
        ${LLAMA_CPP_DIR}/ggml/include
        ${LLAMA_CPP_DIR}/ggml/src
        ${LLAMA_CPP_DIR}/common
        ${LLAMA_CPP_DIR}/vendor
        ${LLAMA_CPP_DIR}/vendor/stb
        ${LLAMA_CPP_DIR}/vendor/nlohmann
        ${LLAMA_CPP_DIR}/vendor/hash
)

target_compile_options(mtmd_ios_obj PRIVATE -Wno-cast-qual)
target_compile_features(mtmd_ios_obj PRIVATE cxx_std_17)

if(LLAMATIK_WHISPER)
    set(LLAMATIK_WHISPER_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/cpp/whisper_stt.cpp")
else()
    set(LLAMATIK_WHISPER_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/cpp/whisper_stt_stub.cpp")
endif()
if(LLAMATIK_STABLE_DIFFUSION)
    set(LLAMATIK_SD_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/cpp/stable_diffusion_embed.cpp")
else()
    set(LLAMATIK_SD_SRC "${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/cpp/stable_diffusion_stub.cpp")
endif()

add_library(llama_static_wrapper STATIC
        ${CMAKE_CURRENT_SOURCE_DIR}/../../src/commonMain/cpp/llama_embed.cpp
        ${LLAMATIK_WHISPER_SRC}
        ${LLAMATIK_SD_SRC}
        ${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/cpp/llama_multimodal_embed.cpp
        $<TARGET_OBJECTS:mtmd_ios_obj>
)

target_include_directories(llama_static_wrapper PUBLIC
        ${LLAMA_CPP_DIR}
        ${LLAMA_CPP_DIR}/include
        ${LLAMA_CPP_DIR}/src
        ${LLAMA_CPP_DIR}/common
        ${LLAMA_CPP_DIR}/vendor
        ${LLAMA_CPP_DIR}/ggml/include
        ${LLAMA_CPP_DIR}/ggml/src
        ${MTMD_DIR}
        ${WHISPER_CPP_DIR}
        ${WHISPER_CPP_DIR}/include
        ${STABLE_DIFFUSION_CPP_DIR}
        ${STABLE_DIFFUSION_CPP_DIR}/include
        ${CMAKE_CURRENT_SOURCE_DIR}/../../src/commonMain/c_interop/include
        ${CMAKE_CURRENT_SOURCE_DIR}/../../src/iosMain/c_interop/include
)

# stable-diffusion headers are needed to compile stable_diffusion_embed.cpp
if(HAVE_SD)
    target_include_directories(llama_static_wrapper PUBLIC
            ${STABLE_DIFFUSION_CPP_DIR}
            ${STABLE_DIFFUSION_CPP_DIR}/include
    )
endif()

target_compile_features(llama_static_wrapper PUBLIC cxx_std_17)

target_link_libraries(llama_static_wrapper
        PRIVATE
        llama
        vendor-hash
        Threads::Threads
)

if(LLAMATIK_WHISPER)
    target_link_libraries(llama_static_wrapper PRIVATE whisper)
endif()

# Link stable diffusion target if it exists in that CMake project.
# The exact target name can differ across forks; most commonly it's "stable-diffusion".
if(HAVE_SD)
    if(TARGET stable-diffusion)
        target_link_libraries(llama_static_wrapper PRIVATE stable-diffusion)
    elseif(TARGET stable_diffusion)
        target_link_libraries(llama_static_wrapper PRIVATE stable_diffusion)
    endif()
endif()

target_sources(llama_static_wrapper PRIVATE
        $<TARGET_OBJECTS:llamatik_llama_common_obj>
)

set_target_properties(llama_static_wrapper PROPERTIES
        ARCHIVE_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}"
        OUTPUT_NAME "llama_static"
)

set(LLAMATIK_STATIC_LIB "${CMAKE_BINARY_DIR}/libllama_static.a"
        CACHE FILEPATH "Path to built llama wrapper archive"
)
