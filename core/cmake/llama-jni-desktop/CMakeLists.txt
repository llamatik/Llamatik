cmake_minimum_required(VERSION 3.10)
project(llama_jni_desktop LANGUAGES C CXX)

# LLAMA_CURL is disabled so OpenSSL is not needed at runtime. Prevent CMake from
# finding (and linking) Homebrew OpenSSL on macOS, which would embed an absolute
# /opt/homebrew path into the dylib and break loading on clean systems.
if(APPLE)
    set(CMAKE_DISABLE_FIND_PACKAGE_OpenSSL TRUE CACHE BOOL "" FORCE)
    set(OPENSSL_FOUND FALSE CACHE BOOL "" FORCE)
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../.." ABSOLUTE)

set(LLAMA_CPP_DIR "${REPO_ROOT}/llama.cpp")
set(LLAMA_INCLUDE_DIR "${LLAMA_CPP_DIR}/include")

set(JNI_SRC "${REPO_ROOT}/core/src/commonMain/cpp/llama_jni.cpp")
set(JNI_INCLUDE_DIR "${REPO_ROOT}/core/src/commonMain/c_interop/include")

set(LLAMA_EMBED_SRC "${REPO_ROOT}/core/src/commonMain/cpp/llama_embed.cpp")
set(WHISPER_STT_SRC "${REPO_ROOT}/core/src/commonMain/cpp/whisper_stt.cpp")
set(WHISPER_JNI_SRC "${REPO_ROOT}/core/src/commonMain/cpp/whisper_jni.cpp")
set(MULTIMODAL_JNI_SRC "${REPO_ROOT}/core/src/commonMain/cpp/multimodal_jni.cpp")

set(MTMD_DIR "${LLAMA_CPP_DIR}/tools/mtmd")

set(WHISPER_CPP_DIR "${REPO_ROOT}/whisper.cpp")

# repo-root stable-diffusion.cpp
set(STABLE_DIFFUSION_CPP_DIR "${REPO_ROOT}/stable-diffusion.cpp")

message(STATUS "REPO_ROOT        = ${REPO_ROOT}")
message(STATUS "LLAMA_CPP_DIR    = ${LLAMA_CPP_DIR}")
message(STATUS "LLAMA_INCLUDE_DIR= ${LLAMA_INCLUDE_DIR}")
message(STATUS "JNI_SRC          = ${JNI_SRC}")
message(STATUS "JNI_INCLUDE_DIR  = ${JNI_INCLUDE_DIR}")
message(STATUS "WHISPER_CPP_DIR  = ${WHISPER_CPP_DIR}")
message(STATUS "WHISPER_STT_SRC  = ${WHISPER_STT_SRC}")
message(STATUS "WHISPER_JNI_SRC  = ${WHISPER_JNI_SRC}")

if(NOT EXISTS "${JNI_SRC}")
    message(FATAL_ERROR "JNI source not found: ${JNI_SRC}")
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found at: ${LLAMA_CPP_DIR}")
endif()

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_SHARED OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

# Build a portable JNI binary that works on all x86_64 CPUs, not just the build
# machine's microarchitecture. By default ggml sets GGML_NATIVE=ON, which passes
# -march=native to the compiler. GitHub Actions ubuntu-latest runners use Intel
# Xeon CPUs that support AVX-512, so the resulting libllama_jni.so contains
# AVX-512 instructions (e.g. vpternlogd zmm) that execute during ggml_cpu_init —
# before any model loads — and crash with SIGILL on CPUs without AVX-512 support
# (e.g. Intel Tiger Lake i7-1255U, which only has AVX/AVX2).
#
# With GGML_NATIVE=OFF, ggml sets INS_ENB=ON instead, which selects explicit
# compile flags for SSE4.2, AVX, AVX2, FMA, and F16C — a safe x86_64 baseline.
# AVX-512 variants remain OFF (their ggml defaults).
#
# Override for a locally-optimised build:
#   ./gradlew :core:jvmJar -Pllamatik.cmake.args="-DGGML_NATIVE=ON"
if(NOT DEFINED GGML_NATIVE)
    set(GGML_NATIVE OFF CACHE BOOL "ggml: optimize the build for the current system (OFF = portable)" FORCE)
