package com.llamatik.core.provenance

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Verifies output with an independent decoder (JDK ImageIO), not our own reader. */
class PngDecodeCompatTest {
    @Test
    fun imageIoDecodesPixelsAndSeesMetadata() {
        val w = 70
        val h = 50 // > 65535 bytes of raw data => several stored deflate blocks
        val rgba = ByteArray(w * h * 4) { (it * 31 + 5).toByte() }
        val prov = GeneratedContentProvenance(GeneratedContentType.IMAGE, engine = "stable-diffusion.cpp", modelName = "m")
        val out = GeneratedContentExporter.encodePng(rgba, w, h, prov)
        assertTrue(out.provenanceApplied)

        val img = ImageIO.read(ByteArrayInputStream(out.bytes))
        assertEquals(w, img.width)
        assertEquals(h, img.height)
        val argb = img.getRGB(3, 2)
        val i = (2 * w + 3) * 4
        val expected = ((rgba[i + 3].toInt() and 0xFF) shl 24) or ((rgba[i].toInt() and 0xFF) shl 16) or
            ((rgba[i + 1].toInt() and 0xFF) shl 8) or (rgba[i + 2].toInt() and 0xFF)
        assertEquals(expected, argb)

        val reader = ImageIO.getImageReadersByFormatName("png").next()
        reader.input = ImageIO.createImageInputStream(ByteArrayInputStream(out.bytes))
        val root = reader.getImageMetadata(0).getAsTree("javax_imageio_png_1.0")
        val texts = mutableListOf<Pair<String, String>>()
        fun walk(n: org.w3c.dom.Node) {
            if (n is IIOMetadataNode && (n.nodeName == "iTXtEntry" || n.nodeName == "tEXtEntry")) {
                texts += n.getAttribute("keyword") to (if (n.nodeName == "iTXtEntry") n.getAttribute("text") else n.getAttribute("value"))
            }
            var c = n.firstChild
            while (c != null) { walk(c); c = c.nextSibling }
        }
        walk(root)
        assertTrue(texts.any { it.first == "llamatik:ai-generated" && it.second == "true" })
        assertTrue(texts.any { it.first == "XML:com.adobe.xmp" && XmpProvenance.declaresAiGenerated(it.second) })
        assertNotNull(root)
    }
}
