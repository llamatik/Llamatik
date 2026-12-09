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

    /** Like [withDisclosure], but a single bare URL (no whitespace, http/https) is returned unchanged. */
    fun forSharing(text: String, label: String = DEFAULT_LABEL): String {
        val t = text.trim()
        val bareUrl = t.isNotEmpty() && t.none { it.isWhitespace() } &&
            (t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true))
        return if (bareUrl) text else withDisclosure(text, label)
    }

    /** True if [text] ends with the disclosure line added by [withDisclosure]. */
    fun isMarked(text: String, label: String = DEFAULT_LABEL): Boolean =
        text.trimEnd().endsWith(PREFIX.trimStart('\n') + label)
}
