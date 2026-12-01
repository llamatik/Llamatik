package com.llamatik.core.provenance

/**
 * Dependency-free PNG encoder for raw RGBA8 pixels. Uses uncompressed (stored) deflate blocks so
 * it works identically on every Kotlin target; files are larger than a compressed PNG.
 */
object PngEncoder {
    fun encodeRgba(rgba: ByteArray, width: Int, height: Int): ByteArray {
        require(width > 0 && height > 0) { "Invalid size" }
        require(rgba.size >= width.toLong() * height * 4) { "RGBA buffer too small" }

        val stride = width * 4
        val raw = ByteArray((stride + 1) * height)
        for (y in 0 until height) {
            // filter byte 0 (None) is already zero
            rgba.copyInto(raw, y * (stride + 1) + 1, y * stride, (y + 1) * stride)
        }

        val z = ByteSink(raw.size + raw.size / 65535 * 5 + 64)
        z.write(0x78); z.write(0x01)
        var off = 0
        do {
            val n = minOf(65535, raw.size - off)
            val last = off + n >= raw.size
            z.write(if (last) 1 else 0)
            z.write(n); z.write(n ushr 8)
            z.write(n.inv()); z.write(n.inv() ushr 8)
            z.write(raw, off, n)
            off += n
        } while (off < raw.size)
        z.writeInt32(adler32(raw))

        val out = ByteSink(z.size + 128)
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteSink(13).apply {
            writeInt32(width); writeInt32(height)
            write(8); write(6); write(0); write(0); write(0) // 8-bit RGBA, no interlace
        }
        PngProvenance.chunk(out, "IHDR", ihdr.toByteArray())
        PngProvenance.chunk(out, "IDAT", z.toByteArray())
        PngProvenance.chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun adler32(data: ByteArray): Int {
        var a = 1
        var b = 0
        for (v in data) {
            a = (a + (v.toInt() and 0xFF)) % 65521
            b = (b + a) % 65521
        }
        return (b shl 16) or a
    }
}
