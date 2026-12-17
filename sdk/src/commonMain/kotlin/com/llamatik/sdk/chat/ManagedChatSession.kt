package com.llamatik.sdk.chat

import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.LlamaSession
import kotlin.concurrent.Volatile

/** A [KvCache] that can also stream, which is what [ManagedChatSession] needs from a [LlamaSession]. */
interface SessionPort : KvCache {
    fun stream(prompt: String, callback: GenStream)
    fun cancel()
    fun close()
}

/** Adapts a [LlamaSession] to [SessionPort]. */
fun LlamaSession.asPort(): SessionPort = object : SessionPort {
    override val tokenCount: Int get() = this@asPort.tokenCount
    override fun discard(keep: Int, count: Int): Boolean = this@asPort.discard(keep, count)
    override fun reset() = this@asPort.reset()
    override fun stream(prompt: String, callback: GenStream) = this@asPort.stream(prompt, callback)
    override fun cancel() = this@asPort.cancel()
    override fun close() = this@asPort.close()
}

/**
 * A chat on top of one [LlamaSession] that only decodes what is new.
 *
 * Callers keep rendering the whole conversation into a prompt, exactly as they would without a session.
 * Here, that prompt is compared with the text the session has already consumed. When it extends that text,
 * only the extension is sent, so the KV cache is reused. Otherwise (the history was edited, the system
 * prompt changed, a RAG block moved, or the previous turn was stopped early) the cache is cleared and the
 * prompt is sent in full. A mismatch therefore costs speed, never correctness.
 *
 * When the context fills up, the oldest turns are evicted with [SessionContextWindow] instead of
 * re-prefilling the whole history. That needs a model whose KV cache can shift. For the others the
 * session falls back to a fresh, shorter prompt, as above.
 *
 * Not thread-safe: one stream at a time. [requestStop] and [close] may be called from any thread.
 *
 * @param contextSize the session's context length in tokens.
 * @param pinnedTurns leading turns that are never evicted; 1 protects the system prompt.
 */
class ManagedChatSession(
    private val session: SessionPort,
    contextSize: Int,
    pinnedTurns: Int = 1,
    private val charsPerToken: Int = 3,
) {
    private val window = SessionContextWindow(session, contextSize, pinnedTurns)

    /** Everything the session has consumed, as text: every prompt sent plus every reply. */
    private var consumed = ""

    /** The cache may not match [consumed] (stopped early, failed), so the next call starts fresh. */
    @Volatile private var dirty = false
    @Volatile private var stoppedEarly = false
    private var pending: Turn? = null

    /** Turns evicted from the cache so far. */
    val evictedTurns: Int get() = window.evictedTurns

    private class Turn(val prompt: String) {
        val reply = StringBuilder()
        var completed = false
        var error: String? = null
    }

    /**
     * Streams a reply. [render] returns the prompt for the conversation so far, or `null` if the model has no
     * chat template. `render(false)` must be the whole history; `render(true)` the history cut down to fit
     * the context, used whenever the cache has to be rebuilt.
     *
     * Returns `false` without doing anything if the prompt cannot be rendered.
     */
    fun stream(maxTokens: Int, callback: GenStream, render: (windowed: Boolean) -> String?): Boolean {
        settlePending()
        val full = render(false) ?: return false

        var prompt = full
        var send: String? = null
        if (!dirty && consumed.isNotEmpty()) {
            val base = if (full.startsWith(consumed)) full else render(true)?.takeIf { it.startsWith(consumed) }
            val suffix = base?.substring(consumed.length).orEmpty()
            if (base != null && suffix.isNotEmpty()) {
                when (window.makeRoom(suffix.length / charsPerToken + 8 + maxTokens)) {
                    SessionContextWindow.Room.Fits, SessionContextWindow.Room.Trimmed -> {
                        prompt = base
                        send = suffix
                    }
                    SessionContextWindow.Room.Reset -> clear()
                }
            } else {
                clear()
            }
        } else {
            clear()
        }

        val fresh = send == null
        if (fresh) {
            prompt = render(true) ?: full
            send = prompt
        }
        run(prompt, send!!, callback, retryWith = if (fresh) null else { { render(true) } })
        return true
    }

    /** Stops the running [stream] and marks the cache for a rebuild, as it may hold more than was reported. */
    fun requestStop() {
        stoppedEarly = true
        session.cancel()
    }

    /** Forget the cache and start the next call from scratch. */
    fun reset() {
        settlePending()
        clear()
    }

    fun close() {
        session.close()
        consumed = ""
        pending = null
    }

    private fun run(prompt: String, send: String, callback: GenStream, retryWith: (() -> String?)?) {
        stoppedEarly = false
        val turn = Turn(prompt)
        pending = turn
        var deferring = true
        var deferredComplete = false
        var deferredError: String? = null
        val wrapper = object : GenStream {
            override fun onDelta(text: String) {
                turn.reply.append(text)
                callback.onDelta(text)
            }

            override fun onComplete() {
                if (deferring) deferredComplete = true else { turn.completed = true; callback.onComplete() }
            }

            override fun onError(message: String) {
                if (deferring) deferredError = message else { turn.error = message; callback.onError(message) }
            }
        }
        window.beginTurn()
        session.stream(send, wrapper)
        deferring = false

        when {
            deferredError != null -> {
                turn.error = deferredError
                val retryPrompt = if (turn.reply.isEmpty()) retryWith?.invoke() else null
                settlePending()
                if (retryPrompt != null) {
                    // The cache could not take the suffix. Rebuild it from the shorter prompt, once.
                    clear()
                    run(retryPrompt, retryPrompt, callback, retryWith = null)
                } else {
                    callback.onError(deferredError!!)
                }
            }
            deferredComplete -> {
                turn.completed = true
                settlePending()
                callback.onComplete()
            }
            // Returned before finishing (WASM). Later callbacks go straight through, and the turn is settled
            // at the next call.
            else -> Unit
        }
    }

    /** Records the finished turn: how much it added to the cache, and the text that is now consumed. */
    private fun settlePending() {
        val turn = pending ?: return
        pending = null
        window.endTurn()
        if (turn.completed && turn.error == null && !stoppedEarly) {
            consumed = turn.prompt + turn.reply.toString().trim()
        } else {
            dirty = true
        }
    }

    private fun clear() {
        window.reset()
        consumed = ""
        dirty = false
    }
}
