package com.llamatik.core.provenance

/**
 * Embeds a [GeneratedContentProvenance] statement into encoded content (image/video bytes).
 *
 * Implementations work fully offline and never contact any service. The writer is the extension
 * point for stronger mechanisms: a signed C2PA Content Credentials implementation can be added
 * as another [ContentProvenanceWriter] without changing callers.
 *
 * Guarantees of the built-in [DefaultContentProvenanceWriter]: the content carries an XMP packet
 * (IPTC DigitalSourceType = trainedAlgorithmicMedia) that standard tools can read. It is NOT
 * cryptographically signed and can be stripped or edited by anyone.
 */
interface ContentProvenanceWriter {
    /** Whether [mimeType] can carry provenance with this writer. */
    fun supports(mimeType: String): Boolean

    /** Returns new bytes with provenance embedded, or a failure; never mutates [content]. */
    fun addProvenance(
        content: ByteArray,
        mimeType: String,
        provenance: GeneratedContentProvenance,
    ): Result<ByteArray>
}

/** PNG, JPEG and MP4 support using XMP, and WebM using a Matroska tag. WebP is unsupported. */
object DefaultContentProvenanceWriter : ContentProvenanceWriter {
    override fun supports(mimeType: String): Boolean = when (mimeType.lowercase()) {
        ContentMimeType.PNG, ContentMimeType.JPEG, "image/jpg", ContentMimeType.MP4, ContentMimeType.WEBM -> true
        else -> false
    }

    override fun addProvenance(
        content: ByteArray,
        mimeType: String,
        provenance: GeneratedContentProvenance,
    ): Result<ByteArray> = runCatching {
        val xmp = XmpProvenance.build(provenance)
        when (mimeType.lowercase()) {
            ContentMimeType.PNG -> PngProvenance.insert(content, xmp)
            ContentMimeType.JPEG, "image/jpg" -> JpegProvenance.insert(content, xmp)
            ContentMimeType.MP4 -> Mp4Provenance.insert(content, xmp)
            ContentMimeType.WEBM -> WebmProvenance.insert(content, xmp)
            else -> throw UnsupportedOperationException("Provenance not supported for $mimeType")
        }
    }
}

/** Reads back the XMP provenance packet written by [DefaultContentProvenanceWriter], if any. */
object ContentProvenanceReader {
    fun extractXmp(content: ByteArray, mimeType: String): String? = when (mimeType.lowercase()) {
        ContentMimeType.PNG -> PngProvenance.extract(content)
        ContentMimeType.JPEG, "image/jpg" -> JpegProvenance.extract(content)
        ContentMimeType.MP4 -> Mp4Provenance.extract(content)
        ContentMimeType.WEBM -> WebmProvenance.extract(content)
        else -> null
    }

    /** True if the content carries an IPTC "AI generated" source-type statement from Llamatik. */
    fun isAiGenerated(content: ByteArray, mimeType: String): Boolean =
        extractXmp(content, mimeType)?.let(XmpProvenance::declaresAiGenerated) ?: false
}
