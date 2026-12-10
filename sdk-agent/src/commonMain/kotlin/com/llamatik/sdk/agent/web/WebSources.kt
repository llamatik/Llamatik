package com.llamatik.sdk.agent.web

import io.ktor.http.Url

/** A page the agent looked at, shown to the user as a source under the answer. */
data class WebSource(val title: String, val url: String) {
    /** The site name, e.g. `example.com`. */
    val host: String get() = runCatching { Url(url).host.removePrefix("www.") }.getOrDefault(url)
}

/** Reads the sources back out of what the web tools returned, and describes a step for the status line. */
object WebSources {

    // "1. Title\n   https://url\n   snippet"
    private val searchResult = Regex("""^\d+\. (.+)\n {3}(https?://\S+)""", RegexOption.MULTILINE)

    // "Page https://url — Title:" (the title is optional)
    private val fetchedPage = Regex("""^Page (https?://\S+?)(?: — (.+?))?:$""", RegexOption.MULTILINE)

    fun fromSearch(summary: String): List<WebSource> =
        searchResult.findAll(summary).map { WebSource(it.groupValues[1].trim(), it.groupValues[2]) }.toList()

    /** The page that was read; or, when a search engine page was turned into a search, its results. */
    fun fromFetch(summary: String): List<WebSource> =
        fetchedPage.find(summary)?.let { match ->
            val url = match.groupValues[1]
            val title = match.groupValues[2].ifBlank { WebSource("", url).host }
            listOf(WebSource(title, url))
        } ?: fromSearch(summary)

    /** The pages whose text a search result carries (see `WebSearchTool`), in order. */
    fun fromPages(summary: String): List<WebSource> =
        fetchedPage.findAll(summary).map { match ->
            val url = match.groupValues[1]
            WebSource(match.groupValues[2].ifBlank { WebSource("", url).host }, url)
        }.toList()

    /**
     * What to list under an answer: the pages that were actually read, or, when none was, the search
     * results the answer is based on. Duplicates are dropped.
     */
    fun toShow(searchResults: List<WebSource>, readPages: List<WebSource>): List<WebSource> =
        (readPages.ifEmpty { searchResults }).distinctBy { it.url }

    /** What the status line says while a step runs: the query for a search, the site for a page. */
    fun detail(toolId: String, arguments: Map<String, String>): String = when (toolId) {
        WebToolIds.SEARCH -> arguments["query"].orEmpty().trim()
        WebToolIds.FETCH -> arguments["url"].orEmpty().trim().takeIf { it.isNotEmpty() }
            ?.let { WebSource("", it).host }.orEmpty()
        else -> ""
    }
}
