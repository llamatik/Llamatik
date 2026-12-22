package com.llamatik.sdk.agent.web

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A web request failed in a way the user can be told about. */
class WebAccessException(message: String) : Exception(message)

internal data class SearchResult(val title: String, val url: String, val snippet: String)

internal interface WebSearchProvider {
    val name: String
    suspend fun search(query: String, limit: Int): List<SearchResult>
}

/** HTTP client for the web tools: bounded timeouts, redirects followed, an honest user agent. */
fun webHttpClient(): HttpClient = HttpClient {
    install(HttpTimeout) {
        requestTimeoutMillis = 20_000
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 15_000
    }
    followRedirects = true
    expectSuccess = false
}

internal const val WEB_USER_AGENT = "Mozilla/5.0 (compatible; Llamatik-Agent/1.0; +https://llamatik.com)"

/**
 * DuckDuckGo's HTML endpoint: no account or key, and it does not track searches. It is a web page
 * rather than an API, so the parsing is tolerant and a block (captcha) is reported clearly.
 */
internal class DuckDuckGoSearch(private val client: HttpClient) : WebSearchProvider {
    override val name = WebSearchProviderId.DUCKDUCKGO.displayName

    override suspend fun search(query: String, limit: Int): List<SearchResult> {
        val response = client.get("https://html.duckduckgo.com/html/") {
            parameter("q", query)
            header(HttpHeaders.UserAgent, WEB_USER_AGENT)
            header(HttpHeaders.Accept, "text/html")
        }
        if (!response.status.isSuccess()) {
            throw WebAccessException("DuckDuckGo answered ${response.status.value}. Try again later or use Brave Search in Settings.")
        }
        val html = response.bodyAsText()
        val results = parse(html, limit)
        if (results.isEmpty() && (html.contains("anomaly", ignoreCase = true) || html.contains("captcha", ignoreCase = true))) {
            throw WebAccessException("DuckDuckGo is asking for a captcha, so it cannot be searched right now. Try again later or use Brave Search in Settings.")
        }
        return results
    }

    companion object {
        private val anchor = Regex("""<a\b([^>]*)>(.*?)</a\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val hrefAttr = Regex("""href\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        private val classAttr = Regex("""class\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)

        fun parse(html: String, limit: Int): List<SearchResult> {
            val results = mutableListOf<SearchResult>()
            var pendingSnippetFor = -1
            for (match in anchor.findAll(html)) {
                val attrs = match.groupValues[1]
                val classes = classAttr.find(attrs)?.groupValues?.get(1).orEmpty()
                when {
                    "result__a" in classes -> {
                        val href = hrefAttr.find(attrs)?.groupValues?.get(1) ?: continue
                        val url = resolve(href) ?: continue
                        val title = HtmlText.strip(match.groupValues[2])
                        if (title.isBlank()) continue
                        results += SearchResult(title, url, "")
                        pendingSnippetFor = results.lastIndex
                        if (results.size >= limit) {
                            // The snippet follows its link, so read on only until it has been attached.
                            continue
                        }
                    }
                    "result__snippet" in classes && pendingSnippetFor >= 0 -> {
                        val snippet = HtmlText.strip(match.groupValues[2])
                        results[pendingSnippetFor] = results[pendingSnippetFor].copy(snippet = snippet)
                        pendingSnippetFor = -1
                        if (results.size >= limit) return results
                    }
                }
            }
            return results.take(limit)
        }

        /** Result links go through a DuckDuckGo redirect (`uddg`); ads and internal links have none. */
        private fun resolve(href: String): String? {
            val decoded = HtmlText.decodeEntities(href)
            val absolute = if (decoded.startsWith("//")) "https:$decoded" else decoded
            val url = runCatching { Url(absolute) }.getOrNull() ?: return null
            if (url.host.endsWith("duckduckgo.com")) return url.parameters["uddg"]
            return absolute
        }
    }
}

/** Brave Search API; needs the user's own subscription token. */
internal class BraveSearch(
    private val client: HttpClient,
    private val apiKey: String,
) : WebSearchProvider {
    override val name = WebSearchProviderId.BRAVE.displayName

    override suspend fun search(query: String, limit: Int): List<SearchResult> {
        val response: HttpResponse = client.get("https://api.search.brave.com/res/v1/web/search") {
            parameter("q", query)
            parameter("count", limit)
            header(HttpHeaders.Accept, "application/json")
            header("X-Subscription-Token", apiKey)
        }
        when {
            response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden ->
                throw WebAccessException("Brave Search rejected the API key. Check it in Settings.")
            response.status == HttpStatusCode.TooManyRequests ->
                throw WebAccessException("Brave Search rate limit reached. Try again in a moment.")
            !response.status.isSuccess() ->
                throw WebAccessException("Brave Search answered ${response.status.value}.")
        }
        return parse(response.bodyAsText(), limit)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parse(body: String, limit: Int): List<SearchResult> {
            val items: JsonArray = runCatching {
                json.parseToJsonElement(body).jsonObject["web"]?.jsonObject?.get("results")?.jsonArray
            }.getOrNull() ?: return emptyList()
            return items.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val url = obj.text("url") ?: return@mapNotNull null
                val title = obj.text("title")?.let { HtmlText.strip(it) }?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                SearchResult(title, url, obj.text("description")?.let { HtmlText.strip(it) }.orEmpty())
            }.take(limit)
        }

        private fun JsonObject.text(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
    }
}

/**
 * The user's own SearXNG server. SearXNG answers JSON only when the instance allows it
 * (`search: formats: [html, json]` in its `settings.yml`), so a refusal says how to enable it.
 */
internal class SearxngSearch(
    private val client: HttpClient,
    private val baseUrl: String,
) : WebSearchProvider {
    override val name = WebSearchProviderId.SEARXNG.displayName

    private val host = runCatching { Url(baseUrl).host }.getOrDefault(baseUrl)

    override suspend fun search(query: String, limit: Int): List<SearchResult> {
        val response: HttpResponse = try {
            client.get("$baseUrl/search") {
                parameter("q", query)
                parameter("format", "json")
                parameter("categories", "general")
                header(HttpHeaders.Accept, "application/json")
                header(HttpHeaders.UserAgent, WEB_USER_AGENT)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw WebAccessException("Could not reach your SearXNG server at $host: ${e.message ?: e::class.simpleName}")
        }
        when {
            response.status == HttpStatusCode.Forbidden -> throw WebAccessException(jsonHint(host))
            response.status == HttpStatusCode.TooManyRequests ->
                throw WebAccessException("The SearXNG server at $host is limiting requests. Try again in a moment.")
            !response.status.isSuccess() -> throw WebAccessException("The SearXNG server at $host answered ${response.status.value}.")
        }
        val body = response.bodyAsText()
        return parse(body, limit) ?: throw WebAccessException(jsonHint(host))
    }

    companion object {
        private fun jsonHint(host: String) =
            "The SearXNG server at $host did not answer in JSON. Allow it in the server's settings.yml: " +
                "under search, formats, add json."
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The results, or null when [body] is not SearXNG's JSON (for example an HTML page). */
        fun parse(body: String, limit: Int): List<SearchResult>? {
            val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
            val items = (root["results"] as? JsonArray) ?: return null
            return items.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val url = obj.text("url") ?: return@mapNotNull null
                val title = obj.text("title")?.let { HtmlText.strip(it) }?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                SearchResult(title, url, obj.text("content")?.let { HtmlText.strip(it) }.orEmpty())
            }.distinctBy { it.url }.take(limit)
        }

        private fun JsonObject.text(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
    }
}