endif()

# Local memory-safety checks, never for a release build: instruments every target (llama.cpp,
# whisper.cpp, stable-diffusion.cpp and our glue) with AddressSanitizer and UndefinedBehaviorSanitizer,
# and builds the llamatik_native_check executable that drives the native code under them.
# Run it with core/cmake/llama-jni-desktop/native-check/run.sh.
option(LLAMATIK_SANITIZE "Build with ASan and UBSan and add the llamatik_native_check executable" OFF)
# The check executable alone, without sanitizers: for macOS `leaks`, which cannot run under ASan.
option(LLAMATIK_NATIVE_CHECK "Add the llamatik_native_check executable" OFF)
if(LLAMATIK_SANITIZE)
    set(LLAMATIK_NATIVE_CHECK ON)
    if(MSVC)
        message(FATAL_ERROR "LLAMATIK_SANITIZE needs Clang or GCC")
    endif()
    add_compile_options(-fsanitize=address,undefined -fno-omit-frame-pointer -g)
    add_link_options(-fsanitize=address,undefined)
endif()
if(LLAMATIK_NATIVE_CHECK AND CMAKE_VERSION VERSION_LESS 3.15)
    message(FATAL_ERROR "llamatik_native_check needs CMake 3.15 or newer")
endif()

if(WIN32)
    # MSVC 14.40+ makes std::mutex's constructor constexpr. A statically-initialised std::mutex
    # (e.g. g_mu in whisper_stt.cpp) then crashes with a null dereference inside msvcp140.dll when
    # the process loads an OLDER msvcp140.dll than the toolset that built us. A JVM-hosted app
    # (JBR / jpackage runtime) is exactly that case. Apply it to EVERY target (llama_jni, whisper,
    # llama, ggml, mtmd), not only ggml-base. Must come before the add_subdirectory() calls.
    add_compile_definitions(_DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR)
    # MSVC only exposes M_PI & co. with this define (llama.cpp mtmd-audio.cpp / chatterbox-gen.cpp
    # rely on it).
    add_compile_definitions(_USE_MATH_DEFINES)
endif()

# stable-diffusion.cpp compiles itself with GGML_MAX_NAME=160 (see its CMakeLists) but links
# against llama.cpp's ggml here. Every translation unit that touches struct ggml_tensor (ggml,
# llama, mtmd, whisper, SD, our JNI) must agree on its size, otherwise SD's tensor copies overrun
# ggml contexts and corrupt neighbouring tensors (GGML_ASSERT/abort crashes in image generation).
# Set directory-wide, before any subproject is added, so object libraries get it too.
add_compile_definitions(GGML_MAX_NAME=160)
add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama-wrapper-build")

if(WIN32 AND TARGET ggml-base)
    # whisper.cpp applies this workaround when it owns ggml, but in our combined
    # desktop build ggml comes from llama.cpp first so the whisper-side branch is skipped.
    # Keep the Windows fix on the shared ggml-base target used by Java/JNI bindings.
    target_compile_definitions(ggml-base PRIVATE _DISABLE_CONSTEXPR_MUTEX_CONSTRUCTOR)
    message(STATUS "Applied Windows ggml mutex constructor workaround to target: ggml-base")
endif()

# Optional native components. Both default to ON; turn them off to build a smaller library
# (set from Gradle with -Pllamatik.whisper=false / -Pllamatik.stableDiffusion=false).
option(LLAMATIK_WHISPER "Build whisper.cpp speech-to-text support" ON)
option(LLAMATIK_STABLE_DIFFUSION "Build stable-diffusion.cpp image/video generation support" ON)

set(HAVE_WHISPER OFF)
if(NOT LLAMATIK_WHISPER)
    message(STATUS "whisper.cpp disabled (LLAMATIK_WHISPER=OFF). Desktop will build without Whisper.")
    add_compile_definitions(LLAMATIK_NO_WHISPER=1)
elseif(EXISTS "${WHISPER_CPP_DIR}/CMakeLists.txt")
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SHARED OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)

    add_subdirectory("${WHISPER_CPP_DIR}" "${CMAKE_BINARY_DIR}/whisper")
    set(HAVE_WHISPER ON)
