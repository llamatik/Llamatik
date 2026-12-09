package com.llamatik.app.platform

import com.llamatik.core.provenance.GeneratedContentProvenance

expect object VideoSaver {
    suspend fun saveVideo(frames: List<ByteArray>, width: Int, height: Int, fps: Int, provenance: GeneratedContentProvenance? = null): Boolean
}
