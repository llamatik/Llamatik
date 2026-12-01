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
    /** Encodes raw RGBA output (e.g. from StableDiffusionBridge) as a PNG carrying [provenance]. */
    fun encodePng(
        rgba: ByteArray,
        width: Int,
        height: Int,
        provenance: GeneratedContentProvenance,
        writer: ContentProvenanceWriter = DefaultContentProvenanceWriter,
    ): EncodedGeneratedContent {
        val png = PngEncoder.encodeRgba(rgba, width, height)
        return apply(png, ContentMimeType.PNG, provenance, writer)
    }

    /** Adds provenance to already-encoded content (PNG, JPEG or MP4). */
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
