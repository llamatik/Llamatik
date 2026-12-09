package com.llamatik.core.provenance

/**
 * Marks AI-generated text that leaves the app (copy, share, export).
 *
 * Plain text cannot carry XMP, so the marker is a short disclosure line appended to the text. It
 * is visible and easily deleted: like the XMP used for images and video, it is not tamper-evident.
 */
object TextProvenance {
    const val DEFAULT_LABEL = "AI generated"
    private const val PREFIX = "\n\n— "

    /**
     * Returns [text] followed by a disclosure line. Blank text is returned unchanged, and a text
     * that already ends with the disclosure is not marked twice.
     */
    fun withDisclosure(text: String, label: String = DEFAULT_LABEL): String {
        if (text.isBlank() || isMarked(text, label)) return text
        return text.trimEnd() + PREFIX + label
    }

    /**
     * Like [withDisclosure], but only for text that is meant to be read: code, commands, JSON/XML,
     * a bare URL and short one-line values are returned unchanged (see [looksLikeMachineText]),
     * because a footer would break them when pasted.
     */
    fun forSharing(text: String, label: String = DEFAULT_LABEL): String =
        if (looksLikeMachineText(text)) text else withDisclosure(text, label)

    /**
     * Heuristic: true if [text] is probably code or data rather than prose, so that appending a
     * line would corrupt it. It is conservative in one direction only: when unsure it says prose.
     * - a bare http(s) URL
     * - JSON, a JSON array, or XML/HTML (starts and ends with matching brackets)
     * - mostly fenced code (``` blocks make up half or more of the text)
     * - a single short line (80 characters or less) that does not end like a sentence
     */
    fun looksLikeMachineText(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (t.none { it.isWhitespace() } && (t.startsWith("http://", true) || t.startsWith("https://", true))) return true
        if ((t.startsWith("{") && t.endsWith("}")) || (t.startsWith("[") && t.endsWith("]")) ||
            (t.startsWith("<") && t.endsWith(">"))
        ) return true
        if (fencedShare(t) >= 0.5) return true
        if ('\n' !in t && t.length <= 80 && t.last() !in SENTENCE_END) return true
        return false
    }

    private const val SENTENCE_END = ".!?…。！？"

    private fun fencedShare(t: String): Double {
        var inFence = false
        var fenced = 0
        for (line in t.lines()) {
            val isFence = line.trimStart().startsWith("```")
            if (isFence) inFence = !inFence
            if (isFence || inFence) fenced += line.length + 1
        }
        return fenced.toDouble() / (t.length + 1)
    }

    /** True if [text] ends with the disclosure line added by [withDisclosure]. */
    fun isMarked(text: String, label: String = DEFAULT_LABEL): Boolean =
        text.trimEnd().endsWith(PREFIX.trimStart('\n') + label)
}
