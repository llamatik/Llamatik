@file:OptIn(ExperimentalWasmJsInterop::class)

package com.llamatik.app.platform

import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.Promise

/**
 * Web: frames are drawn to a canvas and recorded with the browser's MediaRecorder, then downloaded.
 * MP4 where the browser can record it (Chrome, Safari), otherwise WebM (Firefox). Provenance is
 * embedded in both: XMP in MP4, a Matroska tag in WebM.
 */
@OptIn(ExperimentalEncodingApi::class)
actual object VideoSaver {
    actual suspend fun saveVideo(
        frames: List<ByteArray>,
        width: Int,
        height: Int,
        fps: Int,
        provenance: GeneratedContentProvenance?,
    ): Boolean {
        if (frames.isEmpty()) return false
        return try {
            val f = fps.coerceAtLeast(1)
            val mime = videoBegin(width, height, f)
            if (mime.isEmpty()) return false
            for (frame in frames) {
                videoDraw(Base64.encode(frame), width, height)
                delay(1000L / f)
            }
            var bytes = Base64.decode(videoFinish().await<JsString>().toString())
            if (bytes.isEmpty()) return false
            if (provenance != null) {
                val type = if (mime.startsWith("video/mp4")) ContentMimeType.MP4 else ContentMimeType.WEBM
                val result = GeneratedContentExporter.apply(bytes, type, provenance)
                if (result.provenanceApplied) bytes = result.bytes
            }
            val ext = if (mime.startsWith("video/mp4")) "mp4" else "webm"
            videoDownload(Base64.encode(bytes), mime.substringBefore(';'), "llamatik_${frames.hashCode()}.$ext")
            true
        } catch (_: Throwable) {
            false
        }
    }
}

@JsFun(
    """(w, h, fps) => {
        const types = ['video/mp4;codecs=avc1', 'video/mp4', 'video/webm;codecs=vp9', 'video/webm'];
        if (typeof MediaRecorder === 'undefined') return '';
        const mime = types.find(t => MediaRecorder.isTypeSupported(t));
        if (!mime) return '';
        const canvas = document.createElement('canvas');
        canvas.width = w; canvas.height = h;
        const stream = canvas.captureStream(fps);
        const rec = new MediaRecorder(stream, { mimeType: mime });
        const chunks = [];
        rec.ondataavailable = e => { if (e.data && e.data.size > 0) chunks.push(e.data); };
        globalThis.__llamatikVideo = { canvas, ctx: canvas.getContext('2d'), rec, chunks, mime };
        rec.start();
        return mime;
    }"""
)
private external fun videoBegin(width: Int, height: Int, fps: Int): String

@JsFun(
    """(b64, w, h) => {
        const v = globalThis.__llamatikVideo;
        const bin = atob(b64);
        const arr = new Uint8ClampedArray(bin.length);
        for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
        v.ctx.putImageData(new ImageData(arr, w, h), 0, 0);
    }"""
)
private external fun videoDraw(rgbaBase64: String, width: Int, height: Int)

@JsFun(
    """() => {
        const v = globalThis.__llamatikVideo;
        return new Promise((resolve, reject) => {
            v.rec.onerror = () => reject(new Error('record'));
            v.rec.onstop = async () => {
                try {
                    const buf = new Uint8Array(await new Blob(v.chunks, { type: v.mime }).arrayBuffer());
                    let s = '';
                    for (let i = 0; i < buf.length; i += 0x8000) s += String.fromCharCode.apply(null, buf.subarray(i, i + 0x8000));
                    resolve(btoa(s));
                } catch (e) { reject(e); } finally { globalThis.__llamatikVideo = null; }
            };
            v.rec.stop();
        });
    }"""
)
private external fun videoFinish(): Promise<JsString>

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
private external fun videoDownload(base64: String, mime: String, fileName: String)
