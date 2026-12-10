package com.llamatik.sdk.agent.web

/** Turns an HTML page into plain readable text that fits a small model's context. */
internal object HtmlText {

    private val dropBlocks = Regex(
        """<(script|style|noscript|svg|head|nav|footer|form|iframe|template)\b[^>]*>.*?</\1\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val comments = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val mainContent = Regex(
        """<(main|article)\b[^>]*>(.*?)</\1\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val title = Regex("""<title[^>]*>(.*?)</title\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val lineBreakTags = Regex(
        """</?(p|div|br|li|ul|ol|tr|h[1-6]|section|table|blockquote|pre|header|dd|dt)\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val anyTag = Regex("""<[^>]+>""")
    private val spaces = Regex("""[ \t ]+""")
    private val blankLines = Regex("""\n[ \t]*(\n[ \t]*)+""")
    private val numericEntity = Regex("""&#(x[0-9a-fA-F]+|\d+);""")

    fun title(html: String): String? =
        title.find(html)?.groupValues?.get(1)?.let { strip(it) }?.takeIf { it.isNotBlank() }

    /** Readable text of [html], at most [maxChars] long (cut at a word boundary, marked with an ellipsis). */
    fun extract(html: String, maxChars: Int): String {
        val withoutNoise = html.replace(comments, "").replace(dropBlocks, " ")
        // The main article is usually all the user cares about; fall back to the whole body.
        val body = mainContent.find(withoutNoise)?.groupValues?.get(2)?.takeIf { it.length > 200 } ?: withoutNoise
        return truncate(strip(body, keepLines = true), maxChars)
    }

    /** Plain text of a snippet or title: tags removed, entities decoded, whitespace collapsed. */
    fun strip(fragment: String, keepLines: Boolean = false): String {
        val withBreaks = if (keepLines) fragment.replace(lineBreakTags, "\n") else fragment
        val text = decodeEntities(withBreaks.replace(anyTag, ""))
        return text.replace(spaces, " ")
            .lines().joinToString("\n") { it.trim() }
            .replace(blankLines, "\n\n")
            .trim()
    }

    fun truncate(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val cut = text.take(maxChars)
        val boundary = cut.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > maxChars * 3 / 4 } ?: maxChars
        return cut.take(boundary).trimEnd() + "…"
    }

    internal fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val named = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&hellip;", "…")
        val numeric = numericEntity.replace(named) { match ->
            val raw = match.groupValues[1]
            val code = if (raw.startsWith("x", ignoreCase = true)) raw.drop(1).toIntOrNull(16) else raw.toIntOrNull()
            if (code != null && code in 1..0x10FFFF) codePointToString(code) else match.value
        }
        return numeric.replace("&amp;", "&") // last, so "&amp;lt;" is not decoded twice
    }

    private fun codePointToString(code: Int): String =
        if (code < 0x10000) {
            code.toChar().toString()
        } else {
            val v = code - 0x10000
            charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
        }
}
