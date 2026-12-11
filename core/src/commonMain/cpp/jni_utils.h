#pragma once

// Small RAII helpers for the JNI glue: each one releases what it acquired on every return path.

#include <jni.h>

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace llamatik {

// The Modified UTF-8 bytes of a jstring, released when the object goes out of scope.
// get() is nullptr for a null jstring, and also when the JVM could not allocate the copy
// (an OutOfMemoryError is then pending).
class JniUtf8 {
public:
    JniUtf8(JNIEnv *env, jstring s)
        : env_(env), s_(s), chars_(s ? env->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~JniUtf8() {
        if (chars_) env_->ReleaseStringUTFChars(s_, chars_);
    }
    JniUtf8(const JniUtf8 &) = delete;
    JniUtf8 &operator=(const JniUtf8 &) = delete;

    const char *get() const { return chars_; }
    std::string str() const { return chars_ ? std::string(chars_) : std::string(); }

private:
    JNIEnv *env_;
    jstring s_;
    const char *chars_;
};

// Copies the first `count` bytes of a Java byte array. False when `count` is 0 (callers pass 0 for
// a size that is invalid or too large) or when the array is null or shorter.
inline bool copy_byte_array(JNIEnv *env, jbyteArray array, size_t count, std::vector<uint8_t> &out) {
    if (count == 0 || !array || (size_t) env->GetArrayLength(array) < count) return false;
    out.resize(count);
    env->GetByteArrayRegion(array, 0, (jsize) count, reinterpret_cast<jbyte *>(out.data()));
    return !env->ExceptionCheck();
}

// An empty Java byte array, or nullptr when an exception is already pending (for example an
// OutOfMemoryError from a JniUtf8): no other JNI call is allowed then, and the exception is what
// the Java caller sees.
inline jbyteArray empty_byte_array(JNIEnv *env) {
    return env->ExceptionCheck() ? nullptr : env->NewByteArray(0);
}

} // namespace llamatik
