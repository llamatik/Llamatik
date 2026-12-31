# Building Llamatik from source

GPU backends, optional engines, and native build variants.

[← Back to the README](../README.md)

By default, native builds produce CPU-only binaries everywhere except macOS (where Metal is on by default). To enable a GPU backend such as Vulkan or CUDA, pass extra CMake flags via the `llamatik.cmake.args` Gradle property or the `LLAMATIK_CMAKE_ARGS` environment variable:

```bash
# Vulkan (Android / Desktop Linux)
./gradlew :core:build -Pllamatik.cmake.args="-DGGML_VULKAN=ON"

# CUDA (Desktop Linux / Windows)
LLAMATIK_CMAKE_ARGS="-DGGML_CUDA=ON" ./gradlew :core:build
```

These flags are appended to the CMake configure step for Apple (macOS/iOS wrapper), desktop JNI, and Android targets. The WASM build is intentionally excluded. See `CONTRIBUTING.md` for full details.

Whisper (speech-to-text) and Stable Diffusion (image/video generation) are built by default but can be left out to get a smaller binary, for example when you only need text generation:

```bash
./gradlew :core:assembleRelease -Pllamatik.whisper=false -Pllamatik.stableDiffusion=false
```

The environment variables `LLAMATIK_WHISPER` and `LLAMATIK_STABLE_DIFFUSION` work as fallbacks. The Kotlin API stays the same; calling an excluded feature throws `UnsatisfiedLinkError` on Android/desktop, and returns a failure result on iOS. Run `./gradlew :core:clean` after changing them.

On Linux x86_64 the desktop JAR ships several builds of the JNI library and `DesktopNativeLoader` picks the one that fits the machine at load time: `llama_jni` (AVX2 + FMA + F16C, every CPU since Haswell), `llama_jni_compat` (older CPUs such as Sandy Bridge, which would otherwise die with `SIGILL` in `ggml_cpu_init`), and, when built with `-Pllamatik.linux.vulkan=true` (needs `libvulkan-dev` and `glslc`), `llama_jni_vulkan` / `llama_jni_vulkan_compat` so `gpuLayers` actually offloads to the GPU. A Vulkan build is tried first and the loader falls back to the CPU build if `libvulkan.so.1` is missing; set `-Dllamatik.native.vulkan=false` (or `LLAMATIK_NATIVE_VULKAN=false`) to skip it. On a CPU that needs the compat build when none is bundled, loading fails with an `UnsatisfiedLinkError` instead of crashing the JVM.

On Android `arm64-v8a`, the CPU backend is built for several ARM feature levels and the best one the device supports is selected at load time; pass `-Pllamatik.android.cpuVariants=false` for a single baseline build. See `CONTRIBUTING.md` for details.
