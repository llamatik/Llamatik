package com.llamatik.sdk.assistant

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.ContentProvenanceReader
import com.llamatik.core.provenance.EncodedGeneratedContent
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import com.llamatik.core.provenance.GeneratedContentType
import com.llamatik.core.provenance.VisibleLabel
import kotlin.time.Clock

/**
 * Encodes raw RGBA output from the image model as a PNG carrying AI-generated provenance metadata
 * (and, if [visibleLabel], a visible "AI GENERATED" badge). The assistant stores this PNG, not the
 * raw pixels, so every image it hands out is already marked.
 */
internal fun encodeGeneratedImage(
    rgba: ByteArray,
    width: Int,
    height: Int,
    modelName: String?,
    visibleLabel: Boolean,
): EncodedGeneratedContent = GeneratedContentExporter.encodePng(
    rgba, width, height,
    GeneratedContentProvenance(
        contentType = GeneratedContentType.IMAGE,
        engine = "stable-diffusion.cpp",
        modelName = modelName,
        generatedAt = Clock.System.now().toString(),
    ),
    visibleLabel = if (visibleLabel) VisibleLabel.DEFAULT_TEXT else null,
)

/** True if [png] already carries Llamatik's AI-generated metadata. */
internal fun isMarkedPng(png: ByteArray): Boolean =
    ContentProvenanceReader.isAiGenerated(png, ContentMimeType.PNG)
