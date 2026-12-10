package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.repositories.HfLookup
import com.llamatik.app.feature.chatbot.repositories.HuggingFaceResolver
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
import kotlin.test.assertNull

// Runs on real threads: the lookup has a timeout, which the test scheduler's virtual time would cut short.
class HuggingFaceResolverTest {

    private val url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf?download=true"
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val seen = mutableListOf<String>()

    private fun resolver(
        info: String = """{"id": "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "gated": false}""",
        infoStatus: HttpStatusCode = HttpStatusCode.OK,
        tree: String = """[
            {"type": "file", "path": "README.md", "size": 6000},
            {"type": "file", "path": "qwen2.5-1.5b-instruct-q4_k_m.gguf", "size": 1117320736, "lfs": {"size": 1117320736}},
            {"type": "file", "path": "qwen2.5-1.5b-instruct-q8_0.gguf", "size": 1894532128}
        ]""",
        treeStatus: HttpStatusCode = HttpStatusCode.OK,
    ) = HuggingFaceResolver(
        HttpClient(
            MockEngine { request ->
                seen += request.url.encodedPath
                if (request.url.encodedPath.contains("/tree/")) respond(tree, treeStatus, json) else respond(info, infoStatus, json)
            },
        ),
    )

    @Test
    fun `an address is taken apart`() {
        val ref = HuggingFaceResolver.parse(url)
        assertEquals("Qwen/Qwen2.5-1.5B-Instruct-GGUF", ref?.repo)
        assertEquals("main", ref?.revision)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", ref?.file)
        assertNull(HuggingFaceResolver.parse("https://example.com/model.gguf"))
        assertNull(HuggingFaceResolver.parse("https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF"))
    }

    @Test
    fun `a file that is there is reported with its real size`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(HfLookup.Found(1117), resolver().lookup(url))
            assertEquals(
                listOf("/api/models/Qwen/Qwen2.5-1.5B-Instruct-GGUF", "/api/models/Qwen/Qwen2.5-1.5B-Instruct-GGUF/tree/main"),
                seen,
            )
        }
    }

    @Test
    fun `a renamed or deleted file is reported missing`() = runTest {
        withContext(Dispatchers.Default) {
            val tree = """[{"type": "file", "path": "qwen2.5-1.5b-instruct-q8_0.gguf", "size": 1894532128}]"""
            assertEquals(HfLookup.Missing, resolver(tree = tree).lookup(url))
            assertEquals(HfLookup.Missing, resolver(infoStatus = HttpStatusCode.NotFound).lookup(url))
        }
    }

    @Test
    fun `a repository that needs an agreement or an account is not offered`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(HfLookup.Gated, resolver(info = """{"gated": "auto"}""").lookup(url))
            assertEquals(HfLookup.Gated, resolver(info = """{"gated": "manual"}""").lookup(url))
            assertEquals(HfLookup.Gated, resolver(infoStatus = HttpStatusCode.Unauthorized).lookup(url))
        }
    }

    @Test
    fun `when Hugging Face cannot be asked the catalog's own details are used`() = runTest {
        withContext(Dispatchers.Default) {
            assertEquals(HfLookup.Unavailable, resolver(infoStatus = HttpStatusCode.InternalServerError).lookup(url))
            assertEquals(HfLookup.Unavailable, resolver(treeStatus = HttpStatusCode.ServiceUnavailable).lookup(url))
            assertEquals(HfLookup.Unavailable, resolver(info = "not json").lookup(url))
            // A custom address is not looked up at all.
            assertEquals(HfLookup.Unavailable, resolver().lookup("https://example.com/model.gguf"))
            val broken = HuggingFaceResolver(HttpClient(MockEngine { error("offline") }))
            assertEquals(HfLookup.Unavailable, broken.lookup(url))
        }
    }
}
