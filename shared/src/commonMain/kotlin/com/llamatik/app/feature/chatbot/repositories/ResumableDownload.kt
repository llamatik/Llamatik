package com.llamatik.app.feature.chatbot.repositories

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.io.readByteArray

/** Where downloaded bytes go. [reset] throws away everything written so far. */
internal interface DownloadSink {
    suspend fun append(bytes: ByteArray)
    suspend fun reset()
}

/** The server refused the request, as opposed to the connection breaking. */
internal class HttpStatusException(val status: Int, url: String) : IllegalStateException("HTTP $status downloading $url")

private const val CHUNK_BYTES = 64L * 1024
internal const val DOWNLOAD_MAX_ATTEMPTS = 6

/**
 * Downloads [url] into [sink] and carries on from where it stopped when the connection breaks.
 *
 * Models are large (the biggest are over 2 GB), and a long transfer often loses its connection part way
 * ("BUFFER_UNDERFLOW with EOF"). Starting again from zero each time makes such a download practically
 * impossible, so after a break the request is repeated with a `Range` header for the missing part.
 * If the server ignores the range and sends the whole file, the sink is reset and the file is written again.
 *
 * Errors that retrying cannot fix (the server answering 4xx) and cancellation are not retried.
 * [pause] is the wait between attempts, replaceable so tests do not sleep.
 */
internal suspend fun HttpClient.downloadResumable(
    url: String,
    sink: DownloadSink,
    maxAttempts: Int = DOWNLOAD_MAX_ATTEMPTS,
    pause: suspend (attempt: Int) -> Unit = { attempt -> delay(1_000L * attempt) },
    onProgress: ((downloaded: Long, total: Long) -> Unit)? = null,
) {
    val ctx = currentCoroutineContext()
    var downloaded = 0L
    var attempt = 0

    while (true) {
        attempt++
        try {
            prepareGet(url) {
                if (downloaded > 0) header(HttpHeaders.Range, "bytes=$downloaded-")
            }.execute { response ->
                if (downloaded > 0 && response.status == HttpStatusCode.OK) {
                    // The server sent the whole file again instead of the rest.
                    Logger.w { "Server ignored the Range request for $url; downloading again from the start" }
                    sink.reset()
                    downloaded = 0
                } else if (!response.status.isSuccess()) {
                    throw HttpStatusException(response.status.value, url)
                }

                val remaining = response.contentLength() ?: -1L
                val total = if (remaining >= 0) downloaded + remaining else -1L
                val channel: ByteReadChannel = response.body()

                while (!channel.isClosedForRead) {
                    ctx.ensureActive()
                    val packet = channel.readRemaining(CHUNK_BYTES)
                    while (!packet.exhausted()) {
                        ctx.ensureActive()
                        val bytes = packet.readByteArray()
                        if (bytes.isEmpty()) break
                        sink.append(bytes)
                        downloaded += bytes.size
                        onProgress?.invoke(downloaded, total)
                    }
                }
                // A connection that ends early without an error would otherwise look like success.
                if (total >= 0 && downloaded < total) {
                    throw IllegalStateException("Connection closed after $downloaded of $total bytes")
                }
            }
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            // 4xx will not change on a retry; a server error might.
            if (e.status < 500 || attempt >= maxAttempts) throw e
            Logger.w(e) { "Download of $url failed with ${e.status} (attempt $attempt/$maxAttempts)" }
            pause(attempt)
        } catch (e: Throwable) {
            if (attempt >= maxAttempts) throw e
            Logger.w(e) { "Download of $url interrupted after $downloaded bytes (attempt $attempt/$maxAttempts), resuming" }
            pause(attempt)
        }
    }
}