else()
    message(WARNING "whisper.cpp not found at ${WHISPER_CPP_DIR}. Desktop will build without Whisper.")
    add_compile_definitions(LLAMATIK_NO_WHISPER=1)
endif()

set(HAVE_SD OFF)
if(NOT LLAMATIK_STABLE_DIFFUSION)
    message(STATUS "stable-diffusion.cpp disabled (LLAMATIK_STABLE_DIFFUSION=OFF). Desktop will build without SD.")
    add_compile_definitions(LLAMATIK_NO_SD=1)
elseif(EXISTS "${STABLE_DIFFUSION_CPP_DIR}/CMakeLists.txt")
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
    set(SD_USE_SYSTEM_GGML OFF CACHE BOOL "" FORCE)
    # Tell SD to skip patched ggml extensions absent from llama.cpp's upstream ggml.
    set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)

    add_subdirectory("${STABLE_DIFFUSION_CPP_DIR}" "${CMAKE_BINARY_DIR}/stable-diffusion")
    # Provide SD-specific ggml symbols absent from llama.cpp's ggml (same shim as iOS/Android).
    set(SD_GGML_SHIM_DIR "${REPO_ROOT}/core/cmake/llama-wrapper/sd_ggml_shim")
    target_include_directories(stable-diffusion BEFORE PRIVATE "${SD_GGML_SHIM_DIR}")
    target_sources(stable-diffusion PRIVATE "${REPO_ROOT}/core/cmake/llama-wrapper/sd_ggml_shim.cpp")
    if(MSVC)
        # MSVC does not support #include_next (GCC/Clang extension). Generate a thin
        # forwarding header in the build tree that the shim's ggml.h can #include directly.
        set(_ggml_next_dir "${CMAKE_BINARY_DIR}/sd_ggml_shim_msvc")
        file(WRITE "${_ggml_next_dir}/ggml_next.h"
            "#include \"${LLAMA_CPP_DIR}/ggml/include/ggml.h\"\n")
        target_include_directories(stable-diffusion PRIVATE "${_ggml_next_dir}")
    endif()
    set(HAVE_SD ON)
else()
    message(WARNING "stable-diffusion.cpp not found at ${STABLE_DIFFUSION_CPP_DIR}. Desktop will build without SD.")
    add_compile_definitions(LLAMATIK_NO_SD=1)
endif()

find_package(JNI REQUIRED)

set(LLAMA_SCHEMA_SOURCES "")
set(_cand1 "${LLAMA_CPP_DIR}/common/json-schema-to-grammar.cpp")
set(_cand2 "${LLAMA_CPP_DIR}/common/json_schema_to_grammar.cpp")
set(_cand3 "${LLAMA_CPP_DIR}/common/json-schema.cpp")

foreach(f IN LISTS _cand1 _cand2 _cand3)
    if(EXISTS "${f}")
        list(APPEND LLAMA_SCHEMA_SOURCES "${f}")
    endif()
endforeach()

if(LLAMA_SCHEMA_SOURCES STREQUAL "")
    message(WARNING "No schema-to-grammar .cpp sources found in llama.cpp/common. Will rely on llama.cpp 'common' target if it exists.")
else()
    message(STATUS "Schema sources: ${LLAMA_SCHEMA_SOURCES}")
endif()

set(LLAMA_JNI_SOURCES
    "${JNI_SRC}"
    "${LLAMA_EMBED_SRC}"
    ${LLAMA_SCHEMA_SOURCES}
)

set(SD_JNI_SRC "${REPO_ROOT}/core/src/commonMain/cpp/stable_diffusion_jni.cpp")
if(HAVE_SD)
    if(NOT EXISTS "${SD_JNI_SRC}")
        message(FATAL_ERROR "StableDiffusion JNI source not found: ${SD_JNI_SRC}")
    endif()
    list(APPEND LLAMA_JNI_SOURCES "${SD_JNI_SRC}")
endif()

if(HAVE_WHISPER)
    if(NOT EXISTS "${WHISPER_STT_SRC}")
        message(FATAL_ERROR "Whisper glue source not found: ${WHISPER_STT_SRC}")
    endif()
    if(NOT EXISTS "${WHISPER_JNI_SRC}")
        message(FATAL_ERROR "Whisper glue source not found: ${WHISPER_JNI_SRC}")
    endif()

    list(APPEND LLAMA_JNI_SOURCES
        "${WHISPER_STT_SRC}"
        "${WHISPER_JNI_SRC}"
    )
