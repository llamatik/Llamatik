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
import kotlin.test.assertTrue

class WebToolsTest {

    private val duckHtml = """
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fcoffee">Cheap coffee machines</a>
        <a class="result__snippet" href="x">Great deals.</a>
    """.trimIndent()

    private val requests = mutableListOf<String>()

    private fun client(body: String = duckHtml, type: String = "text/html", status: HttpStatusCode = HttpStatusCode.OK) =
        HttpClient(
            MockEngine { request ->
                requests += request.url.toString()
                respond(body, status, headersOf(HttpHeaders.ContentType, type))
            },
        )

    private class Consent(var decision: WebAccessDecision) : WebAccessConsent {
        val asked = mutableListOf<WebAccessRequest>()
        override suspend fun request(request: WebAccessRequest): WebAccessDecision {
            asked += request
            return decision
        }
    }

    private fun setup(decision: WebAccessDecision, enabled: Boolean = true, client: HttpClient = client()): Triple<WebSearchSettings, Consent, WebSearchTool> {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = enabled }
        val consent = Consent(decision)
        return Triple(settings, consent, WebSearchTool(settings, WebAccessGate(settings, consent), client, pagesToRead = 0))
    }

    @Test
    fun `the tools are unavailable until the user opts in`() {
        val (settings, _, tool) = setup(WebAccessDecision.ALLOW_ALWAYS, enabled = false)
        assertFalse(tool.availability.isAvailable())
        settings.enabled = true
        assertTrue(tool.availability.isAvailable())
    }

    @Test
    fun `declining sends nothing to the network`() = runTest {
        val (_, consent, tool) = setup(WebAccessDecision.DENY)
        assertEquals(ToolResult.PermissionDenied, tool.execute(mapOf("query" to "cheap coffee machines")))
        assertTrue(requests.isEmpty())
        assertEquals("DuckDuckGo", consent.asked.single().destination)
        assertEquals("cheap coffee machines", consent.asked.single().detail)
    }

    @Test
    fun `allow once searches but asks again next time`() = runTest {
        val (settings, consent, tool) = setup(WebAccessDecision.ALLOW_ONCE)
        val first = tool.execute(mapOf("query" to "coffee"))
        assertIs<ToolResult.Success>(first)
        assertTrue("https://example.com/coffee" in first.summary, first.summary)
        assertFalse(settings.consentGranted)
        tool.execute(mapOf("query" to "coffee again"))
        assertEquals(2, consent.asked.size)
    }

    @Test
    fun `allow always is remembered`() = runTest {
        val (settings, consent, tool) = setup(WebAccessDecision.ALLOW_ALWAYS)
        tool.execute(mapOf("query" to "coffee"))
        tool.execute(mapOf("query" to "tea"))
        assertTrue(settings.consentGranted)
        assertEquals(1, consent.asked.size)
    }

    @Test
    fun `turning the feature off forgets the consent`() {
        val settings = WebSearchSettings(MapSettings())
        settings.enabled = true
        settings.consentGranted = true
        settings.enabled = false
        assertFalse(settings.consentGranted)
    }

    @Test
    fun `brave is used only with a key`() {
        val settings = WebSearchSettings(MapSettings())
        settings.provider = WebSearchProviderId.BRAVE
        assertEquals(WebSearchProviderId.DUCKDUCKGO, settings.effectiveProvider)
        settings.braveApiKey = "  abc  "
        assertEquals("abc", settings.braveApiKey)
        assertEquals(WebSearchProviderId.BRAVE, settings.effectiveProvider)
    }

    @Test
    fun `a blocked search is reported as a failure`() = runTest {
        val (_, _, tool) = setup(
            WebAccessDecision.ALLOW_ONCE,
            client = client(body = "<html>anomaly detected, solve the captcha</html>"),
        )
        val result = tool.execute(mapOf("query" to "coffee"))
        assertIs<ToolResult.Failure>(result)
        assertTrue("Brave" in result.message, result.message)
    }

    @Test
    fun `fetch refuses local addresses before asking the user`() = runTest {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true }
        val consent = Consent(WebAccessDecision.ALLOW_ALWAYS)
        val tool = WebFetchTool(settings, WebAccessGate(settings, consent), client())
        val result = tool.execute(mapOf("url" to "http://192.168.1.1/admin"))
        assertIs<ToolResult.Failure>(result)
        assertTrue(consent.asked.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `fetch returns the readable text of a page`() = runTest {
        val html = "<html><head><title>Deals</title></head><body><p>The Aroma costs 30 euros.</p><script>x()</script></body></html>"
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true; it.consentGranted = true }
        val tool = WebFetchTool(settings, WebAccessGate(settings, Consent(WebAccessDecision.DENY)), client(body = html))
        val result = tool.execute(mapOf("url" to "https://example.com/deals"))
        assertIs<ToolResult.Success>(result)
        assertTrue("The Aroma costs 30 euros." in result.summary, result.summary)
        assertTrue("Deals" in result.summary)
        assertFalse("x()" in result.summary)
    }

    @Test
    fun `fetch reports pages that are not text`() = runTest {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true; it.consentGranted = true }
        val tool = WebFetchTool(settings, WebAccessGate(settings, Consent(WebAccessDecision.DENY)), client(body = "PDF", type = "application/pdf"))
        assertIs<ToolResult.Failure>(tool.execute(mapOf("url" to "https://example.com/file.pdf")))
    }

    @Test
    fun `reading a search engine results page runs a search with the same words`() = runTest {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true; it.consentGranted = true }
        val registry = com.llamatik.sdk.agent.registry.ToolRegistry().apply {
            registerWebTools(settings, Consent(WebAccessDecision.DENY), client(), pagesToRead = 0)
        }
        val fetch = registry.get(WebToolIds.FETCH)!!
        val result = fetch.execute(mapOf("url" to "https://www.google.com/search?q=cheap+coffee+machines"))
        assertIs<ToolResult.Success>(result)
        assertTrue("was searched instead" in result.summary, result.summary)
        assertTrue("https://example.com/coffee" in result.summary, result.summary)
        // Google itself was never contacted.
        assertEquals(1, requests.size)
        assertTrue("duckduckgo" in requests.single(), requests.single())
    }

    @Test
    fun `a bare search engine address is refused with a pointer to web search`() = runTest {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true }
        val consent = Consent(WebAccessDecision.ALLOW_ALWAYS)
        val registry = com.llamatik.sdk.agent.registry.ToolRegistry().apply { registerWebTools(settings, consent, client(), pagesToRead = 0) }
        val result = registry.get(WebToolIds.FETCH)!!.execute(mapOf("url" to "https://www.google.com"))
        assertIs<ToolResult.Failure>(result)
        assertTrue("web.search" in result.message, result.message)
        assertTrue(requests.isEmpty())
        assertTrue(consent.asked.isEmpty())
    }

    // ---- the top results are opened after a search ----
    // These run on real threads (withContext(Dispatchers.Default)): the pages are read at the same time,
    // under a timeout, which the test scheduler's virtual time would otherwise cut short.

    private val article = "The Aroma costs 30 euros and brews a full pot in four minutes. " +
        "It has a removable tank, a keep-warm plate and a two year warranty. Reviewers like how quiet it is. ".repeat(2)

    private fun resultsHtml(vararg urls: String) = urls.joinToString("\n") {
        """<a class="result__a" href="$it">${io.ktor.http.Url(it).host} result</a><a class="result__snippet" href="x">snippet</a>"""
    }

    private val seenLock = kotlinx.coroutines.sync.Mutex()

    private fun pagesClient(results: String) = HttpClient(
        MockEngine { request ->
            seenLock.withLock { requests += request.url.toString() }
            val html = headersOf(HttpHeaders.ContentType, "text/html")
            when (request.url.host) {
                "html.duckduckgo.com" -> respond(results, HttpStatusCode.OK, html)
                "a.example", "b.example" -> respond(
                    "<html><head><title>${request.url.host} page</title></head><body><main><p>$article</p></main></body></html>",
                    HttpStatusCode.OK, html,
                )
                "c.example" -> respond("<html><body><p>Loading…</p></body></html>", HttpStatusCode.OK, html)
                else -> respond("", HttpStatusCode.InternalServerError)
            }
        },
    )

    private fun searchTool(results: String, pagesToRead: Int): WebSearchTool {
        val settings = WebSearchSettings(MapSettings()).also { it.enabled = true; it.consentGranted = true }
        return WebSearchTool(settings, WebAccessGate(settings, Consent(WebAccessDecision.DENY)), pagesClient(results), pagesToRead)
    }

    private val hosts get() = requests.map { io.ktor.http.Url(it).host }

    @Test
    fun `the text of the top results is added to a search, one page per site, nothing unsafe`() = runTest {
        withContext(Dispatchers.Default) {
            val results = resultsHtml(
                "https://a.example/review", "https://a.example/other", "https://www.google.com/search?q=x",
                "http://192.168.1.1/admin", "https://b.example/guide",
            )
            val result = searchTool(results, pagesToRead = 3).execute(mapOf("query" to "coffee machine"))
            assertIs<ToolResult.Success>(result)

            // The list comes first, then the text of the pages that were read.
            assertTrue(result.summary.startsWith("Search results for"))
            assertTrue("Text of the top results:" in result.summary, result.summary)
            assertTrue("Page https://a.example/review — a.example page:" in result.summary, result.summary)
            assertTrue("Page https://b.example/guide — b.example page:" in result.summary, result.summary)
            assertTrue("The Aroma costs 30 euros" in result.summary)

            // A second page of the same site, a search engine and a local address were never contacted.
            assertEquals(1, hosts.count { it == "a.example" })
            assertFalse("www.google.com" in hosts)
            assertFalse("192.168.1.1" in hosts)
        }
    }

    @Test
    fun `pages with no text or that fail are left out and never fail the search`() = runTest {
        withContext(Dispatchers.Default) {
            val results = resultsHtml("https://c.example/empty", "https://d.example/broken", "https://a.example/review")
            val result = searchTool(results, pagesToRead = 3).execute(mapOf("query" to "coffee machine"))
            assertIs<ToolResult.Success>(result)

            val pages = result.summary.substringAfter("Text of the top results:")
            assertTrue("Page https://a.example/review" in pages, result.summary)
            // The page that only said "Loading…" and the one that errored are not in the text.
            assertFalse("c.example/empty —" in pages || "Page https://c.example" in pages)
            assertFalse("Page https://d.example" in pages)
            assertTrue(hosts.containsAll(listOf("c.example", "d.example", "a.example")))
        }
    }

    @Test
    fun `when every page fails the search still returns its results`() = runTest {
        withContext(Dispatchers.Default) {
            val result = searchTool(resultsHtml("https://d.example/one", "https://e.example/two"), pagesToRead = 3)
                .execute(mapOf("query" to "coffee machine"))
            assertIs<ToolResult.Success>(result)
            assertTrue("https://d.example/one" in result.summary)
            assertFalse("Text of the top results:" in result.summary)
        }
    }

    @Test
    fun `reading pages can be turned off`() = runTest {
        withContext(Dispatchers.Default) {
            val result = searchTool(resultsHtml("https://a.example/review"), pagesToRead = 0)
                .execute(mapOf("query" to "coffee machine"))
            assertIs<ToolResult.Success>(result)
            assertFalse("Text of the top results:" in result.summary)
            assertEquals(listOf("html.duckduckgo.com"), hosts)
        }
    }
}
