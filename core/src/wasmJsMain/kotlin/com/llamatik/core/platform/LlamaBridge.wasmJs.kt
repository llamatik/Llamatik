@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalAtomicApi::class)

package com.llamatik.core.platform

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

actual object LlamaBridge {

    private val moduleReady = AtomicBoolean(false)
    private val modelReady = AtomicBoolean(false)
    private val initInFlight = AtomicBoolean(false)
    private val hasSession = AtomicBoolean(false)
    private val wasmScope = CoroutineScope(Dispatchers.Default)

    private var lastIdbKey: String? = null
    private var lastFsPath: String? = null

    actual fun getModelPath(modelFileName: String): String = modelFileName

    actual fun initEmbedModel(modelPath: String): Boolean = false
    actual fun embed(input: String): FloatArray = floatArrayOf()

    actual fun initGenerateModel(modelPath: String): Boolean {
        val fileName = sanitizeName(modelPath.substringAfterLast('/'))
        val idbKey = "models/$fileName"
        val fsPath = "/models/$fileName"

        // Loading a model drops its adapters, as on the other platforms. The worker may keep the same model
        // loaded, so ask it to drop them explicitly.
        val hadAdapters = loraHandles.isNotEmpty()
        loraHandles.clear()

        lastIdbKey = idbKey
        lastFsPath = fsPath
        hasSession.store(false)
        if (hadAdapters) workerRequest(idbKey = idbKey, fsPath = fsPath, type = "lora_clear")

        // Worker-only ownership for WASM generation.
        // We only remember which model to use; the worker performs the real init.
        moduleReady.store(true)
        modelReady.store(true)
        initInFlight.store(false)

        return true
    }

    actual fun generate(prompt: String): String {
        return "Web/WASM: synchronous generate() is not supported in worker-only mode. Use generateStream()."
    }

    actual fun generateContinue(prompt: String): String {
        return "Web/WASM: synchronous generateContinue() is not supported in worker-only mode. Use generateContinueStream()."
    }

    actual fun generateContinueStream(prompt: String, callback: GenStream) {
        if (!modelReady.load()) {
            callback.onError("Web/WASM: model is still loading…")
            return
        }

        val idbKey = lastIdbKey
        val fsPath = lastFsPath
        if (idbKey == null || fsPath == null) {
            callback.onError("Web/WASM: model path not set (initGenerateModel not called?)")
            return
        }

        wasmScope.launch {
            workerRequest(
                idbKey = idbKey,
                fsPath = fsPath,
                type = "generate_continue",
                prompt = prompt,
                onDelta = { callback.onDelta(it) },
                onDone = {
                    hasSession.store(true)
                    callback.onComplete()
                },
                onErr = { callback.onError(it) }
            )
        }
    }

    actual fun sessionReset(): Boolean {
        if (!modelReady.load()) return false

        val idbKey = lastIdbKey
        val fsPath = lastFsPath
        if (idbKey == null || fsPath == null) return false

        runSessionResetWorker(
            idbKey = idbKey,
            fsPath = fsPath,
            onDone = {},
            onErr = {}
        )
        hasSession.store(false)
        return true
    }

    /**
     * Saves the KV state to IndexedDB under [path], which is only a key here, not a file path.
     * The worker does the work, so the result is "queued", not "stored": it returns `false` only when
     * no model is ready. Requests are ordered, so a [generateContinueStream] issued right after
     * [sessionLoad] runs on the restored state, and a failed restore leaves an empty context.
     * Needs a `llamatik_wasm` build that exports the state functions. Older builds fail in the worker.
     */
    actual fun sessionSave(path: String): Boolean = queueStateRequest("state_save", path)

    /** See [sessionSave]. */
    actual fun sessionLoad(path: String): Boolean {
        val queued = queueStateRequest("state_load", path)
        if (queued) hasSession.store(true)
        return queued
    }

    private fun queueStateRequest(type: String, key: String): Boolean {
        if (!modelReady.load() || key.isBlank()) return false
        val (idbKey, fsPath) = modelKeys() ?: return false
        workerRequest(idbKey = idbKey, fsPath = fsPath, type = type, prompt = key)
        return true
    }

    actual fun generateWithContext(systemPrompt: String, contextBlock: String, userPrompt: String): String =
        generate("$systemPrompt\n\n$contextBlock\n\n$userPrompt")

    actual fun generateJson(prompt: String, jsonSchema: String?): String = generate(prompt)

    actual fun generateJsonWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String?
    ): String = generateWithContext(systemPrompt, contextBlock, userPrompt)

    actual fun generateStream(prompt: String, callback: GenStream) {
        if (!modelReady.load()) {
            callback.onError("Web/WASM: model is still loading…")
            return
        }

        val idbKey = lastIdbKey
        val fsPath = lastFsPath
        if (idbKey == null || fsPath == null) {
            callback.onError("Web/WASM: model path not set (initGenerateModel not called?)")
            return
        }

        // Starts from an empty context: always pass the full prompt. To reuse the KV cache across turns,
        // use generateContinueStream, which also takes the full prompt and decodes only what changed.
        wasmScope.launch {
            workerRequest(
                idbKey = idbKey,
                fsPath = fsPath,
                type = "generate",
                prompt = prompt,
                onDelta = { callback.onDelta(it) },
                onDone = {
                    hasSession.store(true)
                    callback.onComplete()
                },
                onErr = { callback.onError(it) }
            )
        }
    }

    /** Streams one reply from the worker; [type] and [extra] select what it generates (see the worker). */
    private fun streamRequest(type: String, prompt: String, extra: String, callback: GenStream) {
        if (!modelReady.load()) {
            callback.onError("Web/WASM: model is still loading…")
            return
        }
        val idbKey = lastIdbKey
        val fsPath = lastFsPath
        if (idbKey == null || fsPath == null) {
            callback.onError("Web/WASM: model path not set (initGenerateModel not called?)")
            return
        }
        wasmScope.launch {
            workerRequest(
                idbKey = idbKey,
                fsPath = fsPath,
                type = type,
                prompt = prompt,
                extra = extra,
                onDelta = { callback.onDelta(it) },
                onDone = {
                    hasSession.store(true)
                    callback.onComplete()
                },
                onErr = { callback.onError(it) }
            )
        }
    }

    private fun chatExtra(system: String, context: String, user: String, json: Boolean, schema: String?): String =
        "{\"system\":${jsonString(system)},\"context\":${jsonString(context)},\"user\":${jsonString(user)}," +
            "\"json\":$json,\"schema\":${jsonString(schema.orEmpty())}}"

    actual fun generateStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        callback: GenStream
    ) = streamRequest("generate_chat", "", chatExtra(systemPrompt, contextBlock, userPrompt, false, null), callback)

    /** The reply is valid JSON. A [jsonSchema] is given to the model as text but, unlike native, not enforced. */
    actual fun generateJsonStream(prompt: String, jsonSchema: String?, callback: GenStream) =
        streamRequest("generate_json", prompt, "{\"schema\":${jsonString(jsonSchema.orEmpty())}}", callback)

    actual fun generateJsonStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String?,
        callback: GenStream
    ) = streamRequest("generate_chat", "", chatExtra(systemPrompt, contextBlock, userPrompt, true, jsonSchema), callback)

    actual fun generateWithContextStream(
        system: String,
        context: String,
        user: String,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    ) = streamRequest(
        "generate_chat", "", chatExtra(system, context, user, false, null),
        object : GenStream {
            override fun onDelta(text: String) = onDelta(text)
            override fun onComplete() = onDone()
            override fun onError(message: String) = onError(message)
        }
    )

    actual fun getModelFinetuneType(): String? = null
    actual fun getModelChatTemplate(): String? = null

    actual fun applyChatTemplate(messages: List<Pair<String, String>>, addAssistantPrefix: Boolean): String? = null

    internal fun modelKeys(): Pair<String, String>? {
        val idbKey = lastIdbKey ?: return null
        val fsPath = lastFsPath ?: return null
        return idbKey to fsPath
    }

    /**
     * Creates an isolated session (own KV cache) inside the worker. The worker is single-threaded,
     * so sessions never generate at the same instant; their requests are queued in order.
     * Creation is asynchronous: a failure (e.g. out of memory) is reported by the first [LlamaSession.stream].
     */
    actual fun createSession(name: String): LlamaSession? {
        if (!modelReady.load()) return null
        val (idbKey, fsPath) = modelKeys() ?: return null
        val id = nextSessionId++
        val session = LlamaSession(id.toLong(), name)
        workerRequest(
            idbKey = idbKey,
            fsPath = fsPath,
            type = "session_create",
            sessionId = id,
            onInfo = { session.onInfo(it) },
            onErr = { session.onCreateFailed(it) }
        )
        return session
    }

    actual fun shutdown() {
        hasSession.store(false)
    }

    /** Asks the worker to stop the reply being generated. The text produced so far stays in the cache. */
    actual fun nativeCancelGenerate() = postWorkerCancel()

    actual fun initMtp(modelPath: String, draftLen: Int): Boolean = false
    actual fun shutdownMtp() {}

    // ---- LoRA adapters ----
    // The worker does the work, so these calls only queue a request, as [sessionSave] does. The handle is chosen
    // here, like a session id, so it can be returned at once. [path] is an IndexedDB key (the adapter must already
    // be downloaded, like a model). A load that fails in the worker (wrong base model, engine without LoRA) is
    // forgotten, so later calls with its handle return `false`. Needs a `llamatik_wasm` build that exports the
    // LoRA functions; older builds fail the request in the worker.

    private val loraHandles = mutableSetOf<Int>()

    actual fun loadLoraAdapter(path: String, scale: Float): Int {
        if (!modelReady.load() || path.isBlank() || !scale.isFinite()) return -1
        val (idbKey, fsPath) = modelKeys() ?: return -1
        val fileName = sanitizeName(path.substringAfterLast('/'))
        val handle = nextLoraId++
        loraHandles.add(handle)
        workerRequest(
            idbKey = idbKey,
            fsPath = fsPath,
            type = "lora_load",
            sessionId = handle,
            prompt = "models/$fileName",
            extra = "{\"adapterFsPath\":\"/lora/$fileName\",\"scale\":$scale}",
            onErr = { loraHandles.remove(handle) }
        )
        return handle
    }

    actual fun setLoraAdapterScale(handle: Int, scale: Float): Boolean {
        if (handle !in loraHandles || !scale.isFinite()) return false
        val (idbKey, fsPath) = modelKeys() ?: return false
        workerRequest(
            idbKey = idbKey, fsPath = fsPath, type = "lora_set_scale",
            sessionId = handle, extra = "{\"scale\":$scale}"
        )
        return true
    }

    actual fun unloadLoraAdapter(handle: Int): Boolean {
        if (!loraHandles.remove(handle)) return false
        val (idbKey, fsPath) = modelKeys() ?: return false
        workerRequest(idbKey = idbKey, fsPath = fsPath, type = "lora_unload", sessionId = handle)
        return true
    }

    actual fun clearLoraAdapters() {
        if (loraHandles.isEmpty()) return
        loraHandles.clear()
        val (idbKey, fsPath) = modelKeys() ?: return
        workerRequest(idbKey = idbKey, fsPath = fsPath, type = "lora_clear")
    }

    /**
     * Sampling settings travel with every request. The context size and batch are applied when the model is
     * (re)loaded: changing them makes the next request reload it. Threads, mmap, flash attention and GPU layers
     * do not apply in the browser build.
     */
    actual fun updateGenerateParams(
        temperature: Float,
        maxTokens: Int,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        contextLength: Int,
        numThreads: Int,
        useMmap: Boolean,
        flashAttention: Boolean,
        batchSize: Int,
        gpuLayers: Int,
    ) = storeGenParams(
        temperature, maxTokens, topP, topK, repeatPenalty,
        contextLength.coerceIn(256, 16384), batchSize.coerceIn(32, 2048)
    )

    private fun sanitizeName(input: String): String =
        input.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(120)
            .ifBlank { "model.gguf" }

}

