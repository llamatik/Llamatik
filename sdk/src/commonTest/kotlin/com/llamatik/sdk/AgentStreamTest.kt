package com.llamatik.sdk

import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.GenerationHandle
import com.llamatik.core.platform.InferenceBackend
import com.llamatik.sdk.chat.Plain
import com.llamatik.sdk.framework.Agent
import com.llamatik.sdk.framework.AgentStreamChunk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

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

    /** Emits [tokens] and then goes silent, recording whether the agent stopped the generation. */
    private class StallingBackend(
        private val tokens: List<String> = emptyList(),
        private val complete: Boolean = false,
    ) : InferenceBackend {
        val cancelled = CompletableDeferred<Unit>()

        override fun generateStream(prompt: String, stream: GenStream) {
            startStream(prompt, stream)
        }

        override fun startStream(prompt: String, stream: GenStream): GenerationHandle {
            tokens.forEach(stream::onDelta)
            if (complete) stream.onComplete()
            return GenerationHandle { cancelled.complete(Unit) }
        }
    }

    private class FailingBackend(private val message: String) : InferenceBackend {
        override fun generateStream(prompt: String, stream: GenStream) {
            stream.onError(message)
        }
    }

    private val tokens = List(100) { "t$it " }

    private fun agentWith(
        backend: InferenceBackend,
        maxTokenCount: Int = tokens.size + 1,
        idleMs: Long? = null,
    ) = Agent {
        template(Plain)
        maxTokens(maxTokenCount)
        backend(backend)
        if (idleMs != null) streamIdleTimeoutMs(idleMs)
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
        // The backend emits from a real thread, so the agent's idle timeout must run on real time.
        // Under runTest's virtual time the scheduler skips the timeout ahead whenever that thread
        // is slow, and the turn ends early with only part of the answer.
        val chunks = withContext(Dispatchers.Default) {
            agentWith(AsyncBackend(tokens)).stream("Hi").toList()
        }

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

    @Test
    fun idleTimeoutCancelsTheBackendGeneration() = runTest {
        val backend = StallingBackend()
        val agent = agentWith(backend, idleMs = 200)
        agent.stream("Hi").toList()

        assertTrue(backend.cancelled.isCompleted)
    }

    @Test
    fun cancellingTheCollectorCancelsTheBackendGeneration() = runTest {
        val backend = StallingBackend(tokens = listOf("t0 "))
        val agent = agentWith(backend, idleMs = 0)
        agent.stream("Hi").first { it is AgentStreamChunk.Delta }

        withTimeout(5_000) { backend.cancelled.await() }
    }

    @Test
    fun reachingMaxTokensCancelsTheBackendGeneration() = runTest {
        val backend = StallingBackend(tokens = tokens)
        val agent = agentWith(backend, maxTokenCount = 10)
        agent.stream("Hi").toList()

        assertTrue(backend.cancelled.isCompleted)
    }

    @Test
    fun aCompletedGenerationIsNotCancelled() = runTest {
        val backend = StallingBackend(tokens = tokens, complete = true)
        val chunks = agentWith(backend).stream("Hi").toList()

        assertEquals(tokens, deltas(chunks))
        assertFalse(backend.cancelled.isCompleted)
    }
}
