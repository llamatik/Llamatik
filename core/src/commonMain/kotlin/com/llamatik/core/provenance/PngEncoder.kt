package com.llamatik.core.provenance

/**
 * Dependency-free PNG encoder for raw RGBA8 pixels. Rows are filtered and compressed with the
 * built-in [Deflate], so it works identically on every Kotlin target without a platform zlib.
 */
object PngEncoder {
    fun encodeRgba(rgba: ByteArray, width: Int, height: Int): ByteArray {
        require(width > 0 && height > 0) { "Invalid size" }
        require(rgba.size >= width.toLong() * height * 4) { "RGBA buffer too small" }

        val raw = filterRows(rgba, width, height)

        val z = ByteSink(raw.size / 2 + 64)
        z.write(0x78); z.write(0x9C)
        z.write(Deflate.compress(raw))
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

    /**
     * Applies a PNG filter to each row (None, Sub, Up or Paeth, whichever gives the smallest sum of
     * absolute values) and prefixes the row with its filter type. Filtering makes smooth image
     * regions far more compressible; it is lossless.
     */
    private fun filterRows(rgba: ByteArray, width: Int, height: Int): ByteArray {
        val bpp = 4
        val stride = width * bpp
        val out = ByteArray((stride + 1) * height)
        val candidates = Array(4) { ByteArray(stride) }
        for (y in 0 until height) {
            val row = y * stride
            val up = row - stride
            for (x in 0 until stride) {
                val cur = rgba[row + x].toInt() and 0xFF
                val a = if (x >= bpp) rgba[row + x - bpp].toInt() and 0xFF else 0
                val b = if (y > 0) rgba[up + x].toInt() and 0xFF else 0
                val c = if (y > 0 && x >= bpp) rgba[up + x - bpp].toInt() and 0xFF else 0
                candidates[0][x] = cur.toByte()
                candidates[1][x] = (cur - a).toByte()
                candidates[2][x] = (cur - b).toByte()
                candidates[3][x] = (cur - paeth(a, b, c)).toByte()
            }
            var best = 0
            var bestCost = Long.MAX_VALUE
            for (f in 0..3) {
                var cost = 0L
                for (v in candidates[f]) { val s = v.toInt(); cost += if (s < 0) -s else s }
                if (cost < bestCost) { bestCost = cost; best = f }
            }
            val o = y * (stride + 1)
            out[o] = (if (best == 3) 4 else best).toByte()  // PNG filter type: 0 None, 1 Sub, 2 Up, 4 Paeth
            candidates[best].copyInto(out, o + 1)
        }
        return out
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = if (p > a) p - a else a - p
        val pb = if (p > b) p - b else b - p
        val pc = if (p > c) p - c else c - p
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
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
