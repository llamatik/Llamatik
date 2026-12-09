package com.llamatik.core.provenance

/** Encoded content. [provenanceError] is non-null if embedding failed (it never contains prompts). */
class EncodedGeneratedContent(
    val bytes: ByteArray,
    val mimeType: String,
    val provenanceApplied: Boolean,
    val provenanceError: Throwable? = null,
)

/**
 * Library entry point for applying provenance to Llamatik output. Provenance failures never fail
 * the export: the plain content is returned and the cause reported to the caller.
 */
object GeneratedContentExporter {
    /**
     * Encodes raw RGBA output (e.g. from StableDiffusionBridge) as a PNG carrying [provenance].
     * If [visibleLabel] is non-null, that text (see [VisibleLabel]) is also drawn on the pixels.
     */
    fun encodePng(
        rgba: ByteArray,
        width: Int,
        height: Int,
        provenance: GeneratedContentProvenance,
        writer: ContentProvenanceWriter = DefaultContentProvenanceWriter,
        visibleLabel: String? = null,
    ): EncodedGeneratedContent {
        val pixels = if (visibleLabel != null) VisibleLabel.apply(rgba, width, height, visibleLabel) else rgba
        val png = PngEncoder.encodeRgba(pixels, width, height)
        return apply(png, ContentMimeType.PNG, provenance, writer)
    }

    /**
     * Marks AI-generated text for copy, share or export by appending a disclosure line.
     * Text cannot carry XMP; see [TextProvenance].
     */
    fun markText(text: String, label: String = TextProvenance.DEFAULT_LABEL): String =
        TextProvenance.withDisclosure(text, label)

    /**
     * Like [markText] for text leaving the app through a share sheet or clipboard tool: a bare URL
     * is left untouched, because appending text would change what the link points to.
     */
    fun markTextForSharing(text: String, label: String = TextProvenance.DEFAULT_LABEL): String =
        TextProvenance.forSharing(text, label)

    /** Adds provenance to already-encoded content (PNG, JPEG, MP4 or WebM). */
    fun apply(
        encoded: ByteArray,
        mimeType: String,
        provenance: GeneratedContentProvenance,
        writer: ContentProvenanceWriter = DefaultContentProvenanceWriter,
    ): EncodedGeneratedContent {
        val result = writer.addProvenance(encoded, mimeType, provenance)
        return EncodedGeneratedContent(
            bytes = result.getOrDefault(encoded),
            mimeType = mimeType,
            provenanceApplied = result.isSuccess,
            provenanceError = result.exceptionOrNull(),
        )
    }
}