endif()

add_library(mtmd_sources OBJECT
    "${MTMD_DIR}/mtmd.cpp"
    "${MTMD_DIR}/mtmd-helper.cpp"
    "${MTMD_DIR}/mtmd-audio.cpp"
    "${MTMD_DIR}/mtmd-image.cpp"
    "${MTMD_DIR}/mtmd-model.cpp"
    "${MTMD_DIR}/mtmd-subcontext.cpp"
    "${MTMD_DIR}/mtmd-graph.cpp"
    "${MTMD_DIR}/models/cogvlm.cpp"
    "${MTMD_DIR}/models/drama3-gen.cpp"
    "${MTMD_DIR}/models/magevl.cpp"
    "${MTMD_DIR}/models/conformer.cpp"
    "${MTMD_DIR}/models/deepseekocr.cpp"
    "${MTMD_DIR}/models/deepseekocr2.cpp"
    "${MTMD_DIR}/models/dotsocr.cpp"
    "${MTMD_DIR}/models/exaone4_5.cpp"
    "${MTMD_DIR}/models/gemma4a.cpp"
    "${MTMD_DIR}/models/gemma4ua.cpp"
    "${MTMD_DIR}/models/gemma4uv.cpp"
    "${MTMD_DIR}/models/gemma4v.cpp"
    "${MTMD_DIR}/models/glm4v.cpp"
    "${MTMD_DIR}/models/granite-speech.cpp"
    "${MTMD_DIR}/models/granite4-vision.cpp"
    "${MTMD_DIR}/models/hunyuanvl.cpp"
    "${MTMD_DIR}/models/internvl.cpp"
    "${MTMD_DIR}/models/kimik25.cpp"
    "${MTMD_DIR}/models/kimivl.cpp"
    "${MTMD_DIR}/models/llama4.cpp"
    "${MTMD_DIR}/models/llava.cpp"
    "${MTMD_DIR}/models/minicpmv.cpp"
    "${MTMD_DIR}/models/mimovl.cpp"
    "${MTMD_DIR}/models/mobilenetv5.cpp"
    "${MTMD_DIR}/models/ling3vl.cpp"
    "${MTMD_DIR}/models/nemotron-omni.cpp"
    "${MTMD_DIR}/models/nemotron-v2-vl.cpp"
    "${MTMD_DIR}/models/paddleocr.cpp"
    "${MTMD_DIR}/models/pixtral.cpp"
    "${MTMD_DIR}/models/deepseek4v.cpp"
    "${MTMD_DIR}/models/dots3note.cpp"
    "${MTMD_DIR}/models/mimo-audio.cpp"
    "${MTMD_DIR}/models/minimax-m3.cpp"
    "${MTMD_DIR}/models/muse-glimmer.cpp"
    "${MTMD_DIR}/models/parakeet.cpp"
    "${MTMD_DIR}/models/pockettts-gen.cpp"
    "${MTMD_DIR}/models/pockettts-seanet.cpp"
    "${MTMD_DIR}/models/pockettts-spkenc.cpp"
    "${MTMD_DIR}/models/qwen2vl.cpp"
    "${MTMD_DIR}/models/qwen3a.cpp"
    "${MTMD_DIR}/models/qwen3tts-gen.cpp"
    "${MTMD_DIR}/models/qwen3tts-spkenc.cpp"
    "${MTMD_DIR}/models/qwen3vl.cpp"
    "${MTMD_DIR}/models/siglip.cpp"
    "${MTMD_DIR}/models/step3vl.cpp"
    "${MTMD_DIR}/models/whisper-enc.cpp"
    "${MTMD_DIR}/models/yasa2.cpp"
    "${MTMD_DIR}/models/youtuvl.cpp"
    "${MTMD_DIR}/models/chatterbox-gen.cpp"
    "${MTMD_DIR}/models/chatterbox-spkenc.cpp"
    "${MTMD_DIR}/models/lfm3a-gen.cpp"
    "${MTMD_DIR}/models/lfm3a.cpp"
    "${MTMD_DIR}/models/lfm3vl.cpp"
    "${MTMD_DIR}/models/muse-spark-audio.cpp"
    "${MTMD_DIR}/models/nemotron-transcribe.cpp"
    "${MTMD_DIR}/models/sensenova-u1.cpp"
    "${MTMD_DIR}/models/soprano.cpp"
    "${MTMD_DIR}/models/voxtral-rt.cpp"
    "${MTMD_DIR}/models/fish-s2-gen.cpp"
    "${MTMD_DIR}/models/fish-s2-spkenc.cpp"
    "${MTMD_DIR}/models/hy-v4.cpp"
    "${MTMD_DIR}/models/inkling2v.cpp"
    "${MTMD_DIR}/models/kokoro.cpp"
    "${MTMD_DIR}/models/moshi.cpp"
    "${MTMD_DIR}/models/music3-gen.cpp"
    "${MTMD_DIR}/models/snake-vae.cpp"
    "${MTMD_DIR}/models/tiny-voca.cpp"
    "${MTMD_DIR}/models/vibevoice-asr.cpp"
    "${MTMD_DIR}/models/voxcpm2-gen.cpp"
    "${MTMD_DIR}/models/voxcpm2-spkenc.cpp"
    "${MTMD_DIR}/models/yue2-gen.cpp"
    "${MTMD_DIR}/models/zonos3-gen.cpp"
    "${MTMD_DIR}/models/zonos3-spkenc.cpp"
    "${MTMD_DIR}/deprecation-warning.cpp"
)

