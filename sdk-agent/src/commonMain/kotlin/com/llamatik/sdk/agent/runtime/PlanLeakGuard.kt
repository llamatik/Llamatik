package com.llamatik.sdk.agent.runtime

/**
 * Keeps a JSON execution plan out of conversational output.
 *
 * Small models often answer "Okay, here is …" and then append a fenced or bare JSON plan. The planner
 * treats such a reply as conversation, so without this guard the raw plan would be streamed to the UI.
 */
internal object PlanLeakGuard {

    /** How many characters of an unclassified `{` / ```json block are held back before it is released as text. */
    private const val HOLD_LIMIT = 200

    private val planKeys = Regex(""""(steps|tool)"\s*:""")
    private val lineLeadingBrace = Regex("""(^|\n)[ \t]*\{""")
    private const val FENCE = "```json"

    /** Result of [safeEnd]: text up to [end] may be shown; [planDetected] means the rest is a plan. */
    data class Safe(val end: Int, val planDetected: Boolean)

    /**
     * Index in [text], at or after [from], up to which the text can be shown. Anything from a possible
     * plan start (a ```json fence or a line-leading `{`) is held until it is clear whether it is a plan.
     */
    fun safeEnd(text: String, from: Int, toolIds: Set<String> = emptySet()): Safe {
        val jsonStart = holdStart(text, from)
        // A line that is a call to a tool (`web.search {query: "x"}`) is held back, or while it could still become one.
        toolCallHold(text, from, toolIds)?.let { (callStart, isCall) ->
            if (jsonStart == null || callStart <= jsonStart) return Safe(callStart, isCall)
        }
        val start = jsonStart
            ?: return Safe(text.length - fencePrefixTail(text, from), false)
        val held = text.substring(start)
        return when {
            planKeys.containsMatchIn(held) -> Safe(start, true)
            held.length > HOLD_LIMIT -> Safe(text.length, false)
            else -> Safe(start, false)
        }
    }

    /** [raw] without an embedded JSON plan (and its code fence); [raw] trimmed when it has none. */
    fun stripEmbeddedPlan(raw: String): String {
        val start = holdStart(raw, 0)
        if (start == null || !planKeys.containsMatchIn(raw.substring(start))) return raw.trim()
        val before = raw.substring(0, start)
        val tail = raw.substring(start)
        val braceAt = tail.indexOf('{')
        val block = if (braceAt >= 0) firstJsonBlock(tail.substring(braceAt)) else null
        val after = if (block == null) "" else {
            tail.substring(braceAt + block.length).trimStart().removePrefix("```").trim()
        }
        return (before.trimEnd() + "\n\n" + after).trim()
    }

    /**
     * Start of the first line, from the line containing [from], that is a call to one of [toolIds]
     * (normalised ids), and whether it already is one (false: the line is still a possible tool name).
     */
    private fun toolCallHold(text: String, from: Int, toolIds: Set<String>): Pair<Int, Boolean>? {
        if (toolIds.isEmpty()) return null
        var lineStart = if (from <= 0) 0 else text.lastIndexOf('\n', from - 1) + 1
        while (lineStart <= text.length) {
            val newline = text.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) text.length else newline
            val line = text.substring(lineStart, lineEnd)
            val body = line.dropWhile { it == ' ' || it == '\t' || it == '`' }
            val head = body.takeWhile { it.isLetterOrDigit() || it == '.' || it == '_' }
            if (head.isNotEmpty() && head.first().isLetter()) {
                val name = ToolCallText.normalise(head)
                val rest = body.substring(head.length)
                val delimiter = rest.trimStart().firstOrNull()
                val lastLine = lineEnd >= text.length
                when {
                    name in toolIds && delimiter != null && delimiter in "({:" -> return lineStart to true
                    lastLine && rest.isBlank() && toolIds.any { it.startsWith(name) } -> return lineStart to false
                }
            }
            if (lineEnd >= text.length) break
            lineStart = lineEnd + 1
        }
        return null
    }

    private fun holdStart(text: String, from: Int): Int? {
        val fence = text.indexOf(FENCE, from, ignoreCase = true).takeIf { it >= 0 }
        val brace = lineLeadingBrace.find(text, from)?.let { it.range.last }
        return listOfNotNull(fence, brace).minOrNull()
    }

    /** Length of a trailing partial "```json" that must not be shown yet. */
    private fun fencePrefixTail(text: String, from: Int): Int {
        for (n in minOf(FENCE.length - 1, text.length - from) downTo 1) {
            if (text.regionMatches(text.length - n, FENCE, 0, n, ignoreCase = true)) return n
        }
        return 0
    }

    private fun firstJsonBlock(text: String): String? {
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return text.substring(0, i + 1) }
            }
        }
        return null
    }
}
