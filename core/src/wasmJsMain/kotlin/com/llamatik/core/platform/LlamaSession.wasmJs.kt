package com.llamatik.core.platform

@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
actual class LlamaSession(private val handle: Long, actual val name: String) {
    actual fun stream(prompt: String, callback: GenStream) {
        callback.onError("WASM: concurrent sessions not supported; use LlamaBridge.generateStream()")
    }
    actual fun reset() {}
    actual fun discard(keep: Int, count: Int): Boolean = false
    actual val tokenCount: Int get() = -1
    actual fun cancel() {}
    actual fun close() {}
}
