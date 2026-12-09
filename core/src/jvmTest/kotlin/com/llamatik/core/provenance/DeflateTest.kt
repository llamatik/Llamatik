package com.llamatik.core.provenance

import java.io.ByteArrayInputStream
import java.util.Random
import java.util.zip.Inflater
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Round-trips our compressor through the JDK's independent inflater and PNG decoder. */
class DeflateTest {
    private fun inflate(z: ByteArray, expected: Int): ByteArray {
        val inf = Inflater(true)
        inf.setInput(z)
        val out = ByteArray(expected + 16)
        var n = 0
        while (!inf.finished()) {
            val r = inf.inflate(out, n, out.size - n)
            if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break
            n += r
        }
        inf.end()
        assertEquals(expected, n)
        return out.copyOf(n)
    }

    private fun roundTrip(data: ByteArray): ByteArray {
        val z = Deflate.compress(data)
        assertContentEquals(data, inflate(z, data.size))
        return z
    }

    @Test fun singleByte() { roundTrip(byteArrayOf(42)) }

    @Test fun sameByteRepeated() {
        val z = roundTrip(ByteArray(100_000) { 7 })
        assertTrue(z.size < 1_000, "size=${z.size}")
    }

    @Test fun englishLikeText() {
        val text = ("The quick brown fox jumps over the lazy dog. ".repeat(500)).encodeToByteArray()
        val z = roundTrip(text)
        assertTrue(z.size < text.size / 10, "size=${z.size}")
    }

    @Test fun randomBytesDoNotBreakAndBarelyGrow() {
        val data = ByteArray(200_000).also { Random(1).nextBytes(it) }
        val z = roundTrip(data)
        assertTrue(z.size < data.size * 11 / 10, "size=${z.size}")
    }

    @Test fun allByteValuesAndShortInputs() {
        for (len in 1..40) roundTrip(ByteArray(len) { (it * 37).toByte() })
        roundTrip(ByteArray(256) { it.toByte() })
    }

    @Test fun skewedDistributionExercisesLengthLimiting() {
        // Fibonacci-like frequencies force very deep Huffman trees that must be length-limited.
        val out = java.io.ByteArrayOutputStream()
        var a = 1; var b = 1
        for (sym in 0 until 28) {
            repeat(minOf(a, 60_000)) { out.write(sym * 9) }
            val c = a + b; a = b; b = c
        }
        val data = out.toByteArray().also { it.shuffle(kotlin.random.Random(3)) }
        roundTrip(data)
    }

    @Test fun pngIsMuchSmallerThanStoredAndDecodesIdentically() {
        val w = 256; val h = 256
        val rgba = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            rgba[i] = x.toByte(); rgba[i + 1] = y.toByte(); rgba[i + 2] = ((x + y) / 2).toByte(); rgba[i + 3] = 0xFF.toByte()
        }
        val png = PngEncoder.encodeRgba(rgba, w, h)
        assertTrue(png.size < rgba.size / 4, "png=${png.size} raw=${rgba.size}")
        val img = ImageIO.read(ByteArrayInputStream(png))
        for ((x, y) in listOf(0 to 0, 255 to 255, 10 to 200, 128 to 3)) {
            val i = (y * w + x) * 4
            val expected = (0xFF shl 24) or ((rgba[i].toInt() and 0xFF) shl 16) or ((rgba[i + 1].toInt() and 0xFF) shl 8) or (rgba[i + 2].toInt() and 0xFF)
            assertEquals(expected, img.getRGB(x, y))
        }
    }

    @Test fun noisyImageStillDecodesExactly() {
        val w = 90; val h = 70
        val rgba = ByteArray(w * h * 4).also { Random(9).nextBytes(it) }
        val img = ImageIO.read(ByteArrayInputStream(PngEncoder.encodeRgba(rgba, w, h)))
        val raster = img.raster
        val px = IntArray(4)
        for (y in 0 until h) for (x in 0 until w) {
            raster.getPixel(x, y, px)
            val i = (y * w + x) * 4
            for (c in 0..3) assertEquals(rgba[i + c].toInt() and 0xFF, px[c], "($x,$y,c$c)")
        }
    }
}
