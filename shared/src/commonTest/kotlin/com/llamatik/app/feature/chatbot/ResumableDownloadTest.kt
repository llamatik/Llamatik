package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.repositories.DownloadSink
import com.llamatik.app.feature.chatbot.repositories.HttpStatusException
import com.llamatik.app.feature.chatbot.repositories.downloadResumable
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResumableDownloadTest {

    private val data = ByteArray(3_000) { (it % 251).toByte() }
    private val url = "https://example.com/model.gguf"

    private class MemorySink : DownloadSink {
        var bytes = ByteArray(0)
        var resets = 0
        override suspend fun append(bytes: ByteArray) { this.bytes += bytes }
        override suspend fun reset() { bytes = ByteArray(0); resets++ }
    }

    /** What each request asked for, and how many bytes the sink held when it was made. */
    private data class Seen(val range: String?, val sinkSize: Int)

    private val seen = mutableListOf<Seen>()

    private fun client(sink: MemorySink, answer: suspend MockRequestHandleScope.(HttpRequestData, Int) -> HttpResponseData) =
        HttpClient(
            MockEngine { request ->
                seen += Seen(request.headers[HttpHeaders.Range], sink.bytes.size)
                answer(request, seen.size)
            },
        )

    private fun MockRequestHandleScope.full(bytes: ByteArray = data) =
        respond(bytes, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, bytes.size.toString()))

    private fun MockRequestHandleScope.rest(from: Int) =
        respond(
            data.copyOfRange(from, data.size),
            HttpStatusCode.PartialContent,
            headersOf(HttpHeaders.ContentLength, (data.size - from).toString()),
        )

    private suspend fun MockRequestHandleScope.cutAfter(count: Int): HttpResponseData {
        val channel = ByteChannel()
        channel.writeFully(data, 0, count)
        channel.cancel(IllegalStateException("BUFFER_UNDERFLOW with EOF"))
        return respond(
            channel,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentLength, data.size.toString()),
        )
    }

    private fun rangeStart(range: String?) = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()

    @Test
    fun `a complete download needs one request and reports progress`() = runTest {
        val sink = MemorySink()
        var last = 0L to 0L
        client(sink) { _, _ -> full() }.downloadResumable(url, sink, pause = {}) { done, total -> last = done to total }

        assertContentEquals(data, sink.bytes)
        assertEquals(1, seen.size)
        assertNull(seen.single().range)
        assertEquals(data.size.toLong() to data.size.toLong(), last)
    }

    @Test
    fun `a connection that breaks is resumed from the bytes already written`() = runTest {
        val sink = MemorySink()
        client(sink) { _, n -> if (n == 1) cutAfter(1_000) else rest(rangeStart(seen.last().range) ?: 0) }
            .downloadResumable(url, sink, pause = {})

        assertContentEquals(data, sink.bytes)
        assertEquals(2, seen.size)
        // The second request asks only for what is missing.
        val second = seen[1]
        assertEquals(second.sinkSize.takeIf { it > 0 }, rangeStart(second.range))
        assertEquals(0, sink.resets)
    }

    @Test
    fun `a connection that ends early without an error is also resumed`() = runTest {
        val sink = MemorySink()
        // 200 with a Content-Length larger than the body: the stream just stops.
        client(sink) { _, n ->
            if (n == 1) {
                respond(data.copyOfRange(0, 800), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, data.size.toString()))
            } else {
                rest(rangeStart(seen.last().range) ?: 0)
            }
        }.downloadResumable(url, sink, pause = {})

        assertContentEquals(data, sink.bytes)
        assertEquals(2, seen.size)
        // 800 bytes had arrived, so only the rest is asked for.
        assertEquals("bytes=800-", seen[1].range)
    }

    @Test
    fun `a server that ignores the range makes the download start again`() = runTest {
        val sink = MemorySink()
        client(sink) { _, n ->
            if (n == 1) {
                respond(data.copyOfRange(0, 800), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, data.size.toString()))
            } else {
                full() // answers 200 with the whole file although a range was asked for
            }
        }.downloadResumable(url, sink, pause = {})

        assertContentEquals(data, sink.bytes)
        // Without a reset the first 800 bytes would be there twice.
        assertEquals(1, sink.resets)
        assertEquals("bytes=800-", seen[1].range)
    }

    @Test
    fun `a missing file is not retried`() = runTest {
        val sink = MemorySink()
        val error = assertFailsWith<HttpStatusException> {
            client(sink) { _, _ -> respond("", HttpStatusCode.NotFound) }.downloadResumable(url, sink, pause = {})
        }
        assertEquals(404, error.status)
        assertEquals(1, seen.size)
    }

    @Test
    fun `a server error is retried`() = runTest {
        val sink = MemorySink()
        client(sink) { _, n -> if (n < 3) respond("", HttpStatusCode.ServiceUnavailable) else full() }
            .downloadResumable(url, sink, pause = {})

        assertContentEquals(data, sink.bytes)
        assertEquals(3, seen.size)
    }

    @Test
    fun `it gives up after the allowed attempts and says why`() = runTest {
        val sink = MemorySink()
        val error = assertFails {
            client(sink) { _, _ -> cutAfter(500) }.downloadResumable(url, sink, maxAttempts = 3, pause = {})
        }
        // Ktor throws the channel's cause either as it is or wrapped in ClosedByteChannelException,
        // depending on timing, so look for the reason anywhere in the cause chain.
        val reasons = generateSequence(error) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(reasons.any { "BUFFER_UNDERFLOW" in it || "Connection closed" in it }, reasons.toString())
        assertEquals(3, seen.size)
    }

    @Test
    fun `a file left half way by an earlier run is carried on from its size`() = runTest {
        val sink = MemorySink().also { it.bytes = data.copyOfRange(0, 1_200) }
        client(sink) { _, _ -> rest(rangeStart(seen.last().range) ?: 0) }.downloadResumable(url, sink, startOffset = 1_200L, pause = {})

        assertContentEquals(data, sink.bytes)
        assertEquals("bytes=1200-", seen.single().range)
        assertEquals(0, sink.resets)
    }

    @Test
    fun `a file that is already complete is left alone when the server says nothing more can be sent`() = runTest {
        val sink = MemorySink().also { it.bytes = data }
        client(sink) { _, _ -> respond("", HttpStatusCode.RequestedRangeNotSatisfiable) }
            .downloadResumable(url, sink, startOffset = data.size.toLong(), pause = {})

        assertContentEquals(data, sink.bytes)
        assertEquals(1, seen.size)
        assertEquals(0, sink.resets)
    }
}
