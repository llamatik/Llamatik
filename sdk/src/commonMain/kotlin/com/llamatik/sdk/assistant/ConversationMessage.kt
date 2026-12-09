package com.llamatik.sdk.assistant

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.EncodedGeneratedContent
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import com.llamatik.core.provenance.GeneratedContentType
import com.llamatik.core.provenance.TextProvenance
import kotlin.time.Clock

data class ConversationMessage(
    val text: String,
    val author: Author,
    val imagePng: ByteArray? = null,
    val imageFileName: String? = null,
    val imageRgba: ByteArray? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
) {
    val isFromMe: Boolean get() = author == Author.ME
    val hasImage: Boolean get() = imagePng != null || imageRgba != null

    enum class Author { ME, BOT }

    /**
     * The text to put on the clipboard or in a share sheet. Assistant text carries an
     * "AI generated" disclosure line; the user's own text is returned unchanged. Use this instead
     * of [text] whenever the content leaves your app.
     */
    fun textForExport(label: String = TextProvenance.DEFAULT_LABEL): String =
        if (isFromMe) text else GeneratedContentExporter.markTextForSharing(text, label)

    /**
     * Encodes this message's generated image as a PNG that carries AI-generated provenance
     * metadata. Use this instead of [imageRgba] / [imagePng] whenever the image is saved or shared.
     * Pass [visibleLabel] (for example `VisibleLabel.DEFAULT_TEXT`) to also draw a visible label.
     * Returns null if the message has no image. A provenance failure never fails the export:
     * check [EncodedGeneratedContent.provenanceApplied].
     */
    fun imageForExport(modelName: String? = null, visibleLabel: String? = null): EncodedGeneratedContent? {
        val provenance = GeneratedContentProvenance(
            contentType = GeneratedContentType.IMAGE,
            engine = "stable-diffusion.cpp",
            modelName = modelName,
            generatedAt = Clock.System.now().toString(),
        )
        val rgba = imageRgba
        val png = imagePng
        return when {
            rgba != null && imageWidth != null && imageHeight != null ->
                GeneratedContentExporter.encodePng(rgba, imageWidth, imageHeight, provenance, visibleLabel = visibleLabel)
            png != null -> GeneratedContentExporter.apply(png, ContentMimeType.PNG, provenance)
            else -> null
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as ConversationMessage
        if (text != other.text) return false
        if (author != other.author) return false
        if (imagePng != null && other.imagePng != null && !imagePng.contentEquals(other.imagePng)) return false
        if (imageRgba != null && other.imageRgba != null && !imageRgba.contentEquals(other.imageRgba)) return false
        if (imageWidth != other.imageWidth) return false
        if (imageHeight != other.imageHeight) return false
        if (imageFileName != other.imageFileName) return false
        return true
    }

    override fun hashCode(): Int {
        var result = text.hashCode()
        result = 31 * result + author.hashCode()
        result = 31 * result + (imagePng?.contentHashCode() ?: 0)
        result = 31 * result + (imageFileName?.hashCode() ?: 0)
        result = 31 * result + (imageRgba?.contentHashCode() ?: 0)
        result = 31 * result + (imageWidth ?: 0)
        result = 31 * result + (imageHeight ?: 0)
        return result
    }
}
