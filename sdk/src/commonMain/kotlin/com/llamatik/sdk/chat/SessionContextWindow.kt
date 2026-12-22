package com.llamatik.sdk.chat

import com.llamatik.core.platform.LlamaSession

/** The part of a session's KV cache that [SessionContextWindow] manages. */
interface KvCache {
    /** Tokens currently held in the cache, or -1 if the cache is invalid. */
    val tokenCount: Int

    /** Evict `[keep, keep + count)` and shift the rest down. `false` if it could not be done. */
    fun discard(keep: Int, count: Int): Boolean

    /** Drop the whole cache. */
    fun reset()
}

/** Adapts a [LlamaSession] to [KvCache]. */
fun LlamaSession.asKvCache(): KvCache = object : KvCache {
    override val tokenCount: Int get() = this@asKvCache.tokenCount
    override fun discard(keep: Int, count: Int): Boolean = this@asKvCache.discard(keep, count)
    override fun reset() = this@asKvCache.reset()
}

/**
 * Keeps a [LlamaSession]'s KV cache inside its context window by evicting whole old turns, instead of
 * resetting the session and re-prefilling the history.
 *
 * It measures each turn as the growth of the cache across that turn (prompt plus reply), so it needs no
 * tokenizer and the cut points always fall on turn boundaries.
 *
 * ```
 * val window = SessionContextWindow(session.asKvCache(), contextSize = 4096)
 *
 * // for every turn:
 * when (window.makeRoom(estimatedPromptTokens + maxTokens)) {
 *     Room.Fits, Room.Trimmed -> sendOnlyTheNewMessage()
 *     Room.Reset -> sendSystemPromptAndKeptHistoryAsFirstPrompt()   // cache was cleared
 * }
 * window.beginTurn()
 * session.stream(prompt, callback)        // blocking
 * window.endTurn()
 * ```
 *
 * Evicted turns are still in whatever message list you keep, so drop the same oldest turns from it,
 * or a later [Room.Reset] will bring them back. [evictedTurns] reports how many to drop.
 *
 * Not thread-safe. Call [beginTurn] and [endTurn] outside of `stream`, because `tokenCount` blocks
 * while a stream runs.
 *
 * @param pinnedTurns number of leading turns that are never evicted. The default of 1 protects the
 * first turn, which carries the system prompt when you send it with the first message.
 * @param safetyTokens headroom kept free below [contextSize].
 */
class SessionContextWindow(
    private val cache: KvCache,
    private val contextSize: Int,
    private val pinnedTurns: Int = 1,
    private val safetyTokens: Int = 16,
) {
    /** Outcome of [makeRoom]. */
    enum class Room {
        /** Enough space already; the cache is untouched. */
        Fits,

        /** Old turns were evicted and the cache is still valid. Send only the new message. */
        Trimmed,

        /** Eviction was impossible, so the cache was reset. Send the full history as a first prompt. */
        Reset,
    }

    private val spans = mutableListOf<Int>()
    private var turnStart = -1

    /** Total turns evicted since creation, to keep a caller-side message list in sync. */
    var evictedTurns: Int = 0
        private set

    /** Turns currently held in the cache. */
    val turnCount: Int get() = spans.size

    /** Call right before `session.stream`. */
    fun beginTurn() {
        turnStart = cache.tokenCount
    }

    /** Call right after `session.stream` returns. Records the tokens that the turn added. */
    fun endTurn() {
        val start = turnStart
        turnStart = -1
        val end = cache.tokenCount
        if (start < 0 || end < 0) return
        val grown = end - start
        if (grown > 0) spans += grown
    }

    /**
     * Ensures that [neededTokens] more tokens fit, evicting the oldest unpinned turns if they do not.
     * Pass the prompt tokens (an estimate is fine) plus the generation limit.
     */
    fun makeRoom(neededTokens: Int): Room {
        val used = cache.tokenCount
        if (used < 0) return resetAll()

        val budget = contextSize - safetyTokens
        val overflow = used + neededTokens - budget
        if (overflow <= 0) return Room.Fits

        // Pick the fewest whole turns after the pinned ones that free enough space.
        var turns = 0
        var freed = 0
        while (pinnedTurns + turns < spans.size && freed < overflow) {
            freed += spans[pinnedTurns + turns]
            turns++
        }
        if (freed < overflow) return resetAll()

        val keep = spans.take(pinnedTurns).sum()
        if (!cache.discard(keep, freed)) return resetAll()

        repeat(turns) { spans.removeAt(pinnedTurns) }
        evictedTurns += turns
        return Room.Trimmed
    }

    /** Forget all bookkeeping and clear the cache, e.g. when starting a new conversation. */
    fun reset() {
        resetAll()
        evictedTurns = 0
    }

    private fun resetAll(): Room {
        cache.reset()
        spans.clear()
        turnStart = -1
        return Room.Reset
    }
}
