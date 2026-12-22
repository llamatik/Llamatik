package com.llamatik.app.feature.deeplink

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Real threads: the reader has a timeout, which the test scheduler's virtual time would cut short.
class HuggingFaceRepositoryReaderTest {

    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val requested = mutableListOf<String>()

    private val info = """{"id": "Qwen/Qwen3-4B-GGUF", "private": false, "gated": false, "downloads": 1234,
        "pipeline_tag": "text-generation", "cardData": {"license": "apache-2.0"},
        "gguf": {"total": 4022468096, "architecture": "qwen3", "context_length": 262144}}"""
    private val tree = """[
        {"type": "file", "path": "README.md", "size": 5000},
        {"type": "directory", "path": "Q8"},
        {"type": "file", "path": "Qwen3-4B-Q4_K_M.gguf", "size": 2497000000},
        {"type": "file", "path": "Q8/Qwen3-4B-Q8_0.gguf", "size": 4280000000}
    ]"""
    private val readme = "---\nlicense: apache-2.0\n---\n\n# Qwen3-4B\n\nQwen3 is the latest large language model series, built for reasoning and agents.\n"

    private fun reader(
        infoBody: String = info,
        infoStatus: HttpStatusCode = HttpStatusCode.OK,
        treeStatus: HttpStatusCode = HttpStatusCode.OK,
    ) = HuggingFaceRepositoryReader(
        HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                requested += path
                when {
                    "/tree/" in path -> respond(tree, treeStatus, json)
                    path.endsWith("/README.md") -> respond(readme, HttpStatusCode.OK)
                    else -> respond(infoBody, infoStatus, json)
                }
            },
        ),
    )

    @Test
    fun `a repository is read with its details and its files`() = runTest {
        withContext(Dispatchers.Default) {
            val found = assertIs<RepositoryLookup.Found>(reader().lookup("Qwen/Qwen3-4B-GGUF")).repository
            assertEquals("apache-2.0", found.license)
            assertEquals("qwen3", found.architecture)
            assertEquals(4022468096L, found.parameterCount)
            assertEquals(262144, found.contextLength)
            assertEquals("text-generation", found.pipelineTag)
            assertEquals(
                listOf(HuggingFaceFile("README.md", 5000), HuggingFaceFile("Qwen3-4B-Q4_K_M.gguf", 2497000000), HuggingFaceFile("Q8/Qwen3-4B-Q8_0.gguf", 4280000000)),
                found.files,
            )
            assertEquals("Qwen3 is the latest large language model series, built for reasoning and agents.", found.description)
        }
    }

    @Test
    fun `only the public Hugging Face API is used, with no credentials`() = runTest {
        withContext(Dispatchers.Default) {
            reader().lookup("Qwen/Qwen3-4B-GGUF")
            assertTrue(requested.all { it.startsWith("/api/models/Qwen/Qwen3-4B-GGUF") || it.endsWith("/README.md") }, requested.toString())
        }
    }

    @Test
    fun `a repository that does not exist, needs an agreement, or is private`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(RepositoryLookup.NotFound, reader(infoStatus = HttpStatusCode.NotFound).lookup("a/b"))
            assertEquals(RepositoryLookup.Gated, reader(infoBody = """{"gated": "auto"}""").lookup("a/b"))
            assertEquals(RepositoryLookup.Gated, reader(infoBody = """{"gated": "manual"}""").lookup("a/b"))
            assertEquals(RepositoryLookup.Private, reader(infoBody = """{"private": true, "gated": false}""").lookup("a/b"))
            assertEquals(RepositoryLookup.Private, reader(infoStatus = HttpStatusCode.Unauthorized).lookup("a/b"))
        }
    }

    @Test
    fun `when Hugging Face cannot be reached or answers nonsense`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(RepositoryLookup.Unavailable, reader(infoStatus = HttpStatusCode.InternalServerError).lookup("a/b"))
            assertEquals(RepositoryLookup.Unavailable, reader(treeStatus = HttpStatusCode.ServiceUnavailable).lookup("a/b"))
            assertEquals(RepositoryLookup.Unavailable, reader(infoBody = "not json").lookup("a/b"))
            assertEquals(RepositoryLookup.Unavailable, HuggingFaceRepositoryReader(HttpClient(MockEngine { error("offline") })).lookup("a/b"))
        }
    }

    @Test
    fun `an invalid id never reaches the network`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(RepositoryLookup.NotFound, reader().lookup("../etc/passwd"))
            assertTrue(requested.isEmpty())
        }
    }

    @Test
    fun `the first readable paragraph of a model card is the description`() {
        assertNull(HuggingFaceRepositoryReader.firstParagraph(""))
        assertNull(HuggingFaceRepositoryReader.firstParagraph("---\nlicense: mit\n---\n# Title\n"))
        assertEquals(
            "A small model for everyday chat and tools.",
            HuggingFaceRepositoryReader.firstParagraph("# T\n\n![logo](x.png)\n\n[![badge](b.svg)](l)\n\n<div>html</div>\n\n**A small model** for [everyday chat](http://x) and `tools`.\n\nSecond."),
        )
        val long = HuggingFaceRepositoryReader.firstParagraph("word ".repeat(200))!!
        assertTrue(long.length <= 401 && long.endsWith("…"), long.length.toString())
    }

    @Test
    fun `a listing in several pages is read in full`() = runTest {
        withContext(Dispatchers.Default) {
            val next = "https://huggingface.co/api/models/a/b/tree/main?recursive=true&cursor=abc"
            val client = HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    when {
                        "/tree/" in path && request.url.parameters["cursor"] == null ->
                            respond("""[{"type":"file","path":"a-q4.gguf","size":1}]""", HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.Link to listOf("<$next>; rel=\"next\"")))
                        "/tree/" in path -> respond("""[{"type":"file","path":"b-q8.gguf","size":2}]""", HttpStatusCode.OK, json)
                        path.endsWith("/README.md") -> respond("", HttpStatusCode.NotFound)
                        else -> respond(info, HttpStatusCode.OK, json)
                    }
                },
            )
            val found = assertIs<RepositoryLookup.Found>(HuggingFaceRepositoryReader(client).lookup("a/b")).repository
            assertEquals(listOf("a-q4.gguf", "b-q8.gguf"), found.files.map { it.path })
        }
    }

    @Test
    fun `only the next page of this repository's listing is followed`() {
        val ok = "<https://huggingface.co/api/models/a/b/tree/main?cursor=1>; rel=\"next\""
        assertEquals("https://huggingface.co/api/models/a/b/tree/main?cursor=1", HuggingFaceRepositoryReader.nextPage(ok, "a/b"))
        assertNull(HuggingFaceRepositoryReader.nextPage("<https://evil.example/api/models/a/b/tree/x>; rel=\"next\"", "a/b"))
        assertNull(HuggingFaceRepositoryReader.nextPage("<https://huggingface.co/api/models/other/repo/tree/x>; rel=\"next\"", "a/b"))
        assertNull(HuggingFaceRepositoryReader.nextPage("<https://huggingface.co/api/models/a/b/tree/x>; rel=\"prev\"", "a/b"))
        assertNull(HuggingFaceRepositoryReader.nextPage(null, "a/b"))
    }
}
