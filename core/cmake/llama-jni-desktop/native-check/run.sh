#!/usr/bin/env bash
# Builds llamatik_native_check with ASan and UBSan and runs it. Exits non-zero when a check fails or
# a sanitizer reports anything. Optional models: see native_check.cpp.
#
#   core/cmake/llama-jni-desktop/native-check/run.sh
#   LLAMATIK_CHECK_LLM=~/models/small.gguf core/cmake/llama-jni-desktop/native-check/run.sh
#
# With --leaks (macOS only), it builds the checks without sanitizers instead and runs them under
# `leaks --atExit`, because LeakSanitizer is not available with Apple Clang and `leaks` cannot run
# an ASan binary. Exits non-zero when a check fails or `leaks` finds a leak.
set -euo pipefail

mode=asan
if [[ "${1:-}" == --leaks ]]; then
    mode=leaks
    if [[ "$(uname)" != Darwin ]]; then
        echo "--leaks uses macOS leaks; elsewhere run without it and ASAN_OPTIONS=detect_leaks=1" >&2
        exit 2
    fi
fi

script_dir="$(cd "$(dirname "$0")" && pwd)"
source_dir="$(dirname "$script_dir")"
repo_root="$(cd "$source_dir/../../.." && pwd)"
build_dir="$repo_root/core/build/native-check"
if [[ "$mode" == leaks ]]; then
    build_dir="$repo_root/core/build/native-check-leaks"
fi

cmake_bin="${CMAKE:-$(command -v cmake || true)}"
if [[ -z "$cmake_bin" ]]; then
    # The Android SDK ships CMake and Ninja; use the newest one when cmake is not on the PATH.
    sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
    cmake_bin="$(ls -d "$sdk"/cmake/*/bin/cmake 2>/dev/null | sort -V | tail -1 || true)"
fi
if [[ -z "$cmake_bin" ]]; then
    echo "cmake not found: install it or set CMAKE" >&2
    exit 2
fi
if [[ "$(uname)" == Darwin ]] && /usr/libexec/java_home >/dev/null 2>&1; then
    # FindJNI needs a JDK home (…/Contents/Home), not Homebrew's opt symlink.
    export JAVA_HOME="$(/usr/libexec/java_home)"
fi
generator=()
ninja_bin="$(dirname "$cmake_bin")/ninja"
if [[ -x "$ninja_bin" ]]; then
    generator=(-G Ninja -DCMAKE_MAKE_PROGRAM="$ninja_bin")
fi

check_options=(-DLLAMATIK_SANITIZE=ON)
if [[ "$mode" == leaks ]]; then
    check_options=(-DLLAMATIK_SANITIZE=OFF -DLLAMATIK_NATIVE_CHECK=ON)
fi

# GPU backends are off so that every tensor buffer lives in memory the checks can see.
# ${generator[@]+...}: an empty array is an unbound variable under set -u in bash 3.2 (macOS /bin/bash).
"$cmake_bin" -S "$source_dir" -B "$build_dir" ${generator[@]+"${generator[@]}"} \
    -DCMAKE_BUILD_TYPE=Debug \
    "${check_options[@]}" \
    -DGGML_METAL=OFF \
    -DGGML_VULKAN=OFF \
    -DGGML_BLAS=OFF
"$cmake_bin" --build "$build_dir" --target llamatik_native_check -j "$(getconf _NPROCESSORS_ONLN)"

if [[ "$mode" == leaks ]]; then
    # MallocStackLogging gives each leak its allocation stack. The JVM itself leaks a few small
    # blocks while it starts (JNI_CreateJavaVM, System.setErr), so only a leak whose stack passes
    # through our glue or the C APIs it calls fails the run.
    log="$build_dir/leaks.log"
    set +e
    MallocStackLogging=1 leaks --atExit -- "$build_dir/llamatik_native_check" > "$log" 2>&1
    set -e
    grep -E '^\[(ok|FAIL|skip)\]|check\(s\) failed|leaks for' "$log" || true
    # Only the allocation stacks count: the program's own log, printed before them, names the same
    # functions.
    ours="$(awk '/^STACK OF/ { if (hit) n++; hit = 0; in_stack = 1; next }
                 in_stack && /Java_com_llamatik|llamatik_llama_|llamatik_free_string|llama_embed|llama_generate|llama_session|whisper_stt|sd_init|sd_txt2|sd_img2|sd_generate|vu_init|vu_upscale/ { hit = 1 }
                 END { if (hit) n++; print n + 0 }' "$log")"
    echo "leaks in llamatik code: $ours (full report: $log)"
    if grep -q -E '^\[FAIL' "$log" || ! grep -q '^0 check(s) failed$' "$log"; then
        exit 1
    fi
    [[ "$ours" == 0 ]]
    exit $?
fi

# The JVM handles SIGSEGV itself (implicit null checks, safepoints), so ASan must leave it alone.
# LeakSanitizer is not available with Apple Clang: on macOS, check for leaks with run.sh --leaks.
export ASAN_OPTIONS="handle_segv=0:allow_user_segv_handler=1:detect_leaks=0:abort_on_error=0:${ASAN_OPTIONS:-}"
export UBSAN_OPTIONS="print_stacktrace=1:${UBSAN_OPTIONS:-}"
# Under ASan on macOS/arm64 the JVM can fail to start with "Could not allocate compressed class space":
# the ASan shadow memory takes the address range it wants. Plain class pointers avoid the reservation.
# Unrecognised options are ignored, for JDKs that no longer have this one.
export JAVA_TOOL_OPTIONS="-XX:+IgnoreUnrecognizedVMOptions -XX:-UseCompressedClassPointers ${JAVA_TOOL_OPTIONS:-}"

log="$build_dir/native-check.log"
set +e
"$build_dir/llamatik_native_check" 2>&1 | tee "$log"
status=${PIPESTATUS[0]}
set -e

if grep -q -E 'ERROR: AddressSanitizer|runtime error:' "$log"; then
    echo "sanitizer report found, see $log" >&2
    exit 1
fi
exit "$status"
