package com.llamatik.routes

import com.llamatik.core.platform.GenStream
import com.llamatik.fakes.FakeLlamaService
import com.llamatik.llama.LlamaServicePort
import com.llamatik.withTestApp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamCancelTest {

    /** Emits one delta, then generates until the native cancel is called. */
    private class EndlessLlamaService : LlamaServicePort by FakeLlamaService() {
        val started = CompletableDeferred<Unit>()
        val cancelCalls = AtomicInteger()
        private val cancelled = CountDownLatch(1)

        override fun generateStream(prompt: String, callback: GenStream) {
            callback.onDelta("hello")
            started.complete(Unit)
            cancelled.await(30, TimeUnit.SECONDS)
        }

        override suspend fun cancelGenerate(): Result<Unit> {
            cancelCalls.incrementAndGet()
            cancelled.countDown()
            return Result.success(Unit)
        }
    }

    private suspend fun io.ktor.client.HttpClient.stream(streamId: String) =
        post("/v1/generation/stream") {
            contentType(ContentType.Application.Json)
            header("X-Stream-Id", streamId)
            setBody("""{"prompt":"hello"}""")
        }

    private suspend fun io.ktor.client.HttpClient.cancel(streamId: String?) =
        post("/v1/stream/cancel") {
            streamId?.let { header("X-Stream-Id", it) }
        }

    @Test
    fun `cancelling a running stream stops the generation and ends the stream`() {
        val service = EndlessLlamaService()
        withTestApp(llama = service) {
            coroutineScope {
                val body = async { client.stream("cancel-running").bodyAsText() }
                withTimeout(10_000) { service.started.await() }

                assertEquals(HttpStatusCode.OK, client.cancel("cancel-running").status)

                val text = withTimeout(10_000) { body.await() }
                assertTrue(text.contains("\"event\":\"delta\",\"text\":\"hello\""))
                assertTrue(text.contains("\"event\":\"error\""), text)
                assertEquals(1, service.cancelCalls.get())
            }
        }
    }

    @Test
    fun `cancelling an unknown stream returns 404`() = withTestApp {
        assertEquals(HttpStatusCode.NotFound, client.cancel("never-existed").status)
    }

    @Test
    fun `cancelling without a stream id returns 400`() = withTestApp {
        assertEquals(HttpStatusCode.BadRequest, client.cancel(null).status)
    }
}
