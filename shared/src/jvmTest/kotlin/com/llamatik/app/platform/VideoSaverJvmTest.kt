package com.llamatik.app.platform

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.ContentProvenanceReader
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import com.llamatik.core.provenance.GeneratedContentType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoSaverJvmTest {
    @Test
    fun encodesPlayableMp4AndKeepsProvenance() {
        val w = 64
        val h = 64
        val frames = (0 until 6).map { i -> ByteArray(w * h * 4) { k -> if (k % 4 == 3) -1 else (i * 40 + k).toByte() } }
        val file = File.createTempFile("llamatik_test", ".mp4")
        try {
            VideoSaver.encodeToMp4(file, frames, w, h, 8)
            val raw = file.readBytes()
            assertEquals("ftyp", raw.copyOfRange(4, 8).decodeToString())
            val result = GeneratedContentExporter.apply(
                raw, ContentMimeType.MP4,
                GeneratedContentProvenance(GeneratedContentType.VIDEO, engine = "stable-diffusion.cpp"),
            )
            assertTrue(result.provenanceApplied, "provenance failed: ${result.provenanceError}")
            assertTrue(ContentProvenanceReader.isAiGenerated(result.bytes, ContentMimeType.MP4))
            file.writeBytes(result.bytes)
            println("MP4_TEST_FILE=${file.absolutePath}")
        } finally {
            if (System.getenv("KEEP_TEST_MP4") == null) file.delete()
        }
    }
}