target_include_directories(mtmd_sources PRIVATE
    "${MTMD_DIR}"
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/src"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/ggml/src"
    "${LLAMA_CPP_DIR}/common"
    "${LLAMA_CPP_DIR}/vendor"
    "${LLAMA_CPP_DIR}/vendor/stb"
    "${LLAMA_CPP_DIR}/vendor/nlohmann"
    "${LLAMA_CPP_DIR}/vendor/hash"
)

if(MSVC)
    target_compile_options(mtmd_sources PRIVATE /wd4090)
else()
    target_compile_options(mtmd_sources PRIVATE -Wno-cast-qual)
endif()
target_compile_features(mtmd_sources PRIVATE cxx_std_17)
set_property(TARGET mtmd_sources PROPERTY POSITION_INDEPENDENT_CODE ON)

list(APPEND LLAMA_JNI_SOURCES "${MULTIMODAL_JNI_SRC}")

add_library(llama_jni SHARED ${LLAMA_JNI_SOURCES} $<TARGET_OBJECTS:mtmd_sources>)

target_include_directories(llama_jni
    PRIVATE
    "${LLAMA_INCLUDE_DIR}"
    "${LLAMA_CPP_DIR}"
    "${LLAMA_CPP_DIR}/src"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/ggml/src"
    "${LLAMA_CPP_DIR}/common"
    "${LLAMA_CPP_DIR}/vendor"
    "${LLAMA_CPP_DIR}/vendor/nlohmann"
    "${LLAMA_CPP_DIR}/vendor/stb"
    "${MTMD_DIR}"
    "${JNI_INCLUDE_DIR}"
    "${JNI_INCLUDE_DIR}/.."
    ${JNI_INCLUDE_DIRS}
)

if(HAVE_SD)
    target_include_directories(llama_jni PRIVATE "${STABLE_DIFFUSION_CPP_DIR}/include")
endif()

if(HAVE_WHISPER)
    target_include_directories(llama_jni
        PRIVATE
        "${WHISPER_CPP_DIR}"
        "${WHISPER_CPP_DIR}/include"
    )
endif()

# ---- Base llama.cpp ----
target_link_libraries(llama_jni
    PRIVATE
    llama
    vendor-hash
)

