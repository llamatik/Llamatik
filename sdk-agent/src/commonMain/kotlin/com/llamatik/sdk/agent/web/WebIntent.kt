package com.llamatik.sdk.agent.web

import com.llamatik.sdk.chat.ChatMessage

/**
 * Recognises a request that is plainly about the internet ("look for coffee machines on the internet").
 *
 * Small models often answer such a request from memory, with product links they have made up, instead
 * of choosing the search tool. When the user has turned web search on and asks for it this clearly, the
 * agent searches without leaving the decision to the model.
 *
 * It needs both a lookup verb and an internet word, so "search my notes" or "how does the web work"
 * do not match.
 */
object WebIntent {

    private val latinVerbs = listOf(
        "search", "searching", "look for", "look up", "lookup", "find", "browse", "check",
        "busca", "buscar", "busques", "buscame", "encuentra", "encontrar", "consulta", "mira",
        "cerca", "cercar", "troba", "trobar",
        "recherche", "rechercher", "cherche", "trouve", "suche", "suchen", "finde",
        "trova", "pesquisa", "pesquisar", "procura", "encontra",
        "ищи", "найди", "поищи",
    )
    private val cjkVerbs = listOf("検索", "探して", "調べて", "搜索", "查找", "搜一下", "查一下", "查询")

    private val latinTargets = listOf(
        "internet", "web", "online", "on line", "en linea", "en línea", "google", "bing", "duckduckgo",
        "en la red", "sur internet", "im internet", "im web", "na internet", "na web", "per internet",
        "интернете", "интернет", "сети",
    )
    private val cjkTargets = listOf("ネット", "インターネット", "ウェブ", "网上", "互联网", "网络", "上网")

    /** A follow-up needs at least this many characters to be taken as a new request ("thanks" is not). */
    private const val MIN_FOLLOW_UP_LENGTH = 12

    fun isWebRequest(message: String): Boolean {
        val raw = message.lowercase()
        val padded = " " + raw.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("") + " "
        // "google" is an internet word too, so it only counts as the verb when it opens the message
        // ("google coffee machines"); a mere mention ("what is google") is not a request.
        val verb = latinVerbs.any { padded.contains(" $it ") } || cjkVerbs.any { raw.contains(it) } ||
            padded.trimStart().startsWith("google ")
        val target = latinTargets.any { padded.contains(" $it ") } || cjkTargets.any { raw.contains(it) }
        return verb && target
    }

    /**
     * Like [isWebRequest], and also true for a follow-up to an answer that came from the web
     * ("now the five most expensive"). An answer from the web is recognised by its source links.
     */
    fun isWebRequest(message: String, history: List<ChatMessage>): Boolean {
        if (isWebRequest(message)) return true
        val lastAnswer = history.lastOrNull { it.role == ChatMessage.Role.Assistant }?.content ?: return false
        return message.trim().length >= MIN_FOLLOW_UP_LENGTH && lastAnswer.contains("](http")
    }
}

/** Finds links in an answer that nothing in front of the model contained. */
object LinkGrounding {

    private val link = Regex("""https?://[^\s<>"')\]]+""")

    /**
     * Links in [answer] that do not appear in [known] (the user's words, the conversation, and what the
     * web tools returned). Such links were written by the model from memory and may not exist.
     */
    fun ungrounded(answer: String, known: String): List<String> {
        val allowed = link.findAll(known).map { normalise(it.value) }.toSet()
        return link.findAll(answer).map { it.value }.distinctBy { normalise(it) }
            .filter { normalise(it) !in allowed }.toList()
    }

    private fun normalise(url: String) = url.trimEnd('.', ',', ';', ':', '/', ')', ']').lowercase()
}
