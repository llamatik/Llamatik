package com.llamatik.app.platform

import com.llamatik.core.provenance.GeneratedContentProvenance

actual object VideoSaver {
    actual suspend fun saveVideo(frames: List<ByteArray>, width: Int, height: Int, fps: Int, provenance: GeneratedContentProvenance?): Boolean = false
}
