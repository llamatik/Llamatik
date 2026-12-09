package com.llamatik.sdk.agent.web

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

internal data class FetchedPage(val url: String, val title: String?, val text: String)

/** Downloads a public web page and reduces it to the text a small model can read. */
internal class WebPageFetcher(private val client: HttpClient) {

    suspend fun fetch(url: String, maxChars: Int): FetchedPage {
        WebUrlGuard.problem(url)?.let { throw WebAccessException(it) }

        val response = client.get(url.trim()) {
            header(HttpHeaders.UserAgent, WEB_USER_AGENT)
            header(HttpHeaders.Accept, "text/html,text/plain;q=0.9,*/*;q=0.1")
        }
        // A redirect must not lead from a public address to a local one.
        WebUrlGuard.problem(response.call.request.url.toString())?.let { throw WebAccessException(it) }

        if (!response.status.isSuccess()) {
            throw WebAccessException("The page answered ${response.status.value}.")
        }
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (length != null && length > MAX_BYTES) throw WebAccessException("The page is too large to read.")

        val type = response.headers[HttpHeaders.ContentType].orEmpty().lowercase()
        val isHtml = "html" in type
        val isText = isHtml || type.startsWith("text/") || "json" in type || "xml" in type
        if (type.isNotBlank() && !isText) throw WebAccessException("That is not a text page (${type.substringBefore(';')}).")

        val body = response.bodyAsText()
        val title = if (isHtml) HtmlText.title(body) else null
        val text = if (isHtml) HtmlText.extract(body, maxChars) else HtmlText.truncate(body.trim(), maxChars)
        if (text.isBlank()) throw WebAccessException("The page has no readable text.")
        return FetchedPage(response.call.request.url.toString(), title, text)
    }

    private companion object {
        const val MAX_BYTES = 3_000_000L
    }
}
