package com.llamatik.sdk

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.ContentProvenanceReader
import com.llamatik.sdk.assistant.ConversationMessage
import com.llamatik.sdk.assistant.encodeGeneratedImage
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeneratedImageProvenanceTest {
    private val w = 128
    private val h = 128
    private val rgba = ByteArray(w * h * 4) { 0x70 }

    @Test
    fun generatedImageIsAPngCarryingAiGeneratedMetadata() {
        val encoded = encodeGeneratedImage(rgba, w, h, modelName = "m", visibleLabel = false)
        assertTrue(encoded.provenanceApplied)
        assertEquals(ContentMimeType.PNG, encoded.mimeType)
        assertTrue(ContentProvenanceReader.isAiGenerated(encoded.bytes, ContentMimeType.PNG))
    }

    @Test
    fun visibleLabelChangesPixelsButNotTheMetadata() {
        val plain = encodeGeneratedImage(rgba, w, h, null, visibleLabel = false)
        val labelled = encodeGeneratedImage(rgba, w, h, null, visibleLabel = true)
        assertTrue(!plain.bytes.contentEquals(labelled.bytes))
        assertTrue(ContentProvenanceReader.isAiGenerated(labelled.bytes, ContentMimeType.PNG))
    }

    @Test
    fun exportReturnsAlreadyMarkedPngUnchanged() {
        val png = encodeGeneratedImage(rgba, w, h, null, false).bytes
        val message = ConversationMessage("", ConversationMessage.Author.BOT, imagePng = png)
        val exported = assertNotNull(message.imageForExport())
        assertContentEquals(png, exported.bytes)   // not marked a second time
    }

    @Test
    fun exportMarksRawRgbaAndUnmarkedPng() {
        val raw = ConversationMessage("", ConversationMessage.Author.BOT, imageRgba = rgba, imageWidth = w, imageHeight = h)
        assertTrue(ContentProvenanceReader.isAiGenerated(assertNotNull(raw.imageForExport()).bytes, ContentMimeType.PNG))
    }

    @Test
    fun messageWithoutImageHasNothingToExport() {
        assertNull(ConversationMessage("hi", ConversationMessage.Author.BOT).imageForExport())
    }
}
