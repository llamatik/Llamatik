package com.llamatik.core.provenance

internal object JpegProvenance {
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".encodeToByteArray()

    fun insert(jpeg: ByteArray, xmp: String): ByteArray {
        require(jpeg.size > 4 && jpeg.u8(0) == 0xFF && jpeg.u8(1) == 0xD8) { "Not a JPEG" }
        val payload = XMP_HEADER + xmp.encodeToByteArray()
        require(payload.size + 2 <= 0xFFFF) { "XMP too large for a single APP1 segment" }
        val out = ByteSink(jpeg.size + payload.size + 8)
        out.write(jpeg, 0, 2)
        out.write(0xFF); out.write(0xE1)
        out.write((payload.size + 2) ushr 8); out.write(payload.size + 2)
        out.write(payload)
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    fun extract(jpeg: ByteArray): String? {
        if (jpeg.size < 4 || jpeg.u8(0) != 0xFF || jpeg.u8(1) != 0xD8) return null
        var pos = 2
        while (pos + 4 <= jpeg.size && jpeg.u8(pos) == 0xFF) {
            val marker = jpeg.u8(pos + 1)
            if (marker == 0xDA || marker == 0xD9) return null // image data / EOI
            val len = (jpeg.u8(pos + 2) shl 8) or jpeg.u8(pos + 3)
            if (len < 2 || pos + 2 + len > jpeg.size) return null
            if (marker == 0xE1 && jpeg.matches(pos + 4, XMP_HEADER)) {
                return jpeg.copyOfRange(pos + 4 + XMP_HEADER.size, pos + 2 + len).decodeToString()
            }
            pos += 2 + len
        }
        return null
    }
}
