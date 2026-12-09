@file:OptIn(ExperimentalWasmJsInterop::class)

package com.llamatik.app.platform

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Web: the already-encoded image is downloaded through the browser, byte for byte, so embedded
 * provenance metadata is preserved.
 */
@OptIn(ExperimentalEncodingApi::class)
actual object ImageSaver {
    actual suspend fun saveImage(bytes: ByteArray, mimeType: String): Boolean {
        if (bytes.isEmpty()) return false
        return try {
            val ext = if (mimeType.contains("jpeg") || mimeType.contains("jpg")) "jpg" else "png"
            imageDownload(Base64.encode(bytes), mimeType, "llamatik_${bytes.contentHashCode()}.$ext")
            true
        } catch (_: Throwable) {
            false
        }
    }
}

@JsFun(
    """(b64, mime, name) => {
        const bin = atob(b64);
        const arr = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
        const url = URL.createObjectURL(new Blob([arr], { type: mime }));
        const a = document.createElement('a');
        a.href = url; a.download = name;
        document.body.appendChild(a); a.click(); a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 10000);
    }"""
)
private external fun imageDownload(base64: String, mime: String, fileName: String)
