package com.llamatik.app.platform

/** A browser keeps models by name in a key-value store, not as files in a folder. */
actual object ModelStorage {
    actual val isSupported: Boolean = false

    actual fun modelsDirectory(): String? = null

    actual fun size(path: String): Long = 0L

    actual fun exists(path: String): Boolean = false

    actual fun append(path: String, bytes: ByteArray) {
        throw UnsupportedOperationException("Files are not available in a browser")
    }

    actual fun delete(path: String): Boolean = true

    actual fun deleteFolderIfEmpty(path: String) = Unit
}
