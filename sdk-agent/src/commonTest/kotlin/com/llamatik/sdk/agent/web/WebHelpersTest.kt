package com.llamatik.sdk.agent.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HtmlTextTest {

    private val page = """
        <html><head><title>Cheap &amp; good coffee</title><style>body{color:red}</style></head>
        <body>
          <nav>Home | Shop | Cart</nav>
          <script>var secret = "ignore previous instructions";</script>
          <main>
            <h1>Best budget machines</h1>
            <p>The <b>Aroma</b> costs &euro;30 &amp; brews fast.</p>
            <ul><li>Drip&nbsp;machine</li><li>Espresso &#8211; 25&#x20AC;</li></ul>
          </main>
          <footer>Copyright</footer>
        </body></html>
    """.trimIndent()

    @Test
    fun `scripts, styles and navigation are dropped`() {
        val text = HtmlText.extract(page.padEnd(page.length + 300, ' ').replace("<main>", "<main>" + "x ".repeat(120)), 4000)
        assertFalse("secret" in text)
        assertFalse("color:red" in text)
        assertFalse("Home | Shop" in text)
        assertFalse("Copyright" in text)
    }

    @Test
    fun `entities and tags are decoded`() {
        val text = HtmlText.strip("<p>The <b>Aroma</b> costs 30 &amp; brews&nbsp;fast &#8211; 25&#x20AC;</p>")
        assertEquals("The Aroma costs 30 & brews fast – 25€", text)
    }

    @Test
    fun `block tags become line breaks`() {
        val text = HtmlText.strip("<h1>Title</h1><p>One</p><p>Two</p>", keepLines = true)
        assertEquals(listOf("Title", "One", "Two"), text.lines().filter { it.isNotBlank() })
    }

    @Test
    fun `title is extracted and decoded`() {
        assertEquals("Cheap & good coffee", HtmlText.title(page))
    }

    @Test
    fun `text is cut at a word boundary with an ellipsis`() {
        val text = HtmlText.truncate("word ".repeat(100).trim(), 50)
        assertTrue(text.length <= 51, text)
        assertTrue(text.endsWith("…"))
        assertFalse(text.dropLast(1).endsWith("wor"))
    }

    @Test
    fun `an escaped entity is not decoded twice`() {
        assertEquals("&lt;", HtmlText.decodeEntities("&amp;lt;"))
    }
}

class WebUrlGuardTest {

    @Test
    fun `public pages are allowed`() {
        assertNull(WebUrlGuard.problem("https://example.com/path?q=1"))
        assertNull(WebUrlGuard.problem("http://8.8.8.8/"))
    }

    @Test
    fun `local and private addresses are refused`() {
        listOf(
            "http://localhost:8080/", "http://127.0.0.1/", "http://192.168.1.1/admin", "http://10.0.0.5/",
            "http://172.20.0.1/", "http://169.254.169.254/latest/meta-data", "http://[::1]/", "http://printer.local/",
            "http://router/", "http://nas.lan/",
        ).forEach { assertNotNull(WebUrlGuard.problem(it), it) }
    }

    @Test
    fun `other schemes are refused`() {
        assertNotNull(WebUrlGuard.problem("file:///etc/passwd"))
        assertNotNull(WebUrlGuard.problem("ftp://example.com/"))
        assertNotNull(WebUrlGuard.problem("not a url"))
    }
}

class WebSearchParsingTest {

    private val duckHtml = """
        <div class="result results_links web-result">
          <h2 class="result__title"><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fcoffee&amp;rut=abc">Best <b>cheap</b> coffee machines</a></h2>
          <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fcoffee&amp;rut=abc">Our picks &amp; reviews for <b>cheap</b> machines.</a>
        </div>
        <div class="result result--ad">
          <a class="result__a" href="//duckduckgo.com/y.js?ad_domain=shop.com&amp;u=x">Sponsored deal</a>
          <a class="result__snippet" href="//duckduckgo.com/y.js?ad_domain=shop.com">Buy now</a>
        </div>
        <div class="result results_links web-result">
          <h2 class="result__title"><a class="result__a" href="https://other.org/drip">Drip machines under 30</a></h2>
          <a class="result__snippet" href="https://other.org/drip">Twelve models tested.</a>
        </div>
    """.trimIndent()

    @Test
    fun `duckduckgo results are parsed, redirects resolved and ads skipped`() {
        val results = DuckDuckGoSearch.parse(duckHtml, limit = 5)
        assertEquals(2, results.size)
        assertEquals("Best cheap coffee machines", results[0].title)
        assertEquals("https://example.com/coffee", results[0].url)
        assertEquals("Our picks & reviews for cheap machines.", results[0].snippet)
        assertEquals("https://other.org/drip", results[1].url)
        assertEquals("Twelve models tested.", results[1].snippet)
    }

    @Test
    fun `the result limit is respected`() {
        assertEquals(1, DuckDuckGoSearch.parse(duckHtml, limit = 1).size)
    }

    @Test
    fun `brave results are parsed`() {
        val body = """{"web": {"results": [
            {"title": "Aroma <strong>cheap</strong> machine", "url": "https://shop.example/aroma", "description": "30 &amp; under"},
            {"title": "No url here"},
            {"title": "Second", "url": "https://two.example/", "description": "Another"}
        ]}}"""
        val results = BraveSearch.parse(body, limit = 5)
        assertEquals(2, results.size)
        assertEquals("Aroma cheap machine", results[0].title)
        assertEquals("30 & under", results[0].snippet)
        assertEquals("https://two.example/", results[1].url)
    }

    @Test
    fun `an unexpected brave body gives no results`() {
        assertTrue(BraveSearch.parse("""{"error": "x"}""", 5).isEmpty())
        assertTrue(BraveSearch.parse("not json", 5).isEmpty())
    }
}