@JsFun(
    """
    (idbKey, fsPath, type, sessionId, prompt, keep, count, extra, onDelta, onDone, onErr, onInfo) => {
      const RAW_WORKER_URL = "/kotlin/llamatik_wasm/llamatik_worker.mjs";
      const WORKER_URL = new URL(RAW_WORKER_URL, self.location.href).toString();

      function safeText(resp) {
        try { return resp.text(); } catch (_) { return Promise.resolve(""); }
      }

      function failAllPending(msg) {
        try {
          for (const [id, cb] of globalThis.__llamatikGenCallbacks.entries()) {
            cb.onErr(String(msg));
            cb.onDone();
            globalThis.__llamatikGenCallbacks.delete(id);
          }
        } catch (_) {}
      }

      (async () => {
        try {
          const r = await fetch(WORKER_URL, { method: "GET", cache: "no-store" });
          if (!r.ok) {
            const body = await safeText(r);
            onErr("Worker script not reachable: " + WORKER_URL + " (HTTP " + r.status + "). " + (body ? body.slice(0, 200) : ""));
            onDone();
            return;
          }
        } catch (e) {
          onErr("Worker preflight fetch failed for " + WORKER_URL + ": " + String(e));
          onDone();
          return;
        }

        if (!globalThis.__llamatikGenWorker) {
          const w = new Worker(WORKER_URL, { type: "module" });
          globalThis.__llamatikGenWorker = w;
          globalThis.__llamatikGenWorkerReady = false;
          globalThis.__llamatikGenInitSent = false;
          globalThis.__llamatikGenReqId = 1;
          globalThis.__llamatikGenCallbacks = new Map();
          globalThis.__llamatikGenQueue = [];
          globalThis.__llamatikGenInitKey = null;

          w.onmessage = (ev) => {
            const m = ev.data || {};

            if (m.type === "worker-error") {
              const msg = String(m.message || "Worker error");
              const detail = m.detail ? ("\\n" + String(m.detail)) : "";
              failAllPending(msg + detail);
              globalThis.__llamatikGenWorkerReady = false;
              globalThis.__llamatikGenInitSent = false;
              globalThis.__llamatikGenInitKey = null;
              return;
            }

            if (m.type === "init_ok") {
              globalThis.__llamatikGenWorkerReady = true;
              const q = globalThis.__llamatikGenQueue.splice(0);
              q.forEach((payload) => w.postMessage(payload));
              return;
            }

            if (m.type === "init_err") {
              globalThis.__llamatikGenWorkerReady = false;
              globalThis.__llamatikGenInitSent = false;
              globalThis.__llamatikGenInitKey = null;

              const q = globalThis.__llamatikGenQueue.splice(0);
              q.forEach((payload) => {
                const cb = globalThis.__llamatikGenCallbacks.get(payload.requestId);
                if (cb) {
                  cb.onErr(String(m.error || "init error"));
                  cb.onDone();
                  globalThis.__llamatikGenCallbacks.delete(payload.requestId);
                }
              });
              return;
            }

            const cb = globalThis.__llamatikGenCallbacks.get(m.requestId);
            if (!cb) return;

            if (m.type === "delta") cb.onDelta(String(m.delta || ""));
            else if (m.type === "session_info") cb.onInfo((m.ok ? "1" : "0") + ":" + m.tokenCount + ":" + (m.canShift ? "1" : "0"));
            else if (m.type === "error") cb.onErr(String(m.error || "error"));
            else if (m.type === "done") {
              cb.onDone();
              globalThis.__llamatikGenCallbacks.delete(m.requestId);
            }
          };

          w.addEventListener("error", (ev) => {
            const msg =
              "Worker error event: " + (ev && ev.message ? ev.message : "unknown") +
              " at " + (ev && ev.filename ? ev.filename : "") +
              ":" + (ev && ev.lineno ? ev.lineno : "") +
              ":" + (ev && ev.colno ? ev.colno : "");
            failAllPending(msg);
            globalThis.__llamatikGenWorkerReady = false;
            globalThis.__llamatikGenInitSent = false;
            globalThis.__llamatikGenInitKey = null;
            if (ev && ev.preventDefault) ev.preventDefault();
          });

          w.addEventListener("messageerror", (ev) => {
            const msg = "Worker messageerror: " + String(ev || "unknown");
            failAllPending(msg);
            globalThis.__llamatikGenWorkerReady = false;
            globalThis.__llamatikGenInitSent = false;
            globalThis.__llamatikGenInitKey = null;
          });
        }

        const w = globalThis.__llamatikGenWorker;
        const requestId = globalThis.__llamatikGenReqId++;
        const cfg = globalThis.__llamatikGenCfg || { nCtx: 4096, nBatch: 256 };
        const initKey = idbKey + "|" + fsPath + "|" + cfg.nCtx + "|" + cfg.nBatch;

        globalThis.__llamatikGenCallbacks.set(requestId, { onDelta, onDone, onErr, onInfo });

        let more = {};
        try { more = extra ? JSON.parse(extra) : {}; } catch (_) {}

        const payload = {
          type,
          requestId,
          idbKey,
          fsPath,
          prompt,
          sessionId,
          keep,
          count,
          params: globalThis.__llamatikGenParams || null,
          ...more
        };

        const needsInit =
          !globalThis.__llamatikGenWorkerReady ||
          globalThis.__llamatikGenInitKey !== initKey;

        if (needsInit) {
          globalThis.__llamatikGenWorkerReady = false;
          globalThis.__llamatikGenQueue.push(payload);

          if (!globalThis.__llamatikGenInitSent || globalThis.__llamatikGenInitKey !== initKey) {
            globalThis.__llamatikGenInitSent = true;
            globalThis.__llamatikGenInitKey = initKey;
            w.postMessage({ type: "init", idbKey, fsPath, nCtx: cfg.nCtx, nBatch: cfg.nBatch });
          }
        } else {
          w.postMessage(payload);
        }
      })();
    }
    """
)
private external fun runGenerateStreamWorker(
    idbKey: String,
    fsPath: String,
    type: String,
    sessionId: Int,
    prompt: String,
    keep: Int,
    count: Int,
    extra: String,
    onDelta: (String) -> Unit,
    onDone: () -> Unit,
    onErr: (String) -> Unit,
    onInfo: (String) -> Unit
)

