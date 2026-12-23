cmake_minimum_required(VERSION 3.5)
project(llama_jni)

# MSVC only exposes M_PI & co. with this define (llama.cpp mtmd-audio.cpp relies on it).
if(MSVC)
    add_compile_definitions(_USE_MATH_DEFINES)
endif()

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# DO NOT force CMAKE_BUILD_TYPE here; Android/Gradle controls it.

# Path to vendored llama.cpp inside the repo
set(LLAMA_CPP_DIR "${CMAKE_SOURCE_DIR}/../../../../llama.cpp")
set(MTMD_DIR "${LLAMA_CPP_DIR}/tools/mtmd")

# Build llama.cpp "common" helpers (needed for json-schema-to-grammar)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "Build llama.cpp common helpers" FORCE)

# Disable curl on Android builds (NDK doesn't provide libcurl by default)
set(LLAMA_CURL OFF CACHE BOOL "Disable curl support" FORCE)

# Also disable things that commonly pull in extra deps
set(LLAMA_SERVER OFF CACHE BOOL "Disable server" FORCE)
set(LLAMA_EXAMPLES OFF CACHE BOOL "Disable examples" FORCE)
set(LLAMA_TESTS OFF CACHE BOOL "Disable tests" FORCE)
set(LLAMA_BENCHMARK OFF CACHE BOOL "Disable benchmarks" FORCE)

# Build every ggml Android CPU variant (baseline ARMv8.0 up to ARMv9.2 with dot product, fp16,
# i8mm, SVE, SME) and pick the best one the device supports at runtime, instead of compiling a
# single library for the ARMv8.0 baseline that leaves those instructions unused on modern phones.
option(LLAMATIK_ANDROID_CPU_VARIANTS "Build all ggml CPU variants for arm64-v8a and select one at runtime" OFF)
set(LLAMATIK_USE_CPU_VARIANTS OFF)

if(ANDROID)
    message(STATUS "Configuring llama.cpp for Android ABI: ${ANDROID_ABI}")
    if(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(GGML_LLAMAFILE OFF CACHE BOOL "Disable GGML llamafile on armeabi-v7a" FORCE)
        set(GGML_USE_LLAMAFILE OFF CACHE BOOL "" FORCE)
    endif()
    if(LLAMATIK_ANDROID_CPU_VARIANTS AND ANDROID_ABI STREQUAL "arm64-v8a")
        set(LLAMATIK_USE_CPU_VARIANTS ON)
        set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
        set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
        message(STATUS "Llamatik: building runtime-selected ggml CPU variants for ${ANDROID_ABI}")
    endif()
endif()

# stable-diffusion.cpp compiles itself with GGML_MAX_NAME=160 (see its CMakeLists) but links
# against llama.cpp's ggml here. Every translation unit that touches struct ggml_tensor (ggml,
# llama, mtmd, whisper, SD, our JNI) must agree on its size, otherwise SD's tensor copies overrun
# ggml contexts and corrupt neighbouring tensors (GGML_ASSERT/abort crashes in image generation).
# Set directory-wide, before any subproject is added, so object libraries get it too.
add_compile_definitions(GGML_MAX_NAME=160)

# Add llama.cpp as a subdirectory (builds ggml, llama, common, etc)
add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama")

# Optional native components. Both default to ON; turn them off to build a smaller library
# (set from Gradle with -Pllamatik.whisper=false / -Pllamatik.stableDiffusion=false).
option(LLAMATIK_WHISPER "Build whisper.cpp speech-to-text support" ON)
option(LLAMATIK_STABLE_DIFFUSION "Build stable-diffusion.cpp image/video generation support" ON)

set(WHISPER_CPP_DIR "${CMAKE_SOURCE_DIR}/../../../../whisper.cpp")

if(LLAMATIK_WHISPER)
    # whisper.cpp options
    set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)

    add_subdirectory("${WHISPER_CPP_DIR}" "${CMAKE_BINARY_DIR}/whisper")
else()
    message(STATUS "whisper.cpp disabled (LLAMATIK_WHISPER=OFF)")
endif()

# stable-diffusion.cpp (repo-root submodule)
set(STABLE_DIFFUSION_CPP_DIR "${CMAKE_SOURCE_DIR}/../../../../stable-diffusion.cpp")
if(LLAMATIK_STABLE_DIFFUSION)
set(SD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
set(SD_USE_SYSTEM_GGML OFF CACHE BOOL "" FORCE)
# Tell SD to skip patched ggml extensions (sage-attn, rope_apply, INT8
# convrot, FP8 types) that are absent from llama.cpp's upstream ggml.
set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)

