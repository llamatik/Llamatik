cmake_minimum_required(VERSION 3.16)
project(llamatik_wasm LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(EMSCRIPTEN)
  list(PREPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_LIST_DIR}/cmake")
endif()

get_filename_component(REPO_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../.." ABSOLUTE)

set(LLAMA_CPP_DIR "${REPO_ROOT}/llama.cpp")
set(WHISPER_CPP_DIR "${REPO_ROOT}/whisper.cpp")
set(SD_CPP_DIR "${REPO_ROOT}/stable-diffusion.cpp")
set(MTMD_DIR "${LLAMA_CPP_DIR}/tools/mtmd")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
  message(FATAL_ERROR "llama.cpp not found at ${LLAMA_CPP_DIR}")
endif()

# ---- llama.cpp config ----
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

# stable-diffusion.cpp compiles itself with GGML_MAX_NAME=160 (see its CMakeLists) but links
# against llama.cpp's ggml here. Every translation unit that touches struct ggml_tensor (ggml,
# llama, mtmd, whisper, SD, our JNI) must agree on its size, otherwise SD's tensor copies overrun
# ggml contexts and corrupt neighbouring tensors (GGML_ASSERT/abort crashes in image generation).
# Set directory-wide, before any subproject is added, so object libraries get it too.
add_compile_definitions(GGML_MAX_NAME=160)
add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama")

# Emscripten's INT64_C is `long` but int64_t is `long long`; llama.cpp mixes them in std::max({...}).
if(EMSCRIPTEN)
  target_compile_options(llama PRIVATE -include "${CMAKE_CURRENT_LIST_DIR}/compat/int64_c_fix.h")
endif()

# Optional native components. Both default to ON; turn them off to build a smaller library
# (set from Gradle with -Pllamatik.whisper=false / -Pllamatik.stableDiffusion=false).
option(LLAMATIK_WHISPER "Build whisper.cpp speech-to-text support" ON)
option(LLAMATIK_STABLE_DIFFUSION "Build stable-diffusion.cpp image/video generation support" ON)

# ---- whisper.cpp optional ----
set(HAVE_WHISPER OFF)
if(LLAMATIK_WHISPER AND EXISTS "${WHISPER_CPP_DIR}/CMakeLists.txt")
  set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
  add_subdirectory("${WHISPER_CPP_DIR}" "${CMAKE_BINARY_DIR}/whisper")
  set(HAVE_WHISPER ON)
else()
  add_compile_definitions(LLAMATIK_NO_WHISPER=1)
endif()

# ---- stable-diffusion.cpp optional ----
set(HAVE_SD OFF)
if(LLAMATIK_STABLE_DIFFUSION AND EXISTS "${SD_CPP_DIR}/CMakeLists.txt")
  set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(SD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
  set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
  set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
  set(SD_BUILD_SHARED_GGML_LIB OFF CACHE BOOL "" FORCE)
  set(SD_USE_SYSTEM_GGML OFF CACHE BOOL "" FORCE)
  # Tell SD to skip patched ggml extensions absent from llama.cpp's upstream ggml.
  set(SD_USE_UPSTREAM_GGML ON CACHE BOOL "" FORCE)
  add_subdirectory("${SD_CPP_DIR}" "${CMAKE_BINARY_DIR}/stable-diffusion")
  # Provide SD-specific ggml symbols absent from llama.cpp's ggml (same shim as iOS/Android/Desktop).
  set(SD_GGML_SHIM_DIR "${REPO_ROOT}/core/cmake/llama-wrapper/sd_ggml_shim")
  target_include_directories(stable-diffusion BEFORE PRIVATE "${SD_GGML_SHIM_DIR}")
  target_sources(stable-diffusion PRIVATE "${REPO_ROOT}/core/cmake/llama-wrapper/sd_ggml_shim.cpp")
  set(HAVE_SD ON)
else()
  add_compile_definitions(LLAMATIK_NO_SD=1)
endif()

# ---- mtmd (multimodal) sources ----
set(HAVE_MTMD OFF)
if(EXISTS "${MTMD_DIR}/mtmd.cpp")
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
  )
  target_compile_options(mtmd_sources PRIVATE -Wno-cast-qual)
  target_compile_features(mtmd_sources PRIVATE cxx_std_17)
  set(HAVE_MTMD ON)
else()
  message(WARNING "mtmd not found at ${MTMD_DIR}. VLM support disabled in WASM.")
  add_compile_definitions(LLAMATIK_NO_MTMD=1)
endif()

# ---- our wasm C-API wrapper ----
set(WRAPPER_SRC "${REPO_ROOT}/core/src/commonMain/cpp/llamatik_wasm_api.cpp")

if(HAVE_MTMD)
  add_executable(llamatik_wasm ${WRAPPER_SRC} $<TARGET_OBJECTS:mtmd_sources>)
  target_compile_definitions(llamatik_wasm PRIVATE LLAMATIK_HAS_MTMD=1)
else()
  add_executable(llamatik_wasm ${WRAPPER_SRC})
endif()

target_include_directories(llamatik_wasm PRIVATE
  "${LLAMA_CPP_DIR}/include"
  "${LLAMA_CPP_DIR}"
  "${LLAMA_CPP_DIR}/common"
  "${LLAMA_CPP_DIR}/vendor"
  "${LLAMA_CPP_DIR}/vendor/nlohmann"
  "${LLAMA_CPP_DIR}/vendor/stb"
  "${MTMD_DIR}"
)

target_link_libraries(llamatik_wasm PRIVATE llama vendor-hash)

if(HAVE_WHISPER)
  target_include_directories(llamatik_wasm PRIVATE "${WHISPER_CPP_DIR}" "${WHISPER_CPP_DIR}/include")
  if(TARGET whisper)
    target_link_libraries(llamatik_wasm PRIVATE whisper)
  endif()
endif()

if(HAVE_SD)
  target_include_directories(llamatik_wasm PRIVATE "${SD_CPP_DIR}/include")
  if(TARGET stable-diffusion)
    target_link_libraries(llamatik_wasm PRIVATE stable-diffusion)
  endif()
endif()

set_target_properties(llamatik_wasm PROPERTIES
  OUTPUT_NAME "llamatik_wasm"
  SUFFIX ".mjs"
)

target_link_options(llamatik_wasm PRIVATE
  "-sMODULARIZE=1"
  "-sEXPORT_ES6=1"
  "-sENVIRONMENT=web,worker"

  "-sALLOW_MEMORY_GROWTH=1"
  "-sINITIAL_MEMORY=1024MB"
  "-sMAXIMUM_MEMORY=2048MB"

  "-sFORCE_FILESYSTEM=1"

  "-sEXPORTED_FUNCTIONS=[_malloc,_free,_llamatik_llama_init_generate,_llamatik_llama_init_generate_ex,_llamatik_gen_set_params,_llamatik_gen_begin,_llamatik_gen_begin_chat,_llamatik_gen_begin_json,_llamatik_gen_step,_llamatik_gen_finish,_llamatik_llama_session_prompt,_llamatik_llama_session_continue,_llamatik_llama_session_reset,_llamatik_llama_state_save,_llamatik_llama_state_load,_llamatik_llama_generate,_llamatik_llama_generate_continue,_llamatik_llama_generate_stream,_llamatik_llama_generate_continue_stream,_llamatik_free_string,_llamatik_session_create,_llamatik_session_close,_llamatik_session_reset,_llamatik_session_token_count,_llamatik_session_can_shift,_llamatik_session_discard,_llamatik_session_stream,_llamatik_lora_load,_llamatik_lora_set_scale,_llamatik_lora_unload,_llamatik_lora_clear,_llamatik_vlm_init,_llamatik_vlm_analyze_stream,_llamatik_vlm_cancel,_llamatik_vlm_release]"
  "-sEXPORTED_RUNTIME_METHODS=[ccall,cwrap,UTF8ToString,stringToUTF8,lengthBytesUTF8,FS,HEAPU8]"
)
