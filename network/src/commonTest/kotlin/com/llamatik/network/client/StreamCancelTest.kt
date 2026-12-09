package com.llamatik.network.client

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals

class StreamCancelTest {

    private val sseHeaders = headersOf(
        HttpHeaders.ContentType to listOf("text/event-stream"),
        "X-Stream-Resume" to listOf("1"),
    )

    /** Path and stream id of every request the mock server received. */
    private val requests = mutableListOf<Pair<String, String?>>()
    private val requestsLock = Mutex()

    private fun client(
        engine: MockEngine,
        retryPolicy: StreamRetryPolicy = StreamRetryPolicy(),
    ) = LlamatikServerClient(
        config = LlamatikServerConfig("localhost", 8080),
        httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json() }
            defaultRequest { contentType(ContentType.Application.Json) }
        },
        retryPolicy = retryPolicy,
    )

    private fun MockEngine.Companion.recording(streamBody: () -> Any) = MockEngine { request ->
        requestsLock.withLock { requests += request.url.encodedPath to request.headers["X-Stream-Id"] }
        if (request.url.encodedPath.endsWith("/stream/cancel")) {
            respond("""{"ok":true}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        } else {
            when (val body = streamBody()) {
                is ByteChannel -> respond(body, HttpStatusCode.OK, sseHeaders)
                else -> respond(body.toString(), HttpStatusCode.OK, sseHeaders)
            }
        }
    }

    @Test
    fun `cancelling the collector cancels the stream on the server`() = runTest {
        withContext(Dispatchers.Default) {
            // The server sends one delta and keeps generating.
            val body = ByteChannel()
            val client = client(MockEngine.recording { body })

            body.writeStringUtf8("id: 1\ndata: {\"event\":\"delta\",\"text\":\"Hel\"}\n\n")
            body.flush()
            assertEquals("Hel", withTimeout(5_000) { client.streamGenerate("hi").first() })
            body.cancel(null)

            val (streamPath, streamId) = requests.first()
            assertEquals("/v1/generation/stream", streamPath)
            assertEquals(listOf("/v1/stream/cancel" to streamId), requests.drop(1))
        }
    }

    @Test
    fun `cancelling while waiting to reconnect cancels the stream on the server`() = runTest {
        withContext(Dispatchers.Default) {
            // The connection drops after one delta; the client waits before reconnecting.
            val dropped = "id: 1\ndata: {\"event\":\"delta\",\"text\":\"Hel\"}\n\n"
            val client = client(
                MockEngine.recording { dropped },
                retryPolicy = StreamRetryPolicy(baseDelayMs = 60_000, maxDelayMs = 60_000),
            )

            withTimeoutOrNull(500) { client.streamGenerate("hi").toList() }

            val (_, streamId) = requests.first()
            assertEquals(listOf("/v1/stream/cancel" to streamId), requests.drop(1))
        }
    }

    @Test
    fun `a completed stream is not cancelled`() = runTest {
        withContext(Dispatchers.Default) {
            val done = "id: 1\ndata: {\"event\":\"delta\",\"text\":\"Hi\"}\n\nid: 2\ndata: {\"event\":\"done\"}\n\n"
            val client = client(MockEngine.recording { done })

            assertEquals(listOf("Hi"), client.streamGenerate("hi").toList())
            assertEquals(listOf("/v1/generation/stream"), requests.map { it.first })
        }
    }
}
