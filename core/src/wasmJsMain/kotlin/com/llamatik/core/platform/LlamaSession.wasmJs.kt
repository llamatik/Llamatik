package com.llamatik.core.platform

/**
 * WASM session. All work happens in the shared llama worker, which is single-threaded: sessions
 * have isolated KV caches but their requests run one at a time, in submission order.
 *
 * Unlike other platforms [stream] does not block; results arrive through the callback.
 * [tokenCount] and the result of [discard] reflect the last state reported by the worker, because
 * the worker cannot be queried synchronously.
 */
@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
actual class LlamaSession(private val handle: Long, actual val name: String) {

    private var knownTokens = 0
    private var canShift = true
    private var createError: String? = null
    private var closed = false

    private val id get() = handle.toInt()

    internal fun onInfo(info: String) {
        val p = info.split(":")
        if (p.size < 3) return
        knownTokens = p[1].toIntOrNull() ?: knownTokens
        canShift = p[2] == "1"
    }

    internal fun onCreateFailed(message: String) {
        createError = message
    }

    actual val tokenCount: Int
        get() = if (closed) -1 else knownTokens

    actual fun stream(prompt: String, callback: GenStream) {
        val keys = LlamaBridge.modelKeys()
        if (closed || keys == null) {
            callback.onError("session not valid")
            return
        }
        createError?.let {
            callback.onError(it)
            return
        }
        var failed = false
        workerRequest(
            idbKey = keys.first,
            fsPath = keys.second,
            type = "session_stream",
            sessionId = id,
            prompt = prompt,
            onDelta = { callback.onDelta(it) },
            onErr = { failed = true; callback.onError(it) },
            onInfo = { onInfo(it) },
            onDone = { if (!failed) callback.onComplete() }
        )
    }

    actual fun reset() {
        val keys = LlamaBridge.modelKeys() ?: return
        knownTokens = 0
        workerRequest(keys.first, keys.second, "session_reset", sessionId = id, onInfo = { onInfo(it) })
    }

    actual fun discard(keep: Int, count: Int): Boolean {
        val keys = LlamaBridge.modelKeys() ?: return false
        if (closed || !canShift || keep < 0 || count <= 0 || keep.toLong() + count > knownTokens) return false
        // Optimistic: the worker re-validates and reports the real state through onInfo.
        knownTokens -= count
        workerRequest(
            keys.first, keys.second, "session_discard",
            sessionId = id, keep = keep, count = count,
            onInfo = { onInfo(it) }
        )
        return true
    }

    /**
     * Stops the reply being generated. The worker runs one request at a time, so this ends whichever stream is
     * running, which is this session's when it is the one streaming. The text produced so far stays in the cache.
     */
    actual fun cancel() = LlamaBridge.nativeCancelGenerate()

    actual fun close() {
        if (closed) return
        closed = true
        val keys = LlamaBridge.modelKeys() ?: return
        workerRequest(keys.first, keys.second, "session_close", sessionId = id)
    }
}
