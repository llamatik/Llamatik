package com.llamatik.core.platform

/**
 * An isolated inference session with its own KV cache and cancel flag.
 *
 * Create via [LlamaBridge.createSession]. Dispose with [close] when done.
 * Multiple sessions may stream concurrently on separate threads.
 */
@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
expect class LlamaSession {
    /** Human-readable name assigned at creation time. */
    val name: String

    /**
     * Stream tokens for [prompt] into [callback]. Blocking — call from a background thread.
     * On WASM it returns immediately and the worker runs requests one at a time.
     */
    fun stream(prompt: String, callback: GenStream)

    /**
     * Reset the KV cache for this session so the next [stream] call starts a fresh context.
     * Safe to call between turns; do not call while [stream] is running.
     */
    fun reset()

    /**
     * Number of tokens currently held in this session's KV cache (prompt + generated), or -1 if
     * the session is invalid. Use it to decide when to [discard]. Blocks while [stream] is running.
     */
    val tokenCount: Int

    /**
     * Evict [count] tokens starting at position [keep] and shift the remaining tokens down, so the
     * session keeps its KV cache instead of re-prefilling after a [reset].
     *
     * Tokens `[0, keep)` (typically the system prompt) are preserved. Tokens
     * `[keep, keep + count)` are removed. Everything after is shifted back by [count] positions and
     * later [stream] calls append after it.
     *
     * Align the cut to message boundaries, otherwise the model sees a truncated turn. Returns
     * `false` (session unchanged) if the range is invalid (`keep < 0`, `count <= 0`, or
     * `keep + count > tokenCount`) or the model's KV cache cannot be shifted. In that case fall back
     * to [reset]. On WASM the result reflects the last state reported by the worker. Do not call while
     * [stream] is running.
     */
    fun discard(keep: Int, count: Int): Boolean

    /** Cancel an in-progress [stream] call for this session. */
    fun cancel()

    /** Release native resources. Do not call while [stream] is running. */
    fun close()
}
