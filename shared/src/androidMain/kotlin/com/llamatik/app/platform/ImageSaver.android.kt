@file:Suppress("DEPRECATION")

package com.llamatik.app.platform

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

actual object ImageSaver {
    actual suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val ctx = AndroidContextHolder.appContext
            val ext = if (mimeType.contains("jpeg") || mimeType.contains("jpg")) "jpg" else "png"
            val fileName = "llamatik_${System.currentTimeMillis()}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
                values.put(MediaStore.Images.Media.IS_PENDING, 1)
                val uri = ctx.contentResolver.insert(
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
                ) ?: return@withContext false
                // Bytes are written verbatim so the embedded provenance metadata is preserved.
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: return@withContext false
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                dir.mkdirs()
                val dest = File(dir, fileName)
                dest.writeBytes(bytes)
                values.put(MediaStore.Images.Media.DATA, dest.absolutePath)
                ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
