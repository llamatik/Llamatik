package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.model.ModelFile
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.feature.chatbot.repositories.downloadSplitFiles
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Downloads a three-file model into a real folder from a mock server that honours `Range`. */
class SplitDownloadTest {

    private val root = Files.createTempDirectory("llamatik-split").toFile()
    private val folder = File(root, "Model").absolutePath

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private val names = (1..3).map { "m-q4-0000$it-of-00003.gguf" }
    private val content = names.mapIndexed { i, _ -> ByteArray(2_000 + i * 500) { (it + i).toByte() } }
    private val files = names.mapIndexed { i, name ->
        // The catalog sizes are only used for progress; 0 MB would divide by nothing, so use small real ones.
        ModelFile("https://h/Qwen/M/resolve/main/$name?download=true", sizeMb = 1)
    }

    /** What each request asked for. */
    private val requests = mutableListOf<Pair<String, String?>>()

    private fun client() = HttpClient(
        MockEngine { request ->
            val name = request.url.encodedPath.substringAfterLast('/')
            val body = content[names.indexOf(name)]
            val range = request.headers[HttpHeaders.Range]
            requests += name to range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
            when {
                from == null -> respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, body.size.toString()))
                from >= body.size -> respond("", HttpStatusCode.RequestedRangeNotSatisfiable)
                else -> {
                    val rest = body.copyOfRange(from, body.size)
                    respond(rest, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentLength, rest.size.toString()))
                }
            }
        },
    )

    private fun file(i: Int) = File(folder, names[i])

    @Test
    fun `every file is downloaded under its own name into one folder, and the first is returned`() = runTest {
        val percents = mutableListOf<Int>()
        val first = client().downloadSplitFiles(files, folder, onProgress = { percents += it }, pause = {})

        assertEquals(file(0).absolutePath, File(first).absolutePath)
        names.indices.forEach { assertContentEquals(content[it], file(it).readBytes(), names[it]) }
        // The engine finds the other shards from the first one's path: they must all be there.
        assertTrue(SplitGguf.shardPaths(first).all { File(it).isFile })
        assertEquals(100, percents.last())
        assertEquals(percents.sorted(), percents)
    }

    @Test
    fun `a download that was interrupted carries on, and finished files are not fetched again`() = runTest {
        // Earlier run: the first file complete, the second half written, the third not started.
        File(folder).mkdirs()
        file(0).writeBytes(content[0])
        file(1).writeBytes(content[1].copyOfRange(0, 700))

        client().downloadSplitFiles(files, folder, pause = {})

        names.indices.forEach { assertContentEquals(content[it], file(it).readBytes(), names[it]) }
        // The finished file costs only the question "is there more?", the half one asks for the rest.
        assertEquals(names[0] to "bytes=${content[0].size}-", requests[0])
        assertEquals(names[1] to "bytes=700-", requests[1])
        assertEquals(names[2] to null, requests[2])
        assertEquals(3, requests.size)
    }

    @Test
    fun `files that are not shards one to N of one model are refused before anything is downloaded`() = runTest {
        assertFailsWith<IllegalArgumentException> {
            client().downloadSplitFiles(files.take(2), folder, pause = {})
        }
        assertFalse(File(folder).exists())
        assertTrue(requests.isEmpty())
    }
}
