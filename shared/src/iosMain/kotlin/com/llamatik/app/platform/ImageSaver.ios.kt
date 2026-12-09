@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.llamatik.app.platform

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.dataWithBytes
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToURL
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHPhotoLibrary
import kotlin.coroutines.resume

actual object ImageSaver {
    actual suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean = withContext(Dispatchers.Default) {
        try {
            val ext = if (mimeType.contains("jpeg") || mimeType.contains("jpg")) "jpg" else "png"
            val ts = (NSDate().timeIntervalSince1970 * 1000).toLong()
            val url = NSURL.fileURLWithPath("${NSTemporaryDirectory()}llamatik_image_$ts.$ext")
            val data = bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) }
            // Importing from a file keeps the original bytes, including embedded metadata.
            if (!data.writeToURL(url, atomically = true)) return@withContext false
            saveToPhotosLibrary(url)
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun saveToPhotosLibrary(url: NSURL): Boolean = suspendCancellableCoroutine { cont ->
        PHPhotoLibrary.requestAuthorization { status ->
            if (status != PHAuthorizationStatusAuthorized) {
                NSFileManager.defaultManager.removeItemAtURL(url, null)
                cont.resume(false)
                return@requestAuthorization
            }
            var assetId: String? = null
            PHPhotoLibrary.sharedPhotoLibrary().performChangesAndWait({
                val req = PHAssetChangeRequest.creationRequestForAssetFromImageAtFileURL(url)
                assetId = req?.placeholderForCreatedAsset?.localIdentifier
            }, null)
            NSFileManager.defaultManager.removeItemAtURL(url, null)
            cont.resume(assetId != null)
        }
    }
}
