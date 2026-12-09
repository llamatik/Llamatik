package com.llamatik.sdk.agent.web

import com.russhwolf.settings.Settings

/** Search engines the agent can use. */
enum class WebSearchProviderId(val displayName: String) {
    DUCKDUCKGO("DuckDuckGo"),
    BRAVE("Brave Search"),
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

    /** Brave needs a key; without one the search falls back to DuckDuckGo. */
    val effectiveProvider: WebSearchProviderId
        get() = if (provider == WebSearchProviderId.BRAVE && braveApiKey.isNotBlank()) {
            WebSearchProviderId.BRAVE
        } else {
            WebSearchProviderId.DUCKDUCKGO
        }

    private companion object {
        const val KEY_ENABLED = "agent.web.enabled"
        const val KEY_CONSENT = "agent.web.consent"
        const val KEY_PROVIDER = "agent.web.provider"
        const val KEY_BRAVE_KEY = "agent.web.braveKey"
    }
}

/** What the user is asked to allow: which service receives what. */
data class WebAccessRequest(
    /** Who gets the request, e.g. "DuckDuckGo" or the host of a page. */
    val destination: String,
    /** The search query or the URL, as the model asked for it. */
    val detail: String,
    val isSearch: Boolean,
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
