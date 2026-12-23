@file:OptIn(ExperimentalWasmJsInterop::class)

package com.llamatik.app.platform

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

actual object AppStorage {

    private const val KEY_PREFIX = "llamatik_app_data:"

    private fun key(relativePath: String): String {
        val safe = relativePath.trimStart('/').replace("..", "_")
        return KEY_PREFIX + safe
    }

    actual suspend fun writeBytes(relativePath: String, bytes: ByteArray) {
        // NOTE: localStorage is synchronous; suspend signature is for API symmetry.
        val encoded = encode(bytes)
        localStorageSet(key(relativePath), encoded)
    }

    actual suspend fun readBytes(relativePath: String): ByteArray? {
        val v = localStorageGet(key(relativePath)) ?: return null
        return decode(v)
    }

    actual fun absolutePath(relativePath: String): String = key(relativePath)

    actual fun exists(relativePath: String): Boolean {
        return localStorageGet(key(relativePath)) != null
    }

    actual fun delete(relativePath: String): Boolean {
        return try {
            localStorageRemove(key(relativePath))
            // KV cache states live in IndexedDB (see the llama worker), under "kv:" + this key.
            if (relativePath.trimStart('/').startsWith("kv_cache/")) idbRemoveKvState(key(relativePath))
            true
        } catch (_: Throwable) {
            false
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun encode(bytes: ByteArray): String = Base64.encode(bytes)

    @OptIn(ExperimentalEncodingApi::class)
    private fun decode(base64: String): ByteArray = Base64.decode(base64)
}

// Kotlin/Wasm-safe JS interop (no `dynamic`, no `@JsNonModule`)
@JsFun(
    "(key) => { try { return globalThis.localStorage.getItem(key); } catch(e) { return null; } }"
)
private external fun localStorageGet(key: String): String?

@JsFun(
    "(key, value) => { try { globalThis.localStorage.setItem(key, value); } catch(e) {} }"
)
private external fun localStorageSet(key: String, value: String)

@JsFun(
    "(key) => { try { globalThis.localStorage.removeItem(key); } catch(e) {} }"
)
private external fun localStorageRemove(key: String)

@JsFun(
    """
    (key) => {
      try {
        const req = indexedDB.open("llamatik", 1);
        req.onsuccess = () => {
          try {
            const db = req.result;
            if (!db.objectStoreNames.contains("chunks")) return;
            const tx = db.transaction(["chunks", "meta"], "readwrite");
            tx.objectStore("chunks").delete("kv:" + key + "#0");
            tx.objectStore("meta").delete("kv:" + key);
            tx.oncomplete = () => db.close();
          } catch (e) {}
        };
      } catch (e) {}
    }
    """
)
private external fun idbRemoveKvState(key: String)
