package com.llamatik.sdk.agent.web

import com.russhwolf.settings.Settings

/** Search engines the agent can use. */
enum class WebSearchProviderId(val displayName: String) {
    DUCKDUCKGO("DuckDuckGo"),
    BRAVE("Brave Search"),

    /** The user's own SearXNG server (see [WebSearchSettings.searxngBaseUrl]). */
    SEARXNG("SearXNG"),
}

/**
 * The user's choices for the agent's web tools, kept in settings.
 *
 * - [enabled] is the opt-in: while it is false the web tools are not offered to the model at all.
 * - [consentGranted] is the "always allow" answer to the first-use prompt in the chat. Turning the
 *   feature off clears it, so enabling it again asks again.
 */
class WebSearchSettings(private val settings: Settings) {

    var enabled: Boolean
        get() = settings.getBoolean(KEY_ENABLED, false)
        set(value) {
            settings.putBoolean(KEY_ENABLED, value)
            if (!value) consentGranted = false
        }

    var consentGranted: Boolean
        get() = settings.getBoolean(KEY_CONSENT, false)
        set(value) = settings.putBoolean(KEY_CONSENT, value)

    /** The engine the user picked; [effectiveProvider] is what is actually used. */
    var provider: WebSearchProviderId
        get() = settings.getString(KEY_PROVIDER, WebSearchProviderId.DUCKDUCKGO.name)
            .let { name -> WebSearchProviderId.entries.firstOrNull { it.name == name } }
            ?: WebSearchProviderId.DUCKDUCKGO
        set(value) = settings.putString(KEY_PROVIDER, value.name)

    var braveApiKey: String
        get() = settings.getString(KEY_BRAVE_KEY, "")
        set(value) = settings.putString(KEY_BRAVE_KEY, value.trim())

    /** The address of the user's SearXNG server, as typed. */
    var searxngUrl: String
        get() = settings.getString(KEY_SEARXNG_URL, "")
        set(value) = settings.putString(KEY_SEARXNG_URL, value.trim())

    /** Whether the top results are opened after a search (see `WebSearchTool`). Those sites see this device's IP address. */
    var readResultPages: Boolean
        get() = settings.getBoolean(KEY_READ_PAGES, true)
        set(value) = settings.putBoolean(KEY_READ_PAGES, value)

    /** [searxngUrl] cleaned up for use, or null when it is empty or not an address. */
    val searxngBaseUrl: String? get() = normaliseInstanceUrl(searxngUrl)

    /** Brave needs a key and SearXNG an address; without one the search falls back to DuckDuckGo. */
    val effectiveProvider: WebSearchProviderId
        get() = when {
            provider == WebSearchProviderId.BRAVE && braveApiKey.isNotBlank() -> WebSearchProviderId.BRAVE
            provider == WebSearchProviderId.SEARXNG && searxngBaseUrl != null -> WebSearchProviderId.SEARXNG
            else -> WebSearchProviderId.DUCKDUCKGO
        }

    private companion object {
        const val KEY_ENABLED = "agent.web.enabled"
        const val KEY_CONSENT = "agent.web.consent"
        const val KEY_PROVIDER = "agent.web.provider"
        const val KEY_BRAVE_KEY = "agent.web.braveKey"
        const val KEY_SEARXNG_URL = "agent.web.searxngUrl"
        const val KEY_READ_PAGES = "agent.web.readPages"
    }
}

/** What the user is asked to allow: which service receives what. */
data class WebAccessRequest(
    /** Who gets the request, e.g. "DuckDuckGo" or the host of a page. */
    val destination: String,
    /** The search query or the URL, as the model asked for it. */
    val detail: String,
    val isSearch: Boolean,
    /** A search that will also open some of its result pages: those sites then see this device's IP address. */
    val readsPages: Boolean = false,
)

enum class WebAccessDecision { ALLOW_ALWAYS, ALLOW_ONCE, DENY }

/** Asks the user, in the chat, whether the agent may use the network. */
fun interface WebAccessConsent {
    suspend fun request(request: WebAccessRequest): WebAccessDecision
}

/** Asks for consent the first time and remembers an "always allow". */
class WebAccessGate(
    private val settings: WebSearchSettings,
    private val consent: WebAccessConsent,
) {
    suspend fun allow(request: WebAccessRequest): Boolean {
        if (settings.consentGranted) return true
        return when (consent.request(request)) {
            WebAccessDecision.ALLOW_ALWAYS -> {
                settings.consentGranted = true
                true
            }
            WebAccessDecision.ALLOW_ONCE -> true
            WebAccessDecision.DENY -> false
        }
    }
}

/**
 * A SearXNG address as typed ("192.168.1.10:8080", "http://localhost:8888/", "https://search.example/search")
 * turned into `scheme://host[:port][/path]` without a trailing slash or `/search`, or null when it is not
 * one. A missing scheme means http, which is what a server on the local network normally uses.
 *
 * Unlike the pages the agent reads, the instance may be on this device or the local network: it is the
 * user's own choice.
 */
fun normaliseInstanceUrl(input: String): String? {
    val typed = input.trim()
    if (typed.isEmpty()) return null
    val withScheme = if ("://" in typed) typed else "http://$typed"
    val url = runCatching { io.ktor.http.Url(withScheme) }.getOrNull() ?: return null
    if (url.protocol.name != "http" && url.protocol.name != "https") return null
    if (url.host.isBlank()) return null
    val port = if (url.specifiedPort != 0 && url.specifiedPort != url.protocol.defaultPort) ":${url.specifiedPort}" else ""
    val path = url.encodedPath.trimEnd('/').removeSuffix("/search").trimEnd('/')
    return "${url.protocol.name}://${url.host}$port$path"
}
