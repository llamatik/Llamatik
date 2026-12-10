package com.llamatik.app.platform

/**
 * Files in the app's models folder, addressed by path. Used for models made of several files, which must
 * be kept together under their original names (see `SplitGguf`) and so cannot go through the temporary
 * files used for single-file downloads.
 *
 * Not available in a browser, which keeps models by name in a key-value store.
 */
expect object ModelStorage {
    val isSupported: Boolean

    /** The folder models are kept in, created if needed; null where files are not supported. */
    fun modelsDirectory(): String?

    /** Size in bytes, 0 when the file is not there. */
    fun size(path: String): Long

    fun exists(path: String): Boolean

    /** Adds [bytes] to the end of the file, creating it and its folders when needed. */
    fun append(path: String, bytes: ByteArray)

    /** Removes the file; true when it is gone afterwards. */
    fun delete(path: String): Boolean

    /** Removes the folder when nothing is left in it. */
    fun deleteFolderIfEmpty(path: String)
}
