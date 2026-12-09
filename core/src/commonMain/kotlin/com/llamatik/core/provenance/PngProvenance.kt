package com.llamatik.core.provenance

internal object PngProvenance {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val XMP_KEYWORD = "XML:com.adobe.xmp"
    private const val TEXT_KEYWORD = "llamatik:ai-generated"

    fun insert(png: ByteArray, xmp: String): ByteArray {
        require(png.size >= 33 && png.matches(0, SIGNATURE)) { "Not a PNG" }
        // IHDR is always the first chunk: 4 len + 4 type + data + 4 crc.
        require(png.matches(12, "IHDR".encodeToByteArray())) { "Malformed PNG" }
        val afterIhdr = 8 + 12 + png.i32(8)
        require(afterIhdr in 33..png.size) { "Malformed PNG" }

        val out = ByteSink(png.size + xmp.length + 128)
        out.write(png, 0, afterIhdr)
        val itxt = ByteSink().apply {
            write(XMP_KEYWORD.encodeToByteArray()); write(0)
            write(0); write(0) // uncompressed, method 0
            write(0); write(0) // empty language tag, empty translated keyword
            write(xmp.encodeToByteArray())
        }
        chunk(out, "iTXt", itxt.toByteArray())
        chunk(out, "tEXt", (TEXT_KEYWORD + "\u0000true").encodeToByteArray())
        out.write(png, afterIhdr, png.size - afterIhdr)
        return out.toByteArray()
    }

    fun extract(png: ByteArray): String? {
        if (!png.matches(0, SIGNATURE)) return null
        var pos = 8
        while (pos + 12 <= png.size) {
            val len = png.i32(pos)
            if (len < 0 || pos + 12 + len > png.size) return null
            if (png.matches(pos + 4, "iTXt".encodeToByteArray())) {
                val data = png.copyOfRange(pos + 8, pos + 8 + len)
                val kw = XMP_KEYWORD.encodeToByteArray()
                if (data.matches(0, kw) && data.size > kw.size + 5) {
                    return data.copyOfRange(kw.size + 5, data.size).decodeToString()
                }
            }
            pos += 12 + len
        }
        return null
    }

    fun chunk(out: ByteSink, type: String, data: ByteArray) {
        out.writeInt32(data.size)
        val typed = type.encodeToByteArray() + data
        out.write(typed)
        out.writeInt32(Crc32.of(typed))
    }
}

internal object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(data: ByteArray): Int {
        var c = -1
        for (b in data) c = table[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
        return c.inv()
    }
}