@JsFun(
    """
    (idbKey, fsPath, onDone, onErr) => {
      const RAW_WORKER_URL = "/kotlin/llamatik_wasm/llamatik_worker.mjs";
      const WORKER_URL = new URL(RAW_WORKER_URL, self.location.href).toString();

      function safeText(resp) {
        try { return resp.text(); } catch (_) { return Promise.resolve(""); }
      }

      (async () => {
        try {
          const r = await fetch(WORKER_URL, { method: "GET", cache: "no-store" });
          if (!r.ok) {
            const body = await safeText(r);
            onErr("Worker script not reachable: " + WORKER_URL + " (HTTP " + r.status + "). " + (body ? body.slice(0, 200) : ""));
            return;
          }
        } catch (e) {
          onErr("Worker preflight fetch failed for " + WORKER_URL + ": " + String(e));
          return;
        }

        if (!globalThis.__llamatikGenWorker) {
          onErr("Worker not initialized");
          return;
        }

        const w = globalThis.__llamatikGenWorker;
        const cfg = globalThis.__llamatikGenCfg || { nCtx: 4096, nBatch: 256 };
        const initKey = idbKey + "|" + fsPath + "|" + cfg.nCtx + "|" + cfg.nBatch;

        if (!globalThis.__llamatikGenWorkerReady || globalThis.__llamatikGenInitKey !== initKey) {
          onErr("Worker model not initialized");
          return;
        }

        const requestId = globalThis.__llamatikGenReqId++;
        globalThis.__llamatikGenCallbacks.set(requestId, {
          onDelta: () => {},
          onDone: () => {
            globalThis.__llamatikGenCallbacks.delete(requestId);
            onDone();
          },
          onErr: (msg) => {
            globalThis.__llamatikGenCallbacks.delete(requestId);
            onErr(String(msg));
          }
        });

        w.postMessage({
          type: "reset_session",
          requestId
        });
      })();
    }
    """
)
private external fun runSessionResetWorker(
    idbKey: String,
    fsPath: String,
    onDone: () -> Unit,
    onErr: (String) -> Unit
)

