package com.llamatik.sdk

import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.InferenceBackend
import com.llamatik.sdk.chat.Plain
import com.llamatik.sdk.framework.Agent
import com.llamatik.sdk.framework.AgentStreamChunk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AgentStreamTest {

    /** Emits [tokens] before returning, the way the native bridges do. */
    private class BlockingBackend(private val tokens: List<String>) : InferenceBackend {
        override fun generateStream(prompt: String, stream: GenStream) {
            tokens.forEach(stream::onDelta)
            stream.onComplete()
        }
    }

    /** Returns at once and emits [tokens] from another coroutine, like `RemoteInferenceBackend`. */
    private class AsyncBackend(private val tokens: List<String>) : InferenceBackend {
        override fun generateStream(prompt: String, stream: GenStream) {
            CoroutineScope(Dispatchers.Default).launch {
                tokens.forEach(stream::onDelta)
                stream.onComplete()
            }
        }
    }

    private class FailingBackend(private val message: String) : InferenceBackend {
        override fun generateStream(prompt: String, stream: GenStream) {
            stream.onError(message)
        }
    }

    private val tokens = List(100) { "t$it " }

    private fun agentWith(backend: InferenceBackend) = Agent {
        template(Plain)
        maxTokens(tokens.size + 1)
        backend(backend)
    }

    private fun deltas(chunks: List<AgentStreamChunk>) =
        chunks.filterIsInstance<AgentStreamChunk.Delta>().map { it.text }

    @Test
    fun streamDeliversEveryChunkOfALongAnswer() = runTest {
        val chunks = agentWith(BlockingBackend(tokens)).stream("Hi").toList()

        assertEquals(tokens, deltas(chunks))
        assertIs<AgentStreamChunk.Done>(chunks.last())
    }

    @Test
    fun streamWaitsForAnAsyncBackendToComplete() = runTest {
        val chunks = agentWith(AsyncBackend(tokens)).stream("Hi").toList()

        assertEquals(tokens, deltas(chunks))
        val done = assertIs<AgentStreamChunk.Done>(chunks.last())
        assertEquals(tokens.joinToString(""), done.final)
    }

    @Test
    fun streamReportsBackendErrors() = runTest {
        val chunks = agentWith(FailingBackend("boom")).stream("Hi").toList()

        assertEquals("boom", assertIs<AgentStreamChunk.Failure>(chunks.first()).message)
        assertIs<AgentStreamChunk.Done>(chunks.last())
    }

    @Test
    fun streamFailsWhenBackendNeverCompletes() = runTest {
        val silent = object : InferenceBackend {
            override fun generateStream(prompt: String, stream: GenStream) = Unit
        }
        val agent = Agent {
            template(Plain)
            backend(silent)
            streamIdleTimeoutMs(200)
        }
        val chunks = agent.stream("Hi").toList()

        assertIs<AgentStreamChunk.Failure>(chunks.first())
        assertIs<AgentStreamChunk.Done>(chunks.last())
    }
}
