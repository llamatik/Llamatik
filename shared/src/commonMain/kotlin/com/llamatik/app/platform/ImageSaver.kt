package com.llamatik.app.platform

/** Saves an already-encoded image (e.g. PNG with provenance metadata) to the user's gallery. */
expect object ImageSaver {
    /** Stores [bytes] unmodified so embedded metadata is preserved. Returns true on success. */
    suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean
}
