package com.llamatik.network.router

import com.llamatik.core.platform.GenStream
import com.llamatik.network.client.LlamatikServerClient
import com.llamatik.network.client.LlamatikServerConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteInferenceBackendTest {

    @Test
    fun `cancelling the handle closes the stream without a completion callback`() = runTest {
        // Real dispatcher: the mock engine delivers bytes on another thread.
        withContext(Dispatchers.Default) {
            // The server sends one delta and then keeps the connection open without finishing.
            val body = ByteChannel()
            val engine = MockEngine {
                respond(
                    body,
                    HttpStatusCode.OK,
                    headersOf(
                        HttpHeaders.ContentType to listOf("text/event-stream"),
                        "X-Stream-Resume" to listOf("1"),
                    ),
                )
            }
            val httpClient = HttpClient(engine) {
                install(ContentNegotiation) { json() }
                defaultRequest { contentType(ContentType.Application.Json) }
            }
            val client = LlamatikServerClient(LlamatikServerConfig("localhost", 8080), httpClient)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val firstDelta = CompletableDeferred<String>()
            val endings = mutableListOf<String>()
            val stream = object : GenStream {
                override fun onDelta(text: String) {
                    firstDelta.complete(text)
                }

                override fun onComplete() {
                    endings += "complete"
                }

                override fun onError(message: String) {
                    endings += "error: $message"
                }
            }

            try {
                val handle = RemoteInferenceBackend(client, scope).startStream("hi", stream)
                body.writeStringUtf8("id: 1\ndata: {\"event\":\"delta\",\"text\":\"Hel\"}\n\n")
                body.flush()
                assertEquals("Hel", withTimeout(5_000) { firstDelta.await() })

                handle.cancel()

                withTimeout(5_000) { scope.coroutineContext.job.children.forEach { it.join() } }
                assertEquals(emptyList(), endings)
            } finally {
                scope.cancel()
                body.cancel(null)
                httpClient.close()
            }
        }
    }
}
