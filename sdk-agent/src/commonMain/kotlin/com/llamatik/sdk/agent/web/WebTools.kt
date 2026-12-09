package com.llamatik.sdk.agent.web

import com.llamatik.sdk.agent.confirmation.RiskLevel
import com.llamatik.sdk.agent.permissions.KnownPermissions
import com.llamatik.sdk.agent.registry.ToolRegistry
import com.llamatik.sdk.agent.tools.SupportedPlatform
import com.llamatik.sdk.agent.tools.ToolAvailability
import com.llamatik.sdk.agent.tools.ToolCapability
import com.llamatik.sdk.agent.tools.ToolCategory
import com.llamatik.sdk.agent.tools.ToolDefinition
import com.llamatik.sdk.agent.tools.ToolMetadata
import com.llamatik.sdk.agent.tools.ToolParameter
import com.llamatik.sdk.agent.tools.ToolResult
import com.llamatik.sdk.agent.tools.ToolSchema
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException

/** Ids of the tools whose output the model must read before it can answer. */
object WebToolIds {
    const val SEARCH = "web.search"
    const val FETCH = "web.fetch"
    val all = setOf(SEARCH, FETCH)
}

private const val RESULT_LIMIT = 5
private const val PAGE_MAX_CHARS = 4_000

/** Shared metadata and the opt-in availability rule of the web tools. */
abstract class WebTool internal constructor(private val settings: WebSearchSettings) : ToolDefinition {
    override val metadata = ToolMetadata(
        category = ToolCategory.NETWORK,
        capabilities = setOf(ToolCapability.NETWORK_READ),
        supportedPlatforms = setOf(SupportedPlatform.ALL),
        requiresConfirmation = false,
        riskLevel = RiskLevel.LOW.name,
    )
    override val requiredPermissions = setOf(KnownPermissions.NETWORK)

    /** Offered to the model only after the user opted in under Settings. */
    override val availability: ToolAvailability
        get() = if (settings.enabled) ToolAvailability.Available
        else ToolAvailability.unavailable("Web search is turned off in Settings")
}

/** `web.search`: asks the user's chosen search engine and returns titles, links and snippets. */
class WebSearchTool(
    private val settings: WebSearchSettings,
    private val gate: WebAccessGate,
    private val client: HttpClient,
) : WebTool(settings) {
    override val id = WebToolIds.SEARCH
    override val displayName = "Search the web"
    override val description = "Searches the internet and returns result titles, links and short snippets."
    override val schema = ToolSchema(listOf(ToolParameter("query", "string", "What to search for")))

    override suspend fun execute(arguments: Map<String, String>): ToolResult {
        val query = arguments["query"]?.trim().orEmpty()
        if (query.isEmpty()) return ToolResult.Failure("Missing search query")

        val providerId = settings.effectiveProvider
        if (!gate.allow(WebAccessRequest(destination = providerId.displayName, detail = query, isSearch = true))) {
            return ToolResult.PermissionDenied
        }
        val provider: WebSearchProvider = when (providerId) {
            WebSearchProviderId.BRAVE -> BraveSearch(client, settings.braveApiKey)
            WebSearchProviderId.DUCKDUCKGO -> DuckDuckGoSearch(client)
        }
        return try {
            val results = provider.search(query, RESULT_LIMIT)
            if (results.isEmpty()) {
                ToolResult.Success("No results found for \"$query\" on ${provider.name}.")
            } else {
                ToolResult.Success(format(query, provider.name, results))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebAccessException) {
            ToolResult.Failure(e.message ?: "Search failed")
        } catch (e: Exception) {
            ToolResult.Failure("Search failed: ${e.message ?: e::class.simpleName}")
        }
    }

    private fun format(query: String, provider: String, results: List<SearchResult>): String = buildString {
        append("Search results for \"").append(query).append("\" (").append(provider).append("):")
        results.forEachIndexed { index, result ->
            append('\n').append(index + 1).append(". ").append(result.title)
            append('\n').append("   ").append(result.url)
            if (result.snippet.isNotBlank()) append('\n').append("   ").append(result.snippet)
        }
    }
}

/** `web.fetch`: reads one public web page as plain text. */
class WebFetchTool(
    private val settings: WebSearchSettings,
    private val gate: WebAccessGate,
    client: HttpClient,
    /** Runs a search; used when asked to read a search engine's page, which has nothing readable. */
    private val searchInstead: (suspend (query: String) -> ToolResult)? = null,
) : WebTool(settings) {
    private val fetcher = WebPageFetcher(client)

    override val id = WebToolIds.FETCH
    override val displayName = "Read a web page"
    override val description = "Downloads a web page and returns its text. Use a link from web.search or one the user gave."
    override val schema = ToolSchema(listOf(ToolParameter("url", "string", "Full http(s) address of the page")))

    override suspend fun execute(arguments: Map<String, String>): ToolResult {
        val url = arguments["url"]?.trim().orEmpty()
        if (url.isEmpty()) return ToolResult.Failure("Missing url")
        // Refuse local addresses before asking the user about them.
        WebUrlGuard.problem(url)?.let { return ToolResult.Failure(it) }

        if (SearchEnginePages.isSearchEngine(url)) {
            val query = SearchEnginePages.queryOf(url)
            if (query == null || searchInstead == null) {
                return ToolResult.Failure(
                    "That is a search engine, not a page with content. Use web.search with the words to look for.",
                )
            }
            return when (val result = searchInstead.invoke(query)) {
                is ToolResult.Success -> ToolResult.Success(
                    "Search engine pages cannot be read, so \"$query\" was searched instead.\n${result.summary}",
                    result.data,
                )
                else -> result
            }
        }

        val host = runCatching { Url(url).host }.getOrDefault(url)
        if (!gate.allow(WebAccessRequest(destination = host, detail = url, isSearch = false))) {
            return ToolResult.PermissionDenied
        }
        return try {
            val page = fetcher.fetch(url, PAGE_MAX_CHARS)
            ToolResult.Success(
                buildString {
                    append("Page ").append(page.url)
                    page.title?.let { append(" — ").append(it) }
                    append(":\n").append(page.text)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebAccessException) {
            ToolResult.Failure(e.message ?: "Could not read the page")
        } catch (e: Exception) {
            ToolResult.Failure("Could not read the page: ${e.message ?: e::class.simpleName}")
        }
    }
}

/** Registers both web tools; they stay hidden from the model until the user enables web search. */
fun ToolRegistry.registerWebTools(
    settings: WebSearchSettings,
    consent: WebAccessConsent,
    client: HttpClient = webHttpClient(),
) {
    val gate = WebAccessGate(settings, consent)
    val search = WebSearchTool(settings, gate, client)
    registerTool(search)
    registerTool(WebFetchTool(settings, gate, client) { query -> search.execute(mapOf("query" to query)) })
}