add_subdirectory("${STABLE_DIFFUSION_CPP_DIR}" "${CMAKE_BINARY_DIR}/stable-diffusion")
# Provide SD-specific ggml symbols absent from llama.cpp's ggml (same shim as iOS wrapper).
set(SD_GGML_SHIM_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../cmake/llama-wrapper/sd_ggml_shim")
target_include_directories(stable-diffusion BEFORE PRIVATE "${SD_GGML_SHIM_DIR}")
target_sources(stable-diffusion PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../../cmake/llama-wrapper/sd_ggml_shim.cpp")
else()
    message(STATUS "stable-diffusion.cpp disabled (LLAMATIK_STABLE_DIFFUSION=OFF)")
endif()

find_library(log-lib log)

# Build mtmd (multimodal) sources as an object library to include in llama_jni
add_library(mtmd_sources OBJECT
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

target_include_directories(mtmd_sources PRIVATE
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

target_compile_options(mtmd_sources PRIVATE -Wno-cast-qual)
target_compile_features(mtmd_sources PRIVATE cxx_std_17)

add_library(
        llama_jni
        SHARED
        llama_jni.cpp
        llama_embed.cpp
        $<$<BOOL:${LLAMATIK_WHISPER}>:whisper_stt.cpp>
        $<$<BOOL:${LLAMATIK_WHISPER}>:whisper_jni.cpp>
        $<$<BOOL:${LLAMATIK_STABLE_DIFFUSION}>:stable_diffusion_jni.cpp>
        multimodal_jni.cpp
        $<$<BOOL:${ANDROID}>:android_cpu_backend.cpp>
        $<TARGET_OBJECTS:mtmd_sources>
)

target_include_directories(
        llama_jni
        PRIVATE
        ${CMAKE_SOURCE_DIR}/../c_interop/include
        ${LLAMA_CPP_DIR}
        ${LLAMA_CPP_DIR}/include
        ${LLAMA_CPP_DIR}/src
        ${LLAMA_CPP_DIR}/ggml/include
        ${LLAMA_CPP_DIR}/ggml/src
        ${LLAMA_CPP_DIR}/common
        ${MTMD_DIR}
        # nlohmann headers live under llama.cpp/vendor in many revisions
        ${LLAMA_CPP_DIR}/vendor
        ${LLAMA_CPP_DIR}/vendor/nlohmann
        ${LLAMA_CPP_DIR}/vendor/stb
        $<$<BOOL:${LLAMATIK_WHISPER}>:${WHISPER_CPP_DIR}>
        $<$<BOOL:${LLAMATIK_WHISPER}>:${WHISPER_CPP_DIR}/include>
        $<$<BOOL:${LLAMATIK_STABLE_DIFFUSION}>:${STABLE_DIFFUSION_CPP_DIR}/include>
)

target_link_libraries(
        llama_jni
        PRIVATE
        llama
        vendor-hash
        ${log-lib}
)

if(LLAMATIK_WHISPER)
    target_link_libraries(llama_jni PRIVATE whisper)
endif()
if(LLAMATIK_STABLE_DIFFUSION)
    target_link_libraries(llama_jni PRIVATE stable-diffusion)
endif()

# Target renamed from 'common' to 'llama-common' in llama.cpp b9102 (commit 6990e2f1f)
if(TARGET common)
    target_link_libraries(llama_jni PRIVATE common)
elseif(TARGET llama-common)
    target_link_libraries(llama_jni PRIVATE llama-common)
endif()

if(LLAMATIK_USE_CPU_VARIANTS)
    # The variant modules are ggml's own targets; list their file names for the runtime loader
    # rather than hard-coding ggml's variant naming.
    get_filename_component(LLAMATIK_GGML_SRC_DIR "${LLAMA_CPP_DIR}/ggml/src" ABSOLUTE)
    get_property(LLAMATIK_GGML_TARGETS DIRECTORY "${LLAMATIK_GGML_SRC_DIR}" PROPERTY BUILDSYSTEM_TARGETS)
    set(LLAMATIK_CPU_VARIANT_TARGETS "")
    foreach(target IN LISTS LLAMATIK_GGML_TARGETS)
        if(target MATCHES "^ggml-cpu-android_")
            # Skip ggml's per-variant helper targets (e.g. the "-feats" object library).
            get_target_property(target_type ${target} TYPE)
            if(target_type STREQUAL "MODULE_LIBRARY" OR target_type STREQUAL "SHARED_LIBRARY")
                list(APPEND LLAMATIK_CPU_VARIANT_TARGETS ${target})
            endif()
        endif()
    endforeach()
    if(NOT LLAMATIK_CPU_VARIANT_TARGETS)
        message(FATAL_ERROR "LLAMATIK_ANDROID_CPU_VARIANTS is on but ggml defined no Android CPU variants")
    endif()
    set(LLAMATIK_CPU_VARIANT_NAMES "")
    foreach(target IN LISTS LLAMATIK_CPU_VARIANT_TARGETS)
        list(APPEND LLAMATIK_CPU_VARIANT_NAMES "\"$<TARGET_FILE_NAME:${target}>\"")
    endforeach()
    list(JOIN LLAMATIK_CPU_VARIANT_NAMES ", " LLAMATIK_CPU_VARIANT_LIST)
    set(LLAMATIK_GENERATED_DIR "${CMAKE_CURRENT_BINARY_DIR}/llamatik_generated")
    file(GENERATE
            OUTPUT "${LLAMATIK_GENERATED_DIR}/llamatik_cpu_variants.h"
            CONTENT "#pragma once\n#define LLAMATIK_CPU_VARIANT_LIBS ${LLAMATIK_CPU_VARIANT_LIST}\n")
    target_include_directories(llama_jni PRIVATE "${LLAMATIK_GENERATED_DIR}")
    target_compile_definitions(llama_jni PRIVATE LLAMATIK_ANDROID_CPU_VARIANTS=1)
    # Variants are loaded at runtime, not linked, so make sure the build produces them.
    add_dependencies(llama_jni ${LLAMATIK_CPU_VARIANT_TARGETS})
endif()
