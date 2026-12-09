package com.llamatik.core.provenance

internal object XmpProvenance {
    const val NS_LLAMATIK = "https://llamatik.com/ns/provenance/1.0/"
    const val DIGITAL_SOURCE_AI = "http://cv.iptc.org/newscodes/digitalsourcetype/trainedAlgorithmicMedia"

    fun build(p: GeneratedContentProvenance): String {
        val attrs = buildString {
            append(" Iptc4xmpExt:DigitalSourceType=\"$DIGITAL_SOURCE_AI\"")
            append(" xmp:CreatorTool=\"${esc(p.generator)}\"")
            p.generatedAt?.let { append(" xmp:CreateDate=\"${esc(it)}\"") }
            append(" llamatik:AIGenerated=\"True\"")
            append(" llamatik:ContentType=\"${p.contentType.name}\"")
            append(" llamatik:ProvenanceVersion=\"${p.version}\"")
            p.engine?.let { append(" llamatik:Engine=\"${esc(it)}\"") }
            p.modelName?.let { append(" llamatik:Model=\"${esc(it)}\"") }
        }
        return "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">" +
            "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
            "<rdf:Description rdf:about=\"\"" +
            " xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-12/\"" +
            " xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"" +
            " xmlns:llamatik=\"$NS_LLAMATIK\"$attrs/>" +
            "</rdf:RDF></x:xmpmeta>\n<?xpacket end=\"w\"?>"
    }

    fun declaresAiGenerated(xmp: String): Boolean =
        xmp.contains("DigitalSourceType=\"$DIGITAL_SOURCE_AI\"") && xmp.contains("llamatik:AIGenerated=\"True\"")

    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> if (c.code >= 0x20) append(c)
        }
    }
}

/** Minimal growable byte buffer (commonMain has no ByteArrayOutputStream). */
internal class ByteSink(initial: Int = 1024) {
    private var buf = ByteArray(initial)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
    }

    fun write(b: Int) { ensure(1); buf[size++] = b.toByte() }
    fun write(src: ByteArray, off: Int = 0, len: Int = src.size - off) {
        ensure(len); src.copyInto(buf, size, off, off + len); size += len
    }
    fun writeInt32(v: Int) { write(v ushr 24); write(v ushr 16); write(v ushr 8); write(v) }
    fun toByteArray(): ByteArray = buf.copyOf(size)
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.i32(i: Int) = (u8(i) shl 24) or (u8(i + 1) shl 16) or (u8(i + 2) shl 8) or u8(i + 3)
internal fun ByteArray.matches(at: Int, other: ByteArray): Boolean =
    at >= 0 && at + other.size <= size && other.indices.all { this[at + it] == other[it] }
