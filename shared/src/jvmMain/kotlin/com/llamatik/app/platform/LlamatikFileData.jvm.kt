package com.llamatik.app.platform

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.Base64
import kotlin.io.path.appendBytes
import kotlin.io.path.bufferedReader
import kotlin.io.path.createTempFile
import kotlin.io.path.outputStream
import kotlin.io.path.pathString
import kotlin.io.path.writeBytes

actual suspend fun ByteReadChannel.writeToFile(fileName: String) {
    // Creates a temporary .gguf file in the default temp directory
    val file = createTempFile(
        prefix = fileName,
        suffix = ".gguf"
    )
    val bytes = this.readRemaining().readBytes()
    file.writeBytes(bytes)
}

actual suspend fun ByteArray.writeToFile(fileName: String) {
    val file = createTempFile(
        prefix = fileName,
        suffix = ".gguf"
    )
    file.writeBytes(this)
}

actual suspend fun ByteArray.addBytesToFile(fileName: String) {
    val file = createTempFile(
        prefix = fileName,
        suffix = ".gguf"
    )
    file.writeBytes(this)
}

@Suppress(names = ["EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING"])
actual class LlamatikTempFile actual constructor(fileName: String) {

    private val file = createTempFile(
        prefix = fileName,
        suffix = ".gguf"
    )

    private val base64file = createTempFile(
        prefix = fileName,
        suffix = ".txt"
    )

    private val base64fileStream = base64file.outputStream()
    private val base64Encoder = Base64.getEncoder().wrap(base64fileStream)

    actual fun readBytes(): ByteArray {
        RandomAccessFile(file.pathString, "r").use { raf ->
            val channel: FileChannel = raf.channel
            val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
            val byteArray = ByteArray(buffer.remaining())
            buffer.get(byteArray)
            return byteArray
        }
    }

    actual fun appendBytes(bytes: ByteArray) {
        file.appendBytes(bytes)
    }

    actual fun getBase64String(): String {
        val outputStream = ByteArrayOutputStream()
        encodeFileToBase64(outputStream)
        return outputStream.toString(Charsets.UTF_8.name())
    }

    private fun encodeFileToBase64(output: OutputStream) {
        val buffer = ByteArray(4096) // 4 KB buffer
        val encoder = Base64.getEncoder().wrap(output)

        FileInputStream(base64file.pathString).use { inputStream ->
            var bytesRead: Int
            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                encoder.write(buffer, 0, bytesRead)
            }
        }
        encoder.close() // Ensure proper completion of Base64 encoding
    }

    actual fun appendBytesBase64(bytes: ByteArray) {
        base64Encoder.write(bytes)
    }

    actual fun close() {
        base64Encoder.close()
    }

    actual fun readBase64String(): String {
        val sb = StringBuilder()
        base64file.bufferedReader().use { reader ->
            reader.forEachLine { line ->
                sb.append(line)
            }
        }
        return sb.toString()
    }

    actual fun absolutePath(): String = file.toString()

    actual fun delete(path: String): Boolean {
        return try {
            val file = java.io.File(path)
            if (file.exists()) {
                file.delete()
            } else {
                true // treat "already gone" as success
            }
        } catch (_: Throwable) {
            false
        }
    }
}

private const val MIN_VALID_MODEL_SIZE = 1024L * 1024L // 1 MB

// Returns true if the file starts with a known model magic: GGUF, legacy GGML-family
// (Whisper .bin files are "ggml" = bytes "lmgg"), or safetensors.
// Rejects HTTP error bodies (e.g. 15-byte 404 responses) and other junk.
private fun hasValidModelMagic(file: File): Boolean {
    if (file.length() < 9) return false
    val magic = ByteArray(9)
    return try {
        if (FileInputStream(file).use { fis -> fis.read(magic) } != 9) return false
        val head = String(magic, 0, 4, Charsets.ISO_8859_1)
        head in setOf("GGUF", "lmgg", "fmgg", "tjgg", "ggml", "ggmf", "ggjt") ||
            // safetensors: uint64 header-length at offset 0, then '{' at offset 8
            magic[8] == '{'.code.toByte()
    } catch (_: Exception) {
        false
    }
}

actual fun migrateModelPathIfNeeded(
    modelNameOrFileName: String,
    savedPath: String
): String {
    if (savedPath.isBlank()) return savedPath

    val saved = File(savedPath)
    if (!saved.exists()) return ""
    if (saved.length() < MIN_VALID_MODEL_SIZE) return ""

    val persistentDir = modelsDirJvm().absolutePath

    // Already in persistent models dir — trust it; skip magic check so that
    // GGML/Whisper .bin files (which lack GGUF magic) aren't rejected.
    if (saved.absolutePath.startsWith(persistentDir)) return savedPath

    // Not in persistent dir — validate magic before migrating.
    if (!hasValidModelMagic(saved)) return ""

    val dest = stableModelFileJvm(modelNameOrFileName)
    dest.parentFile?.mkdirs()

    if (dest.exists()) dest.delete()

    // Try move first
    val moved = saved.renameTo(dest)
    if (moved) {
        File(dest.absolutePath + ".part").delete()
        return dest.absolutePath
    }

    // Fallback: copy + delete
    return try {
        FileInputStream(saved).use { input ->
            FileOutputStream(dest, false).use { output ->
                input.copyTo(output)
                output.flush()
                output.fd.sync()
            }
        }
        saved.delete()
        File(dest.absolutePath + ".part").delete()
        dest.absolutePath
    } catch (_: Throwable) {
        savedPath
    }
}

private fun modelsDirJvm(): File {
    // Stable per-user location
    val home = System.getProperty("user.home") ?: "."
    return File(home, ".llamatik/models").apply { mkdirs() }
}

private fun stableModelFileJvm(modelNameOrFileName: String): File {
    val safe = sanitizeFileName(modelNameOrFileName).ifBlank { "model" }
    return File(modelsDirJvm(), "$safe.gguf")
}

private fun sanitizeFileName(input: String): String {
    val cleaned = input
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .take(64)
    return when {
        cleaned.length >= 3 -> cleaned
        cleaned.isBlank() -> "tmp"
        else -> "tmp_$cleaned"
    }
}

actual object ModelStorage {
    actual val isSupported: Boolean = true

    actual fun modelsDirectory(): String? = modelsDirJvm().absolutePath

    actual fun size(path: String): Long = File(path).takeIf { it.isFile }?.length() ?: 0L

    actual fun exists(path: String): Boolean = File(path).isFile

    actual fun append(path: String, bytes: ByteArray) {
        val file = File(path)
        file.parentFile?.mkdirs()
        java.io.FileOutputStream(file, true).use { it.write(bytes) }
    }

    actual fun delete(path: String): Boolean {
        val file = File(path)
        return !file.exists() || file.delete()
    }

    actual fun deleteFolderIfEmpty(path: String) {
        val dir = File(path)
        if (dir.isDirectory && dir.list().isNullOrEmpty()) dir.delete()
    }
}
