package com.llamatik.sdk.agent.web

import com.llamatik.sdk.agent.tools.ToolResult
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearxngTest {

    private val resultsJson = """{
        "query": "coffee machine",
        "results": [
            {"title": "Aroma <b>cheap</b>", "url": "https://shop.example/aroma", "content": "30 euros &amp; fast"},
            {"title": "Aroma again", "url": "https://shop.example/aroma", "content": "duplicate"},
            {"title": "No link here"},
            {"title": "Drip machine", "url": "https://other.example/drip", "content": "Twelve models"}
        ]
    }"""

    // ---- the address ----

    @Test
    fun `an address is cleaned up`() {
        assertEquals("http://192.168.1.10:8080", normaliseInstanceUrl("192.168.1.10:8080"))
        assertEquals("http://localhost:8888", normaliseInstanceUrl(" http://localhost:8888/ "))
        assertEquals("https://search.example", normaliseInstanceUrl("https://search.example/search"))
        assertEquals("https://search.example/searx", normaliseInstanceUrl("https://search.example/searx/search/"))
        assertEquals("https://search.example", normaliseInstanceUrl("https://search.example:443/"))
        assertEquals("http://host", normaliseInstanceUrl("http://host:80"))
    }

    @Test
    fun `things that are not an address are refused`() {
        assertNull(normaliseInstanceUrl(""))
        assertNull(normaliseInstanceUrl("   "))
        assertNull(normaliseInstanceUrl("ftp://search.example"))
    }

    @Test
    fun `searxng is used only with an address`() {
        val settings = WebSearchSettings(MapSettings())
        settings.provider = WebSearchProviderId.SEARXNG
        assertEquals(WebSearchProviderId.DUCKDUCKGO, settings.effectiveProvider)
        settings.searxngUrl = "192.168.1.10:8080"
        assertEquals(WebSearchProviderId.SEARXNG, settings.effectiveProvider)
        assertEquals("http://192.168.1.10:8080", settings.searxngBaseUrl)
    }

    // ---- the results ----

    @Test
    fun `results are read, cleaned and de-duplicated`() {
        val results = assertNotNull(SearxngSearch.parse(resultsJson, limit = 5))
        assertEquals(listOf("Aroma cheap", "Drip machine"), results.map { it.title })
        assertEquals("30 euros & fast", results[0].snippet)
        assertEquals(1, SearxngSearch.parse(resultsJson, limit = 1)?.size)
    }

    @Test
    fun `a page that is not JSON is not mistaken for results`() {
        assertNull(SearxngSearch.parse("<html><body>Search</body></html>", 5))
        assertNull(SearxngSearch.parse("""{"error": "forbidden"}""", 5))
        assertEquals(emptyList(), SearxngSearch.parse("""{"results": []}""", 5))
    }

    // ---- the tool ----

    private class Consent(var decision: WebAccessDecision = WebAccessDecision.ALLOW_ONCE) : WebAccessConsent {
        val asked = mutableListOf<WebAccessRequest>()
        override suspend fun request(request: WebAccessRequest): WebAccessDecision {
            asked += request
            return decision
        }
    }

    private val requests = mutableListOf<String>()
    private val lock = kotlinx.coroutines.sync.Mutex()

    private fun settings() = WebSearchSettings(MapSettings()).also {
        it.enabled = true
        it.provider = WebSearchProviderId.SEARXNG
        it.searxngUrl = "http://searx.lan:8080/"
    }

    private fun tool(
        settings: WebSearchSettings,
        consent: Consent,
        pagesToRead: Int = 0,
        answer: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = WebSearchTool(
        settings,
        WebAccessGate(settings, consent),
        HttpClient(MockEngine { request -> lock.withLock { requests += request.url.toString() }; answer(request) }),
        pagesToRead,
    )

    private fun json(body: String) = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun `the search goes to the user's server, asking for JSON, and names it in the consent`() = runTest {
        val consent = Consent()
        val result = tool(settings(), consent) { respond(resultsJson, HttpStatusCode.OK, json(resultsJson)) }
            .execute(mapOf("query" to "coffee machine"))

        assertIs<ToolResult.Success>(result)
        assertTrue("(SearXNG)" in result.summary, result.summary)
        assertTrue("https://shop.example/aroma" in result.summary)

        val url = io.ktor.http.Url(requests.single())
        assertEquals("searx.lan", url.host)
        assertEquals(8080, url.port)
        assertEquals("/search", url.encodedPath)
        assertEquals("coffee machine", url.parameters["q"])
        assertEquals("json", url.parameters["format"])

        // The user is told where the text goes: their own server, by address.
        assertEquals("searx.lan", consent.asked.single().destination)
        assertFalse(consent.asked.single().readsPages)
    }

    @Test
    fun `a server that refuses JSON says how to allow it`() = runTest {
        val forbidden = tool(settings(), Consent()) { respond("", HttpStatusCode.Forbidden) }
            .execute(mapOf("query" to "coffee"))
        assertIs<ToolResult.Failure>(forbidden)
        assertTrue("settings.yml" in forbidden.message && "searx.lan" in forbidden.message, forbidden.message)

        val html = tool(settings(), Consent()) { respond("<html>Search</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
            .execute(mapOf("query" to "coffee"))
        assertIs<ToolResult.Failure>(html)
        assertTrue("settings.yml" in html.message, html.message)
    }

    @Test
    fun `a rate limit and an unreachable server are explained`() = runTest {
        val limited = tool(settings(), Consent()) { respond("", HttpStatusCode.TooManyRequests) }.execute(mapOf("query" to "x"))
        assertIs<ToolResult.Failure>(limited)
        assertTrue("limiting" in limited.message, limited.message)

        val down = tool(settings(), Consent()) { error("connection refused") }.execute(mapOf("query" to "x"))
        assertIs<ToolResult.Failure>(down)
        assertTrue("Could not reach your SearXNG server at searx.lan" in down.message, down.message)
    }

    @Test
    fun `reading result pages can be turned off, and the consent says so`() = runTest {
        withContext(Dispatchers.Default) {
            val off = settings().also { it.readResultPages = false }
            val consentOff = Consent()
            tool(off, consentOff, pagesToRead = 3) { respond(resultsJson, HttpStatusCode.OK, json(resultsJson)) }
                .execute(mapOf("query" to "coffee"))
            assertFalse(consentOff.asked.single().readsPages)
            // Only the search itself was requested; no result page was opened.
            assertEquals(1, requests.size)

            requests.clear()
            val consentOn = Consent()
            val result = tool(settings(), consentOn, pagesToRead = 3) { request ->
                if (request.url.host == "searx.lan") {
                    respond(resultsJson, HttpStatusCode.OK, json(resultsJson))
                } else {
                    respond("", HttpStatusCode.InternalServerError)
                }
            }.execute(mapOf("query" to "coffee"))
            assertIs<ToolResult.Success>(result)
            // The user is warned that result pages are read, and they were asked for.
            assertTrue(consentOn.asked.single().readsPages)
            assertTrue(requests.any { "shop.example" in it })
        }
    }
}
