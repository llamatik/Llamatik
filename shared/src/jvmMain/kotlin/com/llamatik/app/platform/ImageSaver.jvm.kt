package com.llamatik.app.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

actual object ImageSaver {
    actual suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val ext = if (mimeType.contains("jpeg") || mimeType.contains("jpg")) "jpg" else "png"
            val pictures = File(System.getProperty("user.home"), "Pictures")
            val dir = File(pictures, "Llamatik").apply { mkdirs() }
            File(dir, "llamatik_${System.currentTimeMillis()}.$ext").writeBytes(bytes)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
