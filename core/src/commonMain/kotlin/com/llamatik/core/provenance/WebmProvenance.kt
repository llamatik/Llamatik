package com.llamatik.core.provenance

/**
 * Appends a Matroska/WebM `Tags` element carrying the AI-generated statement.
 *
 * WebM has no XMP box, so the same XMP packet is stored as a `SimpleTag` named `XMP`, next to a
 * plain `llamatik:ai-generated = true` tag. Browsers' MediaRecorder writes the Segment with an
 * unknown size, so the element can simply be appended after the last cluster; if the Segment has a
 * known size, that size is updated. Other tools may not display these tags the way they show XMP.
 */
internal object WebmProvenance {
    private val EBML_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
    private val SEGMENT_ID = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67)
    private val TAGS_ID = byteArrayOf(0x12, 0x54, 0xC3.toByte(), 0x67)
    private val TAG_ID = byteArrayOf(0x73, 0x73)
    private val TARGETS_ID = byteArrayOf(0x63, 0xC0.toByte())
    private val SIMPLE_TAG_ID = byteArrayOf(0x67, 0xC8.toByte())
    private val TAG_NAME_ID = byteArrayOf(0x45, 0xA3.toByte())
    private val TAG_STRING_ID = byteArrayOf(0x44, 0x87.toByte())
    private const val XMP_TAG = "XMP"
    private const val FLAG_TAG = "llamatik:ai-generated"

    fun insert(webm: ByteArray, xmp: String): ByteArray {
        require(webm.size >= 16 && webm.matches(0, EBML_MAGIC)) { "Not a WebM file" }
        if (extract(webm) != null) return webm // already marked: never mark twice

        val headerSize = readVint(webm, 4) ?: throw IllegalArgumentException("Malformed WebM")
        val segmentAt = 4 + headerSize.length + headerSize.value.toInt()
        require(segmentAt + 4 < webm.size && webm.matches(segmentAt, SEGMENT_ID)) { "WebM has no Segment" }
        val sizeAt = segmentAt + 4
        val segSize = readVint(webm, sizeAt) ?: throw IllegalArgumentException("Malformed WebM")

        val tags = buildTags(xmp)
        val out = ByteSink(webm.size + tags.size + 16)
        out.write(webm)
        if (!segSize.unknown) {
            val dataStart = sizeAt + segSize.length
            require(dataStart.toLong() + segSize.value == webm.size.toLong()) { "WebM Segment does not end at end of file" }
            val newSize = segSize.value + tags.size
            require(newSize < (1L shl (7 * segSize.length)) - 1) { "WebM Segment size field too small" }
            val marker = 1L shl (7 * segSize.length)
            val encoded = out.toByteArray()
            val v = newSize or marker
            for (i in 0 until segSize.length) encoded[sizeAt + i] = (v ushr (8 * (segSize.length - 1 - i))).toByte()
            val patched = ByteSink(encoded.size + tags.size)
            patched.write(encoded)
            patched.write(tags)
            return patched.toByteArray()
        }
        out.write(tags)
        return out.toByteArray()
    }

    /** The XMP packet written by [insert], or null. Looks for a Tags element ending exactly at EOF. */
    fun extract(webm: ByteArray): String? {
        if (webm.size < 24 || !webm.matches(0, EBML_MAGIC)) return null
        var pos = webm.size - 5
        while (pos >= 4) {
            if (webm.matches(pos, TAGS_ID)) {
                val size = readVint(webm, pos + 4)
                if (size != null && !size.unknown && pos + 4 + size.length + size.value == webm.size.toLong()) {
                    return findXmp(webm, pos + 4 + size.length, webm.size)
                }
            }
            pos--
        }
        return null
    }

    private fun findXmp(b: ByteArray, start: Int, end: Int): String? {
        var found: String? = null
        // Walk Tags > Tag > SimpleTag, reading name/string pairs.
        fun walk(from: Int, to: Int, depth: Int) {
            var p = from
            while (p < to && found == null) {
                val id = readId(b, p) ?: return
                val sz = readVint(b, p + id.size) ?: return
                val body = p + id.size + sz.length
                val bodyEnd = body + sz.value.toInt()
                if (sz.unknown || bodyEnd > to) return
                when {
                    id.matches(TAG_ID) && depth == 0 -> walk(body, bodyEnd, 1)
                    id.matches(SIMPLE_TAG_ID) -> {
                        var name: String? = null
                        var value: String? = null
                        var q = body
                        while (q < bodyEnd) {
                            val cid = readId(b, q) ?: break
                            val csz = readVint(b, q + cid.size) ?: break
                            val cb = q + cid.size + csz.length
                            val ce = cb + csz.value.toInt()
                            if (csz.unknown || ce > bodyEnd) break
                            if (cid.matches(TAG_NAME_ID)) name = b.copyOfRange(cb, ce).decodeToString()
                            if (cid.matches(TAG_STRING_ID)) value = b.copyOfRange(cb, ce).decodeToString()
                            q = ce
                        }
                        if (name == XMP_TAG && value != null) found = value
                    }
                }
                p = bodyEnd
            }
        }
        walk(start, end, 0)
        return found
    }

    private fun buildTags(xmp: String): ByteArray {
        fun simpleTag(name: String, value: String) = element(
            SIMPLE_TAG_ID,
            element(TAG_NAME_ID, name.encodeToByteArray()) + element(TAG_STRING_ID, value.encodeToByteArray()),
        )
        val tag = element(TAG_ID, element(TARGETS_ID, ByteArray(0)) + simpleTag(FLAG_TAG, "true") + simpleTag(XMP_TAG, xmp))
        return element(TAGS_ID, tag)
    }

    private fun element(id: ByteArray, payload: ByteArray): ByteArray = id + encodeSize(payload.size.toLong()) + payload

    private fun encodeSize(n: Long): ByteArray {
        var len = 1
        while (len < 8 && n >= (1L shl (7 * len)) - 1) len++
        val v = n or (1L shl (7 * len))
        return ByteArray(len) { (v ushr (8 * (len - 1 - it))).toByte() }
    }

    private class Vint(val length: Int, val value: Long, val unknown: Boolean)

    /** EBML variable-length integer (size field): marker bit stripped, all-ones means unknown. */
    private fun readVint(b: ByteArray, at: Int): Vint? {
        if (at >= b.size) return null
        val first = b.u8(at)
        if (first == 0) return null
        var len = 1
        while (first and (0x80 shr (len - 1)) == 0) len++
        if (len > 8 || at + len > b.size) return null
        var v = (first and ((0x80 shr (len - 1)) - 1)).toLong()
        var allOnes = v == ((0x80 shr (len - 1)) - 1).toLong()
        for (i in 1 until len) {
            val x = b.u8(at + i)
            v = (v shl 8) or x.toLong()
            if (x != 0xFF) allOnes = false
        }
        return Vint(len, v, allOnes)
    }

    /** EBML element id: marker bit kept, 1 to 4 bytes. */
    private fun readId(b: ByteArray, at: Int): ByteArray? {
        if (at >= b.size) return null
        val first = b.u8(at)
        var len = 1
        while (len <= 4 && first and (0x80 shr (len - 1)) == 0) len++
        if (len > 4 || at + len > b.size) return null
        return b.copyOfRange(at, at + len)
    }

    private fun ByteArray.matches(other: ByteArray) = contentEquals(other)
}
