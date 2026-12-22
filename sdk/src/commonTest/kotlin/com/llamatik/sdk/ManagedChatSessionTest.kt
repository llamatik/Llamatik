package com.llamatik.sdk

import com.llamatik.core.platform.GenStream
import com.llamatik.sdk.chat.ManagedChatSession
import com.llamatik.sdk.chat.SessionPort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManagedChatSessionTest {

    /** One token per character, so the arithmetic in the tests is easy to follow. */
    private class FakePort(var canShift: Boolean = true) : SessionPort {
        var tokens = 0
        val sent = mutableListOf<String>()
        val replies = ArrayDeque<String>()
        var failNext: String? = null
        var resets = 0
        var cancels = 0
        var discards = mutableListOf<Pair<Int, Int>>()
        var duringStream: (() -> Unit)? = null

        override val tokenCount: Int get() = tokens
        override fun discard(keep: Int, count: Int): Boolean {
            if (!canShift) return false
            discards += keep to count
            tokens -= count
            return true
        }
        override fun reset() { resets++; tokens = 0 }
        override fun cancel() { cancels++ }
        override fun close() = Unit
        override fun stream(prompt: String, callback: GenStream) {
            sent += prompt
            failNext?.let { failNext = null; callback.onError(it); return }
            tokens += prompt.length
            val reply = replies.removeFirstOrNull() ?: "ok"
            tokens += reply.length
            callback.onDelta(reply)
            duringStream?.invoke()
            callback.onComplete()
        }
    }

    private class Sink : GenStream {
        val text = StringBuilder()
        var completed = 0
        var error: String? = null
        override fun onDelta(text: String) { this.text.append(text) }
        override fun onComplete() { completed++ }
        override fun onError(message: String) { error = message }
    }

    private fun render(msgs: List<Pair<String, String>>) =
        msgs.joinToString("") { "[${it.first}]${it.second}\n" } + "[assistant]"

    private fun chat(port: FakePort, contextSize: Int = 1000) = ManagedChatSession(port, contextSize, charsPerToken = 1)

    private fun ManagedChatSession.ask(msgs: List<Pair<String, String>>, sink: Sink = Sink(), windowed: List<Pair<String, String>> = msgs) =
        stream(maxTokens = 10, callback = sink) { w -> render(if (w) windowed else msgs) }

    @Test
    fun secondTurnSendsOnlyTheNewText() {
        val port = FakePort().also { it.replies += "R1" }
        val chat = chat(port)
        val h1 = listOf("user" to "hi")
        chat.ask(h1)
        val h2 = h1 + ("assistant" to "R1") + ("user" to "more")
        chat.ask(h2)

        assertEquals(render(h1), port.sent[0])
        assertEquals("\n[user]more\n[assistant]", port.sent[1])
        assertEquals(0, port.resets - 1) // only the initial clear
    }

    @Test
    fun editedHistoryStartsFresh() {
        val port = FakePort().also { it.replies += "R1" }
        val chat = chat(port)
        chat.ask(listOf("user" to "hi"))
        val edited = listOf("user" to "hello", "assistant" to "R1", "user" to "more")
        chat.ask(edited)

        assertEquals(render(edited), port.sent[1])
    }

    @Test
    fun systemPromptChangeStartsFresh() {
        val port = FakePort().also { it.replies += "R1" }
        val chat = chat(port)
        chat.ask(listOf("system" to "A", "user" to "hi"))
        val changed = listOf("system" to "B", "user" to "hi", "assistant" to "R1", "user" to "x")
        chat.ask(changed)
        assertEquals(render(changed), port.sent[1])
    }

    @Test
    fun stoppedTurnIsNotTrusted() {
        val port = FakePort().also { it.replies += "R1" }
        val chat = chat(port)
        val h1 = listOf("user" to "hi")
        port.duringStream = { chat.requestStop() }
        chat.ask(h1)
        port.duringStream = null
        assertEquals(1, port.cancels)
        val h2 = h1 + ("assistant" to "R1") + ("user" to "more")
        chat.ask(h2)
        assertEquals(render(h2), port.sent[1])
    }

    @Test
    fun unrenderablePromptDoesNothing() {
        val port = FakePort()
        val chat = chat(port)
        val sink = Sink()
        assertFalse(chat.stream(10, sink) { null })
        assertTrue(port.sent.isEmpty())
    }

    @Test
    fun evictsOldTurnsInsteadOfRebuilding() {
        val port = FakePort().also { it.replies.addAll(listOf("R1", "R2", "R3")) }
        // contextSize 120 with 16 safety: budget 104 tokens
        val chat = chat(port, contextSize = 120)
        var h = listOf("user" to "aaaaaaaaaa")
        chat.ask(h)
        h = h + ("assistant" to "R1") + ("user" to "bbbbbbbbbb")
        chat.ask(h)
        h = h + ("assistant" to "R2") + ("user" to "cccccccccc")
        chat.ask(h)
        val before = port.sent.size

        h = h + ("assistant" to "R3") + ("user" to "dddddddddddddddddddd")
        chat.ask(h)

        assertEquals(before + 1, port.sent.size)
        assertTrue(port.sent.last().startsWith("\n[user]dddd"), "only the suffix is sent: ${port.sent.last()}")
        assertTrue(port.discards.isNotEmpty(), "old turns were discarded")
        assertTrue(chat.evictedTurns >= 1)
    }

    @Test
    fun rebuildsWhenTheCacheCannotShift() {
        val port = FakePort(canShift = false).also { it.replies.addAll(listOf("R1", "R2")) }
        val chat = chat(port, contextSize = 60)
        var h = listOf("user" to "aaaaaaaaaa")
        chat.ask(h)
        h = h + ("assistant" to "R1") + ("user" to "bbbbbbbbbb")
        chat.ask(h)
        val short = listOf("user" to "bbbbbbbbbb")
        h = h + ("assistant" to "R2") + ("user" to "cccccccccccccccccccc")
        chat.ask(h, windowed = short)

        assertEquals(render(short), port.sent.last())
    }

    @Test
    fun failedSuffixIsRetriedFromTheShorterPrompt() {
        val port = FakePort().also { it.replies += "R1" }
        val chat = chat(port)
        val h1 = listOf("user" to "hi")
        chat.ask(h1)
        val h2 = h1 + ("assistant" to "R1") + ("user" to "more")
        val short = listOf("user" to "more")
        port.failNext = "context full, session reset"
        val sink = Sink()
        chat.ask(h2, sink, windowed = short)

        assertEquals(null, sink.error)
        assertEquals(1, sink.completed)
        assertEquals(render(short), port.sent.last())
    }

    @Test
    fun errorWithoutFallbackIsReported() {
        val port = FakePort()
        val chat = chat(port)
        port.failNext = "boom"
        val sink = Sink()
        chat.ask(listOf("user" to "hi"), sink)
        assertEquals("boom", sink.error)
        assertEquals(0, sink.completed)
    }
}
