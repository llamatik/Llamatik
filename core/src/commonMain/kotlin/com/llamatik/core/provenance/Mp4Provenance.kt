package com.llamatik.core.provenance

/** Appends the standard Adobe XMP `uuid` box as a top-level box of an ISO-BMFF (MP4) file. */
internal object Mp4Provenance {
    private val XMP_UUID = byteArrayOf(
        0xBE.toByte(), 0x7A, 0xCF.toByte(), 0xCB.toByte(), 0x97.toByte(), 0xA9.toByte(), 0x42, 0xE8.toByte(),
        0x9C.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xE3.toByte(), 0xAF.toByte(), 0xAC.toByte(),
    )

    fun insert(mp4: ByteArray, xmp: String): ByteArray {
        require(topLevelBoxesValid(mp4)) { "Not a well-formed MP4" }
        val payload = xmp.encodeToByteArray()
        val out = ByteSink(mp4.size + payload.size + 32)
        out.write(mp4)
        out.writeInt32(8 + 16 + payload.size)
        out.write("uuid".encodeToByteArray())
        out.write(XMP_UUID)
        out.write(payload)
        return out.toByteArray()
    }

    fun extract(mp4: ByteArray): String? {
        var pos = 0L
        while (pos + 8 <= mp4.size) {
            val size = boxSize(mp4, pos.toInt())
            if (size < 8 || pos + size > mp4.size) return null
            if (mp4.matches(pos.toInt() + 4, "uuid".encodeToByteArray()) && mp4.matches(pos.toInt() + 8, XMP_UUID)) {
                return mp4.copyOfRange(pos.toInt() + 24, (pos + size).toInt()).decodeToString()
            }
            pos += size
        }
        return null
    }

    /** Box size, resolving the 64-bit "largesize" form (size field == 1). Returns -1 if unusable. */
    private fun boxSize(mp4: ByteArray, pos: Int): Long {
        val size = mp4.i32(pos).toLong() and 0xFFFFFFFFL
        if (size != 1L) return size
        if (pos + 16 > mp4.size) return -1
        val hi = mp4.i32(pos + 8).toLong() and 0xFFFFFFFFL
        val lo = mp4.i32(pos + 12).toLong() and 0xFFFFFFFFL
        return (hi shl 32) or lo
    }

    /** Appending is only safe if boxes tile the file exactly and none extends "to EOF". */
    private fun topLevelBoxesValid(mp4: ByteArray): Boolean {
        if (mp4.size < 16 || !mp4.matches(4, "ftyp".encodeToByteArray())) return false
        var pos = 0L
        while (pos + 8 <= mp4.size) {
            val size = boxSize(mp4, pos.toInt())
            if (size < 8) return false // size 0 ("to end of file") is not handled
            pos += size
        }
        return pos == mp4.size.toLong()
    }
}