/** Posts a request to the shared llama worker, (re)initializing the model first if needed. */
internal fun workerRequest(
    idbKey: String,
    fsPath: String,
    type: String,
    sessionId: Int = 0,
    prompt: String = "",
    keep: Int = 0,
    count: Int = 0,
    extra: String = "",
    onDelta: (String) -> Unit = {},
    onDone: () -> Unit = {},
    onErr: (String) -> Unit = {},
    onInfo: (String) -> Unit = {}
) = runGenerateStreamWorker(
    idbKey, fsPath, type, sessionId, prompt, keep, count, extra, onDelta, onDone, onErr, onInfo
)

/** Quotes [s] as a JSON string, for the `extra` payload that is merged into a worker request. */
internal fun jsonString(s: String): String = buildString {
    append('"')
    for (c in s) when {
        c == '"' -> append("\\\"")
        c == '\\' -> append("\\\\")
        c == '\n' -> append("\\n")
        c == '\r' -> append("\\r")
        c == '\t' -> append("\\t")
        c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
    append('"')
}

private var nextSessionId = 1
private var nextLoraId = 1

@JsFun(
    """
    (temperature, maxTokens, topP, topK, repeatPenalty, nCtx, nBatch) => {
      globalThis.__llamatikGenParams = { temperature, maxTokens, topP, topK, repeatPenalty };
      globalThis.__llamatikGenCfg = { nCtx, nBatch };
    }
    """
)
private external fun storeGenParams(
    temperature: Float,
    maxTokens: Int,
    topP: Float,
    topK: Int,
    repeatPenalty: Float,
    nCtx: Int,
    nBatch: Int
)

@JsFun(
    """
    () => {
      const w = globalThis.__llamatikGenWorker;
      if (w) w.postMessage({ type: "cancel" });
    }
    """
)
private external fun postWorkerCancel()