# ---- stable-diffusion.cpp (robust target names) ----
if(HAVE_SD)
    if(TARGET stable-diffusion)
        target_link_libraries(llama_jni PRIVATE stable-diffusion)
    elseif(TARGET stable_diffusion)
        target_link_libraries(llama_jni PRIVATE stable_diffusion)
    elseif(TARGET stable-diffusion-lib)
        target_link_libraries(llama_jni PRIVATE stable-diffusion-lib)
    else()
        message(FATAL_ERROR "Stable Diffusion target not found (expected one of: stable-diffusion, stable_diffusion, stable-diffusion-lib).")
    endif()

    # Force PIC explicitly on the SD static target (some projects ignore global PIC)
    foreach(_t IN ITEMS stable-diffusion stable_diffusion stable-diffusion-lib)
        if(TARGET ${_t})
            set_property(TARGET ${_t} PROPERTY POSITION_INDEPENDENT_CODE ON)
            message(STATUS "Forcing PIC for target: ${_t}")
        endif()
    endforeach()
endif()

# ---- whisper.cpp (robust target names) ----
if(HAVE_WHISPER)
    if(TARGET whisper)
        target_link_libraries(llama_jni PRIVATE whisper)
    elseif(TARGET whisper_static)
        target_link_libraries(llama_jni PRIVATE whisper_static)
    else()
        message(FATAL_ERROR "Whisper target not found (expected 'whisper' or 'whisper_static').")
    endif()
endif()

# Link llama.cpp 'common' utilities if present (schema, json helpers, etc.)
# Target was renamed from 'common' to 'llama-common' in llama.cpp b9102 (commit 6990e2f1f)
if(TARGET common)
    target_link_libraries(llama_jni PRIVATE common)
    message(STATUS "Linking llama.cpp target: common")
elseif(TARGET llama-common)
    target_link_libraries(llama_jni PRIVATE llama-common)
    message(STATUS "Linking llama.cpp target: llama-common")
endif()

# File name of the produced library. Linux x86_64 ships extra variants next to the default one
# (llama_jni_compat, llama_jni_vulkan, ...); the JVM loader picks the right one at runtime. The JNI
# symbols are identical in every variant, only the file name and the ggml flags differ.
if(NOT DEFINED LLAMATIK_JNI_NAME OR LLAMATIK_JNI_NAME STREQUAL "")
    set(LLAMATIK_JNI_NAME "llama_jni")
endif()
set_target_properties(llama_jni PROPERTIES OUTPUT_NAME "${LLAMATIK_JNI_NAME}")

# ---- Check executable (LLAMATIK_NATIVE_CHECK, implied by LLAMATIK_SANITIZE) ----
# Compiles the same glue sources as llama_jni, plus the wasm and iOS C APIs, into one executable
# that starts its own JVM and calls the JNI entry points directly. See native-check/run.sh.
if(LLAMATIK_NATIVE_CHECK)
    add_executable(llamatik_native_check
        "${CMAKE_CURRENT_LIST_DIR}/native-check/native_check.cpp"
        ${LLAMA_JNI_SOURCES}
        "${REPO_ROOT}/core/src/commonMain/cpp/llamatik_wasm_api.cpp"
        # deprecation-warning.cpp is a stand-alone tool with its own main().
        $<FILTER:$<TARGET_OBJECTS:mtmd_sources>,EXCLUDE,deprecation-warning>
    )
    if(HAVE_SD)
        target_sources(llamatik_native_check PRIVATE
            "${REPO_ROOT}/core/src/iosMain/cpp/stable_diffusion_embed.cpp")
    endif()
    get_target_property(_jni_includes llama_jni INCLUDE_DIRECTORIES)
    target_include_directories(llamatik_native_check PRIVATE ${_jni_includes} "${REPO_ROOT}/core/src/commonMain/cpp")
    get_target_property(_jni_links llama_jni LINK_LIBRARIES)
    target_link_libraries(llamatik_native_check PRIVATE ${_jni_links} ${JAVA_JVM_LIBRARY})
    target_compile_definitions(llamatik_native_check PRIVATE
        LLAMATIK_REPO_ROOT="${REPO_ROOT}"
        EMSCRIPTEN_KEEPALIVE=
        $<$<BOOL:${HAVE_SD}>:LLAMATIK_CHECK_SD=1>
        $<$<BOOL:${HAVE_WHISPER}>:LLAMATIK_CHECK_WHISPER=1>)
    if(APPLE)
        get_filename_component(_jvm_dir "${JAVA_JVM_LIBRARY}" DIRECTORY)
        set_target_properties(llamatik_native_check PROPERTIES BUILD_RPATH "${_jvm_dir}")
    endif()
endif()
