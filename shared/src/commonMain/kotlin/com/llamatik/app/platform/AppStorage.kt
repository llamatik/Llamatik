package com.llamatik.app.platform

/**
 * Small cross-platform persistent file helper for app-owned data.
 *
 * This is intentionally separate from model storage (which lives under /models).
 * We use it to persist on-device RAG artifacts (vector stores) across restarts.
 */
expect object AppStorage {
    /** Write bytes to an app-private persistent location under [relativePath]. */
    suspend fun writeBytes(relativePath: String, bytes: ByteArray)

    /** Read bytes previously written under [relativePath], or null if not found. */
    suspend fun readBytes(relativePath: String): ByteArray?

    /** Whether the file exists. */
    fun exists(relativePath: String): Boolean

    /**
     * Absolute location of [relativePath], for native code that needs a real file path (llama.cpp
     * state files). Parent directories are created. On the web there are no files: the result is a
     * storage key and only meaningful to the bridge that receives it.
     */
    fun absolutePath(relativePath: String): String

    /** Delete the file if it exists. */
    fun delete(relativePath: String): Boolean
}
