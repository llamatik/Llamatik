package com.llamatik.app.platform

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jcodec.api.awt.AWTSequenceEncoder
import java.awt.image.BufferedImage
import java.io.File

actual object VideoSaver {
    actual suspend fun saveVideo(
        frames: List<ByteArray>,
        width: Int,
        height: Int,
        fps: Int,
        provenance: GeneratedContentProvenance?,
    ): Boolean {
        if (frames.isEmpty()) return false
        return withContext(Dispatchers.IO) {
            try {
                val dir = File(File(System.getProperty("user.home"), "Movies"), "Llamatik").apply { mkdirs() }
                val out = File(dir, "llamatik_${System.currentTimeMillis()}.mp4")
                encodeToMp4(out, frames, width, height, fps.coerceAtLeast(1))
                if (provenance != null) {
                    // Best effort: if embedding fails the video is still saved unchanged.
                    val result = GeneratedContentExporter.apply(out.readBytes(), ContentMimeType.MP4, provenance)
                    if (result.provenanceApplied) out.writeBytes(result.bytes)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    internal fun encodeToMp4(output: File, frames: List<ByteArray>, width: Int, height: Int, fps: Int) {
        val encoder = AWTSequenceEncoder.createSequenceEncoder(output, fps)
        try {
            val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val row = IntArray(width * height)
            for (rgba in frames) {
                val n = minOf(row.size, rgba.size / 4)
                for (i in 0 until n) {
                    val o = i * 4
                    row[i] = ((rgba[o].toInt() and 0xFF) shl 16) or
                        ((rgba[o + 1].toInt() and 0xFF) shl 8) or (rgba[o + 2].toInt() and 0xFF)
                }
                img.setRGB(0, 0, width, height, row, 0, width)
                encoder.encodeImage(img)
            }
        } finally {
            encoder.finish()
        }
    }
}
