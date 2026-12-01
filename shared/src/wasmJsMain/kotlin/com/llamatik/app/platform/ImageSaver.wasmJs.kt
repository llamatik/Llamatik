package com.llamatik.app.platform

actual object ImageSaver {
    actual suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean = false
}
