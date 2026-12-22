# Contributing to Llamatik

Thank you for your interest in contributing! Llamatik is a community-driven open-source project and all contributions are welcome.

## Ways to Contribute

- **Bug reports** — open a GitHub issue with steps to reproduce, platform details, and the version affected
- **Feature requests** — open a GitHub issue describing the use case and expected behavior
- **Documentation** — fix typos, clarify examples, or improve the README
- **Code** — bug fixes, new features, platform extensions, or performance improvements

## Before You Start

For non-trivial changes, open an issue first to discuss the approach. This avoids duplicate effort and ensures the change aligns with the project direction.

## Development Setup

### Prerequisites

- Android Studio (latest stable)
- Xcode (for iOS targets)
- JDK 21+
- CMake and NDK (for Android native builds)
- A device or emulator for testing on-device inference

### Build

```bash
# Clone with submodules (llama.cpp, whisper.cpp, stable-diffusion.cpp)
git clone --recurse-submodules https://github.com/ferranpons/llamatik.git

# Open in Android Studio and sync Gradle
```

Each native dependency (`llama.cpp`, `whisper.cpp`, `stable-diffusion.cpp`) is included as a Git submodule. Run `git submodule update --init --recursive` if you cloned without `--recurse-submodules`.

### Extra CMake flags

The native builds (Apple, desktop JNI, Android) accept additional CMake configure flags through the `llamatik.cmake.args` Gradle property, with the `LLAMATIK_CMAKE_ARGS` environment variable as a fallback. Values are split on whitespace and appended to the CMake command line, so flags containing spaces are not supported. This lets you enable GPU backends without editing the build script:

```bash
# Build with the Vulkan backend enabled
./gradlew :core:build -Pllamatik.cmake.args="-DGGML_VULKAN=ON"

# Or via the environment
LLAMATIK_CMAKE_ARGS="-DGGML_CUDA=ON" ./gradlew :core:build
```

The WASM build does not receive these flags since GPU backends do not apply to the Emscripten target.

The WASM engine (`llamatik_wasm.mjs` / `.wasm`) is a build output: it is git-ignored and built by `./gradlew :core:copyLlamatikWasmToResources` (needs Emscripten). `llamatik_worker.mjs` is source and lives in `core`; `composeApp` copies it on every build, so edit it only there. After changing `llamatik_wasm_api.cpp` or the worker, rebuild the engine so the two stay a matched pair.

### Excluding Whisper and Stable Diffusion

whisper.cpp and stable-diffusion.cpp are built by default. Pass `-Pllamatik.whisper=false` and/or `-Pllamatik.stableDiffusion=false` (or set `LLAMATIK_WHISPER=false` / `LLAMATIK_STABLE_DIFFUSION=false`) to leave them out:

```bash
./gradlew :core:assembleRelease -Pllamatik.whisper=false -Pllamatik.stableDiffusion=false
```

Gradle forwards these as the CMake options `LLAMATIK_WHISPER` and `LLAMATIK_STABLE_DIFFUSION` to the Android, desktop JNI, Apple wrapper and WASM builds. On iOS the C API is replaced by stubs (`src/iosMain/cpp/*_stub.cpp`) so the Kotlin cinterops still link; on Android and desktop the JNI sources are simply not compiled. Run `./gradlew :core:clean` after changing them.

### Android CPU variants

On `arm64-v8a`, ggml's CPU backend is built once per ARM feature level (`android_armv8.0_1` through `android_armv9.2_2`, adding dot product, fp16, i8mm, SVE and SME), and `llama_jni`'s `JNI_OnLoad` registers the highest one the device supports. Devices without those features load `android_armv8.0_1`, the same baseline as a single build. The other ABIs are unaffected. To build a single ARMv8.0 CPU backend instead:

```bash
./gradlew :core:assembleRelease -Pllamatik.android.cpuVariants=false
```

To pin one variant at runtime, for testing or benchmarking, set `LLAMATIK_CPU_VARIANT` in the process environment before the first bridge call (from Kotlin, `android.system.Os.setenv("LLAMATIK_CPU_VARIANT", "android_armv8.0_1", true)`). A pinned variant the device does not support is ignored, and the selection is logged under the `LlamatikCpu` tag either way.

## Pull Request Guidelines

1. **Branch from `main`** — use a descriptive branch name, e.g. `fix/session-leak` or `feat/wasm-streaming`
2. **One concern per PR** — keep changes focused; separate refactors from features
3. **Test your change** — run the sample app on at least one platform (Android or Desktop) to verify the behavior
4. **Update the README** if your change adds or modifies public API
5. **Follow existing code style** — Kotlin standard style, no unused imports, no commented-out code

## Reporting Security Issues

Do **not** open a public issue for security vulnerabilities. See [SECURITY.md](./SECURITY.md) for the responsible disclosure process.

## Code of Conduct

All contributors are expected to follow the [Code of Conduct](./CODE_OF_CONDUCT.md).
