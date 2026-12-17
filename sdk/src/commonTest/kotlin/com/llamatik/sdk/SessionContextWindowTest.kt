package com.llamatik.sdk

import com.llamatik.sdk.chat.KvCache
import com.llamatik.sdk.chat.SessionContextWindow
import com.llamatik.sdk.chat.SessionContextWindow.Room
import kotlin.test.Test
import kotlin.test.assertEquals

class SessionContextWindowTest {

    private class FakeCache(var tokens: Int = 0, var canDiscard: Boolean = true) : KvCache {
        var discards = mutableListOf<Pair<Int, Int>>()
        var resets = 0
        override val tokenCount: Int get() = tokens
        override fun discard(keep: Int, count: Int): Boolean {
            if (!canDiscard) return false
            discards += keep to count
            tokens -= count
            return true
        }
        override fun reset() { resets++; tokens = 0 }
    }

    private fun SessionContextWindow.turn(cache: FakeCache, size: Int) {
        beginTurn(); cache.tokens += size; endTurn()
    }

    @Test
    fun fitsWhenThereIsSpace() {
        val cache = FakeCache()
        val w = SessionContextWindow(cache, contextSize = 1000)
        w.turn(cache, 100)
        assertEquals(Room.Fits, w.makeRoom(200))
        assertEquals(0, cache.discards.size)
    }

    @Test
    fun evictsOldestUnpinnedTurnsAndKeepsPinnedOne() {
        val cache = FakeCache()
        val w = SessionContextWindow(cache, contextSize = 1000, safetyTokens = 0)
        w.turn(cache, 300) // pinned: system prompt + first turn
        w.turn(cache, 200)
        w.turn(cache, 200)
        w.turn(cache, 200) // 900 used
        // Needs 250 more: overflow is 150, so one 200-token turn is enough.
        assertEquals(Room.Trimmed, w.makeRoom(250))
        assertEquals(listOf(300 to 200), cache.discards)
        assertEquals(1, w.evictedTurns)
        assertEquals(3, w.turnCount)
    }

    @Test
    fun evictsSeveralTurnsInOneDiscard() {
        val cache = FakeCache()
        val w = SessionContextWindow(cache, contextSize = 1000, safetyTokens = 0)
        w.turn(cache, 100)
        w.turn(cache, 100)
        w.turn(cache, 100)
        w.turn(cache, 100) // 400 used
        assertEquals(Room.Trimmed, w.makeRoom(850)) // overflow 250 -> 3 turns would be 300; takes 3
        assertEquals(listOf(100 to 300), cache.discards)
        assertEquals(3, w.evictedTurns)
    }

    @Test
    fun resetsWhenPinnedTurnsAreAllThatIsLeft() {
        val cache = FakeCache()
        val w = SessionContextWindow(cache, contextSize = 1000, safetyTokens = 0)
        w.turn(cache, 900)
        assertEquals(Room.Reset, w.makeRoom(500))
        assertEquals(1, cache.resets)
        assertEquals(0, w.turnCount)
    }

    @Test
    fun resetsWhenTheCacheCannotShift() {
        val cache = FakeCache(canDiscard = false)
        val w = SessionContextWindow(cache, contextSize = 1000, safetyTokens = 0)
        w.turn(cache, 100)
        w.turn(cache, 500)
        w.turn(cache, 300)
        assertEquals(Room.Reset, w.makeRoom(300))
        assertEquals(1, cache.resets)
    }

    @Test
    fun spansStayCorrectAfterEviction() {
        val cache = FakeCache()
        val w = SessionContextWindow(cache, contextSize = 1000, safetyTokens = 0, pinnedTurns = 0)
        w.turn(cache, 400)
        w.turn(cache, 400)
        assertEquals(Room.Trimmed, w.makeRoom(300)) // drops the first 400 turn
        w.turn(cache, 300)
        assertEquals(Room.Trimmed, w.makeRoom(400)) // 400 + 300 + 400 > 1000 -> drops the 400 turn
        assertEquals(listOf(0 to 400, 0 to 400), cache.discards)
    }

    @Test
    fun invalidCacheResets() {
        val cache = FakeCache(tokens = -1)
        val w = SessionContextWindow(cache, contextSize = 1000)
        assertEquals(Room.Reset, w.makeRoom(10))
    }
}
