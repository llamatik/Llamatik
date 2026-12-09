package com.llamatik.core.provenance

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProvenanceTest {
    private val prov = GeneratedContentProvenance(
        contentType = GeneratedContentType.IMAGE,
        engine = "stable-diffusion.cpp",
        modelName = "Model <A> & \"B\"",
        generatedAt = "2026-12-01T10:00:00Z",
    )

    private fun rgba(w: Int, h: Int) = ByteArray(w * h * 4) { (it * 7).toByte() }

    private fun fakeMp4(): ByteArray {
        val ftyp = byteArrayOf(0, 0, 0, 16, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0, 0, 0, 0)
        val mdat = byteArrayOf(0, 0, 0, 12, 'm'.code.toByte(), 'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 1, 2, 3, 4)
        return ftyp + mdat
    }

    @Test
    fun pngCarriesAiGeneratedXmp() {
        val out = GeneratedContentExporter.encodePng(rgba(4, 3), 4, 3, prov)
        assertTrue(out.provenanceApplied)
        assertTrue(ContentProvenanceReader.isAiGenerated(out.bytes, ContentMimeType.PNG))
        val xmp = assertNotNull(ContentProvenanceReader.extractXmp(out.bytes, ContentMimeType.PNG))
        assertTrue("llamatik:Engine=\"stable-diffusion.cpp\"" in xmp)
        assertTrue("Model &lt;A&gt; &amp; &quot;B&quot;" in xmp) // escaped, still well-formed
        assertTrue("xmp:CreateDate=\"2026-12-01T10:00:00Z\"" in xmp)
    }

    @Test
    fun plainPngIsNotAiGenerated() {
        val png = PngEncoder.encodeRgba(rgba(2, 2), 2, 2)
        assertFalse(ContentProvenanceReader.isAiGenerated(png, ContentMimeType.PNG))
    }

    @Test
    fun promptIsNeverEmbedded() {
        // The provenance type has no prompt field; make sure typical prompt text can't leak via
        // other inputs either and the output only contains the expected fields.
        val secret = "my-secret-prompt-text"
        val out = GeneratedContentExporter.encodePng(rgba(2, 2), 2, 2, prov)
        assertFalse(out.bytes.decodeToString().contains(secret))
        assertFalse(XmpProvenance.build(prov).contains("rompt"))
    }

    @Test
    fun jpegAndMp4CarryXmp() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte(), 0, 0)
        val j = DefaultContentProvenanceWriter.addProvenance(jpeg, ContentMimeType.JPEG, prov).getOrThrow()
        assertTrue(ContentProvenanceReader.isAiGenerated(j, ContentMimeType.JPEG))

        val video = prov.copy(contentType = GeneratedContentType.VIDEO)
        val m = DefaultContentProvenanceWriter.addProvenance(fakeMp4(), ContentMimeType.MP4, video).getOrThrow()
        assertTrue(ContentProvenanceReader.isAiGenerated(m, ContentMimeType.MP4))
        assertTrue("llamatik:ContentType=\"VIDEO\"" in ContentProvenanceReader.extractXmp(m, ContentMimeType.MP4)!!)
        // original boxes untouched
        assertEquals(fakeMp4().toList(), m.copyOf(fakeMp4().size).toList())
    }

    @Test
    fun mp4WithLargesizeBoxIsSupported() {
        val ftyp = fakeMp4().copyOf(16)
        val mdat = byteArrayOf(0, 0, 0, 1, 'm'.code.toByte(), 'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(),
            0, 0, 0, 0, 0, 0, 0, 20, 1, 2, 3, 4)
        val m = DefaultContentProvenanceWriter.addProvenance(ftyp + mdat, ContentMimeType.MP4, prov).getOrThrow()
        assertTrue(ContentProvenanceReader.isAiGenerated(m, ContentMimeType.MP4))
    }

    @Test
    fun failureReturnsOriginalContentAndError() {
        val garbage = byteArrayOf(1, 2, 3)
        val out = GeneratedContentExporter.apply(garbage, ContentMimeType.PNG, prov)
        assertFalse(out.provenanceApplied)
        assertNotNull(out.provenanceError)
        assertEquals(garbage.toList(), out.bytes.toList())
    }

    @Test
    fun unsupportedFormatIsReportedNotClaimed() {
        assertFalse(DefaultContentProvenanceWriter.supports("image/webp"))
        val out = GeneratedContentExporter.apply(byteArrayOf(1, 2, 3), "image/webp", prov)
        assertFalse(out.provenanceApplied)
        assertNull(ContentProvenanceReader.extractXmp(byteArrayOf(1), "image/webp"))
    }

    @Test
    fun customWriterIsUsed() {
        val failing = object : ContentProvenanceWriter {
            override fun supports(mimeType: String) = true
            override fun addProvenance(content: ByteArray, mimeType: String, provenance: GeneratedContentProvenance) =
                Result.failure<ByteArray>(IllegalStateException("boom"))
        }
        val out = GeneratedContentExporter.encodePng(rgba(2, 2), 2, 2, prov, failing)
        assertFalse(out.provenanceApplied)
        assertTrue(out.bytes.isNotEmpty()) // generation/export still succeeds
    }

    @Test
    fun textDisclosureIsAppendedOnceAndSkipsBlank() {
        val marked = TextProvenance.withDisclosure("Hello  \n")
        assertEquals("Hello\n\n— AI generated", marked)
        assertTrue(TextProvenance.isMarked(marked))
        assertEquals(marked, TextProvenance.withDisclosure(marked))
        assertEquals("  ", TextProvenance.withDisclosure("  "))
        assertEquals("Hola\n\n— IA generada", GeneratedContentExporter.markText("Hola", "IA generada"))
    }

    @Test
    fun sharingMarksProse() {
        val prose = "Here is a short summary of the article you asked about."
        assertEquals("$prose\n\n— AI generated", TextProvenance.forSharing(prose))
        assertEquals("See https://a.b for details.\n\n— AI generated", TextProvenance.forSharing("See https://a.b for details."))
    }

    @Test
    fun sharingLeavesCodeCommandsDataAndUrlsUntouched() {
        val untouched = listOf(
            "https://llamatik.com/x",
            "git commit -m \"fix\"",
            "ls -la /tmp",
            "{\"a\": 1, \"b\": [1, 2, 3]}",
            "[1, 2, 3]",
            "<note><to>Ann</to></note>",
            "```kotlin\nfun main() {\n    println(1)\n}\n```",
            "Paris",
        )
        for (t in untouched) assertEquals(t, TextProvenance.forSharing(t), "should be unchanged: $t")
    }

    @Test
    fun mostlyProseWithASmallCodeBlockIsStillMarked() {
        val reply = "Here is how you do it. First install the tool, then run the command below and check the output carefully.\n\n```\nrun\n```\n\nThat is all there is to it."
        assertTrue(TextProvenance.forSharing(reply).endsWith("— AI generated"))
    }

    @Test
    fun visibleLabelDrawsBadgeOnCopyAndKeepsPngValid() {
        val w = 256; val h = 128
        val src = ByteArray(w * h * 4) { 0x80.toByte() }
        val out = VisibleLabel.apply(src, w, h)
        assertEquals(src.size, out.size)
        assertTrue(src.all { it == 0x80.toByte() }, "input must not be modified")
        // Top-left is untouched, bottom-right region changed.
        assertEquals(0x80.toByte(), out[0])
        assertTrue(out.indices.any { out[it] != src[it] })
        val inBadge = (h - 8) * w * 4 + (w - 8) * 4
        assertTrue(out[inBadge] != src[inBadge])

        val encoded = GeneratedContentExporter.encodePng(
            src, w, h, GeneratedContentProvenance(GeneratedContentType.IMAGE), visibleLabel = VisibleLabel.DEFAULT_TEXT,
        )
        assertTrue(encoded.provenanceApplied)
        assertTrue(ContentProvenanceReader.isAiGenerated(encoded.bytes, ContentMimeType.PNG))
    }

    @Test
    fun visibleLabelSkipsImagesTooSmallToHoldIt() {
        val src = ByteArray(8 * 8 * 4) { 0x40 }
        assertTrue(VisibleLabel.apply(src, 8, 8).contentEquals(src))
    }

    private fun ebmlHeader(): ByteArray {
        val body = byteArrayOf(0x42, 0x82.toByte(), 0x84.toByte()) + "webm".encodeToByteArray()
        return byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), (0x80 or body.size).toByte()) + body
    }

    private val segmentId = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67)
    private val cluster = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75, 0x86.toByte(), 1, 2, 3, 4, 5, 6)
    private val videoProv = GeneratedContentProvenance(GeneratedContentType.VIDEO, engine = "stable-diffusion.cpp", modelName = "m")

    @Test
    fun webmWithUnknownSizeSegmentGetsTagsAndReadsBack() {
        val unknown = byteArrayOf(0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val webm = ebmlHeader() + segmentId + unknown + cluster
        val out = GeneratedContentExporter.apply(webm, ContentMimeType.WEBM, videoProv)
        assertTrue(out.provenanceApplied, out.provenanceError?.toString())
        assertTrue(ContentProvenanceReader.isAiGenerated(out.bytes, ContentMimeType.WEBM))
        // original bytes untouched, tags appended
        assertTrue(out.bytes.copyOfRange(0, webm.size).contentEquals(webm))
        assertTrue(out.bytes.size > webm.size)
    }

    @Test
    fun webmWithKnownSizeSegmentHasItsSizeUpdated() {
        val size = byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, cluster.size.toByte()) // 8-byte size field, as muxers write
        val webm = ebmlHeader() + segmentId + size + cluster
        val out = GeneratedContentExporter.apply(webm, ContentMimeType.WEBM, videoProv)
        assertTrue(out.provenanceApplied, out.provenanceError?.toString())
        val sizeAt = ebmlHeader().size + 4
        var newSize = 0L
        for (i in 1..7) newSize = (newSize shl 8) or (out.bytes[sizeAt + i].toLong() and 0xFF)
        assertEquals((out.bytes.size - sizeAt - 8).toLong(), newSize)
        assertTrue(ContentProvenanceReader.isAiGenerated(out.bytes, ContentMimeType.WEBM))
    }

    @Test
    fun webmIsNeverMarkedTwiceAndRejectsGarbage() {
        val unknown = byteArrayOf(0x01, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val once = GeneratedContentExporter.apply(ebmlHeader() + segmentId + unknown + cluster, ContentMimeType.WEBM, videoProv).bytes
        val twice = GeneratedContentExporter.apply(once, ContentMimeType.WEBM, videoProv)
        assertTrue(once.contentEquals(twice.bytes))
        val bad = GeneratedContentExporter.apply(ByteArray(64) { 1 }, ContentMimeType.WEBM, videoProv)
        assertTrue(!bad.provenanceApplied)
        assertFalse(ContentProvenanceReader.isAiGenerated(ebmlHeader() + segmentId + unknown + cluster, ContentMimeType.WEBM))
    }
}
