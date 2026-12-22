const WASM_MJS_URL = "/kotlin/llamatik_wasm/llamatik_wasm.mjs";
const WASM_BASE_URL = "/kotlin/llamatik_wasm/";

let Module = null;
let initDone = false;
let initPromise = null;
let currentRequestId = null;
let currentModelKey = null; // idbKey + fsPath identity

let vlmInitDone = false;
let vlmInitPromise = null;
let vlmModelKey = null; // idbKey + mmprojIdbKey identity

function post(msg) {
  self.postMessage(msg);
}

function chunkToU8(chunk) {
  if (chunk instanceof Uint8Array) return chunk;
  if (chunk instanceof ArrayBuffer) return new Uint8Array(chunk);

  if (typeof chunk !== "string") {
    try { return new Uint8Array(chunk); }
    catch (e) { throw new Error("Unsupported chunk type: " + (typeof chunk)); }
  }

  const bin = atob(chunk);
  const len = bin.length;
  const u8 = new Uint8Array(len);
  for (let i = 0; i < len; i++) u8[i] = bin.charCodeAt(i) & 255;
  return u8;
}

function ensureDir(Module, path) {
  const parts = path.split("/").filter(Boolean);
  let cur = "";
  for (let i = 0; i < parts.length - 1; i++) {
    cur += "/" + parts[i];
    try { Module.FS.mkdir(cur); } catch (_) {}
  }
}

function openDb() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open("llamatik", 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains("chunks")) db.createObjectStore("chunks");
      if (!db.objectStoreNames.contains("meta")) db.createObjectStore("meta");
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(String(req.error || "open error"));
  });
}

function readChunkCount(db, key) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction("meta", "readonly");
    const r = tx.objectStore("meta").get(key);
    r.onsuccess = () => {
      const countStr = r.result;
      resolve((countStr == null) ? 0 : parseInt(countStr, 10));
    };
    r.onerror = () => reject(String(r.error || "meta get error"));
  });
}

function readChunk(db, key, i) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction("chunks", "readonly");
    const r = tx.objectStore("chunks").get(key + "#" + i);
    r.onsuccess = () => resolve(r.result);
    r.onerror = () => reject(String(r.error || "chunk read error"));
  });
}

async function loadModule() {
  if (Module) return Module;

  const mod = await import(WASM_MJS_URL);
  const factory = mod.default || mod;

  Module = await factory({
    locateFile: (p) => WASM_BASE_URL + p
  });

  Module.__llamatik_model_loaded = false;
  Module.__llamatik_model_path = null;
  Module.__llamatik_vlm_loaded = false;

  Module.__llamatik_stream_token = (delta) => {
    if (currentRequestId != null) {
      post({ type: "delta", requestId: currentRequestId, delta });
    }
  };

  // Session requests terminate themselves (so they can attach session_info first); while
  // __llamatik_hold_done is set the native "done" signal is swallowed.
  Module.__llamatik_hold_done = false;

  Module.__llamatik_stream_done = () => {
    if (Module.__llamatik_hold_done) return;
    if (currentRequestId != null) {
      post({ type: "done", requestId: currentRequestId });
    }
    currentRequestId = null;
  };

  Module.__llamatik_stream_error = (error) => {
    if (currentRequestId != null) {
      post({ type: "error", requestId: currentRequestId, error: String(error) });
    }
    currentRequestId = null;
  };

  return Module;
}

async function ensureModel(idbKey, fsPath, nCtx, nBatch) {
  const mod = await loadModule();
  nCtx = nCtx | 0 || 4096;
  nBatch = nBatch | 0 || 256;
  const requestedKey = `${idbKey}::${fsPath}::${nCtx}::${nBatch}`;

  // Already initialized for same model
  if (initDone && currentModelKey === requestedKey) {
    return;
  }

  // Another init for the same model is already in progress
  if (initPromise && currentModelKey === requestedKey) {
    await initPromise;
    return;
  }

  // If a different init is in progress, wait for it first
  if (initPromise) {
    await initPromise;
    if (initDone && currentModelKey === requestedKey) {
      return;
    }
  }

  currentModelKey = requestedKey;

  initPromise = (async () => {
    const cfg = nCtx + "x" + nBatch;
    if (!(mod.__llamatik_model_loaded && mod.__llamatik_model_path === fsPath && mod.__llamatik_model_cfg === cfg)) {
      // The file only needs copying out of IndexedDB when it is a different model; a changed context size
      // just reloads the model that is already in the virtual file system.
      if (mod.__llamatik_model_path !== fsPath) await loadFileFromIdb(idbKey, fsPath);

      mod.__llamatik_model_loaded = false;
      // Older builds do not export the sized init and always use 4096 / 256.
      const ok = typeof mod._llamatik_llama_init_generate_ex === "function"
        ? mod.ccall("llamatik_llama_init_generate_ex", "number", ["string", "number", "number"], [fsPath, nCtx, nBatch])
        : mod.ccall("llamatik_llama_init_generate", "number", ["string"], [fsPath]);
      if (ok !== 1) {
        throw new Error("llamatik_llama_init_generate returned " + ok);
      }

      mod.__llamatik_model_loaded = true;
      mod.__llamatik_model_path = fsPath;
      mod.__llamatik_model_cfg = cfg;
    }

    initDone = true;
  })();

  try {
    await initPromise;
  } finally {
    initPromise = null;
  }
}

async function loadFileFromIdb(idbKey, fsPath) {
  const mod = await loadModule();
  const db = await openDb();
  const count = await readChunkCount(db, idbKey);
  if (!count || count <= 0) {
    throw new Error("Model not downloaded yet. Please download the model first. (key: " + idbKey + ")");
  }

  ensureDir(mod, fsPath);
  let stream;
  try {
    stream = mod.FS.open(fsPath, "w+");
    let offset = 0;
    for (let i = 0; i < count; i++) {
      const chunkVal = await readChunk(db, idbKey, i);
      const u8 = chunkToU8(chunkVal);
      mod.FS.write(stream, u8, 0, u8.length, offset);
      offset += u8.length;
    }
  } finally {
    try { if (stream) mod.FS.close(stream); } catch (_) {}
  }
}

async function ensureVlmModel(idbKey, fsPath, mmprojIdbKey, mmprojFsPath) {
  const mod = await loadModule();
  const requestedKey = `${idbKey}::${fsPath}::${mmprojIdbKey}::${mmprojFsPath}`;

  if (vlmInitDone && vlmModelKey === requestedKey) return;

  if (vlmInitPromise && vlmModelKey === requestedKey) {
    await vlmInitPromise;
    return;
  }

  if (vlmInitPromise) {
    await vlmInitPromise;
    if (vlmInitDone && vlmModelKey === requestedKey) return;
  }

  vlmModelKey = requestedKey;
  vlmInitDone = false;

  vlmInitPromise = (async () => {
    // Release any existing VLM runtime
    if (mod.__llamatik_vlm_loaded && mod.ccall) {
      try { mod.ccall("llamatik_vlm_release", null, [], []); } catch (_) {}
    }
    mod.__llamatik_vlm_loaded = false;

    await loadFileFromIdb(idbKey, fsPath);
    await loadFileFromIdb(mmprojIdbKey, mmprojFsPath);

    const ok = mod.ccall("llamatik_vlm_init", "number", ["string", "string"], [fsPath, mmprojFsPath]);
    if (ok !== 1) {
      throw new Error("llamatik_vlm_init returned " + ok);
    }
    mod.__llamatik_vlm_loaded = true;
    vlmInitDone = true;
  })();

  try {
    await vlmInitPromise;
  } finally {
    vlmInitPromise = null;
  }
}

// ---- LlamaSession (isolated KV cache per session; requests are serialized by this worker) ----

function sessionInfo(m, ok) {
  const id = m.sessionId;
  const tokenCount = Module.ccall("llamatik_session_token_count", "number", ["number"], [id]);
  const canShift = Module.ccall("llamatik_session_can_shift", "number", ["number"], [id]) === 1;
  post({ type: "session_info", requestId: m.requestId, sessionId: id, ok, tokenCount, canShift });
}

// ---- Generation: driven step by step so a stop request can be handled while a reply is being produced ----

let cancelRequested = false;

const yieldToEventLoop = () => new Promise((resolve) => setTimeout(resolve, 0));

// Sampling settings travel with each request; older builds without the engine ignore them.
function applyParams(p) {
  if (!p || typeof Module._llamatik_gen_set_params !== "function") return;
  Module.ccall(
    "llamatik_gen_set_params", null,
    ["number", "number", "number", "number", "number"],
    [p.temperature, p.maxTokens | 0, p.topP, p.topK | 0, p.repeatPenalty]
  );
}

// kind: "generate" | "continue" | "chat" | "json" | "session"
async function runGeneration(m, kind) {
  const rid = m.requestId;
  if (currentRequestId != null) {
    post({ type: "error", requestId: rid, error: "Generation already in progress" });
    post({ type: "done", requestId: rid });
    return;
  }
  if (typeof Module._llamatik_gen_begin !== "function") {
    // A llamatik_wasm build from before the incremental engine: run the old blocking exports.
    runLegacyGeneration(m, kind);
    return;
  }

  currentRequestId = rid;
  cancelRequested = false;
  Module.__llamatik_hold_done = true;
  try {
    applyParams(m.params);
    let ok;
    const str = (v) => (v == null ? "" : String(v));
    switch (kind) {
      case "session":
        ok = Module.ccall("llamatik_gen_begin", "number", ["number", "number", "string", "string"], [m.sessionId, 1, m.prompt, ""]);
        break;
      case "chat":
        ok = Module.ccall(
          "llamatik_gen_begin_chat", "number",
          ["number", "string", "string", "string", "string", "string"],
          [0, str(m.system), str(m.context), str(m.user), m.json ? "json" : "", str(m.schema)]
        );
        break;
      case "json":
        ok = Module.ccall("llamatik_gen_begin_json", "number", ["string", "string"], [str(m.prompt), str(m.schema)]);
        break;
      default:
        ok = Module.ccall("llamatik_gen_begin", "number", ["number", "number", "string", "string"], [0, kind === "continue" ? 1 : 0, m.prompt, ""]);
    }
    if (ok === 1) {
      while (true) {
        if (cancelRequested) {
          Module.ccall("llamatik_gen_finish", null, [], []);
          break;
        }
        if (Module.ccall("llamatik_gen_step", "number", ["number"], [1]) !== 1) break;
        await yieldToEventLoop();
      }
    }
  } finally {
    Module.__llamatik_hold_done = false;
    currentRequestId = null;
    cancelRequested = false;
  }
  if (kind === "session") sessionInfo(m, true);
  post({ type: "done", requestId: rid });
}

function runLegacyGeneration(m, kind) {
  currentRequestId = m.requestId;
  if (kind === "session") {
    Module.__llamatik_hold_done = true;
    try {
      Module.ccall("llamatik_session_stream", null, ["number", "string"], [m.sessionId, m.prompt]);
    } finally {
      Module.__llamatik_hold_done = false;
      currentRequestId = null;
    }
    sessionInfo(m, true);
    post({ type: "done", requestId: m.requestId });
    return;
  }
  const fn = kind === "continue" ? "llamatik_llama_generate_continue_stream" : "llamatik_llama_generate_stream";
  Module.ccall(fn, null, ["string"], [m.prompt || m.user || ""]);
}

function handleSessionMessage(m) {
  const id = m.sessionId;
  const rid = m.requestId;
  const call = (name, sig, args) => Module.ccall(name, "number", sig, args);

  switch (m.type) {
    case "session_create": {
      const ok = call("llamatik_session_create", ["number"], [id]) === 1;
      if (!ok) post({ type: "error", requestId: rid, error: "could not create session (out of memory?)" });
      else sessionInfo(m, true);
      post({ type: "done", requestId: rid });
      return;
    }
    case "session_close": {
      Module.ccall("llamatik_session_close", null, ["number"], [id]);
      post({ type: "done", requestId: rid });
      return;
    }
    case "session_reset": {
      Module.ccall("llamatik_session_reset", null, ["number"], [id]);
      sessionInfo(m, true);
      post({ type: "done", requestId: rid });
      return;
    }
    case "session_discard": {
      const ok = call("llamatik_session_discard", ["number", "number", "number"], [id, m.keep | 0, m.count | 0]) === 1;
      sessionInfo(m, ok);
      post({ type: "done", requestId: rid });
      return;
    }
    default:
      post({ type: "worker-error", message: "Unknown session message type: " + m.type });
  }
}

// ---- LoRA adapters. The adapter file is copied out of IndexedDB into the virtual file system like a model,
// loaded by the engine, and deleted again: llama.cpp copies the weights, so the file is not needed afterwards
// and would only hold memory in the tab. The caller picks the handle (m.sessionId), as for sessions. ----

async function handleLoraMessage(m) {
  const rid = m.requestId;
  const fail = (msg) => {
    post({ type: "error", requestId: rid, error: msg });
    post({ type: "done", requestId: rid });
  };

  if (currentRequestId != null) {
    fail("Cannot change LoRA adapters during active generation");
    return;
  }
  const names = ["_llamatik_lora_load", "_llamatik_lora_set_scale", "_llamatik_lora_unload", "_llamatik_lora_clear"];
  // Older llamatik_wasm builds do not export the LoRA functions; report it instead of throwing.
  if (names.some((n) => typeof Module[n] !== "function")) {
    fail("This llamatik_wasm build does not support LoRA adapters. Rebuild the engine.");
    return;
  }

  const handle = m.sessionId | 0;
  const scale = Number.isFinite(m.scale) ? m.scale : 1;
  let ok = false;
  let error = "";

  if (m.type === "lora_load") {
    const fsPath = String(m.adapterFsPath || "");
    try {
      await loadFileFromIdb(String(m.prompt || ""), fsPath);
      ok = Module.ccall("llamatik_lora_load", "number", ["string", "number", "number"], [fsPath, scale, handle]) === 1;
      if (!ok) error = "Adapter did not load: no model loaded, or it was trained for a different base model.";
    } catch (e) {
      error = String(e && e.message ? e.message : e);
    } finally {
      try { Module.FS.unlink(fsPath); } catch (_) {}
    }
  } else if (m.type === "lora_set_scale") {
    ok = Module.ccall("llamatik_lora_set_scale", "number", ["number", "number"], [handle, scale]) === 1;
    if (!ok) error = "Unknown LoRA adapter";
  } else if (m.type === "lora_unload") {
    ok = Module.ccall("llamatik_lora_unload", "number", ["number"], [handle]) === 1;
    if (!ok) error = "Unknown LoRA adapter";
  } else {
    Module.ccall("llamatik_lora_clear", null, [], []);
    ok = true;
  }

  if (!ok) post({ type: "error", requestId: rid, error });
  post({ type: "done", requestId: rid });
}

// ---- Persisted KV state (per chat). Blobs live in the existing "chunks"/"meta" IndexedDB stores under a
// "kv:" prefix, so the database schema does not change and model keys can never collide with them. ----

const KV_FS_PATH = "/llamatik_kv_state.bin";

function idbPut(db, store, key, value) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(store, "readwrite");
    tx.objectStore(store).put(value, key);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(String(tx.error || "idb put error"));
  });
}

function idbGet(db, store, key) {
  return new Promise((resolve, reject) => {
    const r = db.transaction(store, "readonly").objectStore(store).get(key);
    r.onsuccess = () => resolve(r.result);
    r.onerror = () => reject(String(r.error || "idb get error"));
  });
}

// Replies with the same message the session requests use, so the Kotlin side needs no new plumbing.
function postStateResult(m, ok) {
  post({ type: "session_info", requestId: m.requestId, sessionId: 0, ok, tokenCount: 0, canShift: false });
  post({ type: "done", requestId: m.requestId });
}

async function handleStateMessage(m) {
  const key = "kv:" + String(m.prompt || "");
  const saveFn = Module._llamatik_llama_state_save;
  const loadFn = Module._llamatik_llama_state_load;
  // Older llamatik_wasm builds do not export the state functions; report failure instead of throwing.
  if (typeof saveFn !== "function" || typeof loadFn !== "function") {
    postStateResult(m, false);
    return;
  }

  let ok = false;
  try {
    const db = await openDb();
    if (m.type === "state_save") {
      if (Module.ccall("llamatik_llama_state_save", "number", ["string"], [KV_FS_PATH]) === 1) {
        const bytes = Module.FS.readFile(KV_FS_PATH);
        await idbPut(db, "chunks", key + "#0", bytes);
        await idbPut(db, "meta", key, "1");
        ok = true;
      }
    } else if (m.type === "state_load") {
      const blob = await idbGet(db, "chunks", key + "#0");
      if (blob != null) {
        Module.FS.writeFile(KV_FS_PATH, chunkToU8(blob));
        ok = Module.ccall("llamatik_llama_state_load", "number", ["string"], [KV_FS_PATH]) === 1;
      }
    }
  } catch (e) {
    ok = false;
  } finally {
    try { Module.FS.unlink(KV_FS_PATH); } catch (_) {}
  }
  postStateResult(m, ok);
}

// Messages are handled strictly in arrival order. State save/load await IndexedDB, and without this a
// generate request posted right after a load would run on the empty context before the load finished.
let messageChain = Promise.resolve();
self.onmessage = (ev) => {
  // A stop request must not wait behind the generation it is meant to end.
  if (ev.data && ev.data.type === "cancel") {
    cancelRequested = true;
    return;
  }
  messageChain = messageChain.then(() => handleMessage(ev)).catch(() => {});
};

async function handleMessage(ev) {
  const m = ev.data || {};

  try {
    if (m.type === "init") {
      try {
        await ensureModel(m.idbKey, m.fsPath, m.nCtx, m.nBatch);
        post({ type: "init_ok" });
      } catch (e) {
        initDone = false;
        currentModelKey = null;
        post({ type: "init_err", error: String(e && e.message ? e.message : e) });
      }
      return;
    }

    if (m.type === "vlm_init") {
      await ensureVlmModel(m.idbKey, m.fsPath, m.mmprojIdbKey, m.mmprojFsPath);
      post({ type: "vlm_init_ok" });
      return;
    }

    if (m.type === "vlm_analyze") {
      const mod = await loadModule();
      if (!mod.__llamatik_vlm_loaded) {
        post({ type: "error", requestId: m.requestId, error: "VLM model not initialized" });
        post({ type: "done", requestId: m.requestId });
        return;
      }
      if (currentRequestId != null) {
        post({ type: "error", requestId: m.requestId, error: "Generation already in progress" });
        post({ type: "done", requestId: m.requestId });
        return;
      }

      currentRequestId = m.requestId;

      const imageBytes = m.imageBytes instanceof Uint8Array ? m.imageBytes : new Uint8Array(m.imageBytes);
      // _malloc returns a plain Number (wrapped by Emscripten's applySignatureConversions)
      const ptr = mod._malloc(imageBytes.length);
      const heap = mod.HEAPU8 ?? (mod.wasmMemory ? new Uint8Array(mod.wasmMemory.buffer) : null);
      if (!heap) throw new Error("WASM memory not accessible — rebuild with HEAPU8 in EXPORTED_RUNTIME_METHODS");
      heap.set(imageBytes, ptr);
      // Allocate prompt string in WASM memory manually (ccall wraps pointer args as BigInt which breaks things)
      const promptStr = m.prompt || "";
      const promptLen = mod.lengthBytesUTF8(promptStr) + 1;
      const promptPtr = mod._malloc(promptLen);
      mod.stringToUTF8(promptStr, promptPtr, promptLen);
      try {
        // Call directly — _llamatik_vlm_analyze_stream is NOT signature-wrapped so takes plain Numbers
        mod._llamatik_vlm_analyze_stream(ptr, imageBytes.length, promptPtr);
      } finally {
        // _free IS wrapped with makeWrapper__p so it expects a BigInt
        mod._free(BigInt(ptr));
        mod._free(BigInt(promptPtr));
      }
      return;
    }

    if (m.type === "vlm_cancel") {
      const mod = await loadModule();
      if (mod.__llamatik_vlm_loaded) {
        try { mod.ccall("llamatik_vlm_cancel", null, [], []); } catch (_) {}
      }
      return;
    }

    if (!initDone) {
      post({ type: "worker-error", message: "Worker not initialized" });
      return;
    }

    if (m.type === "generate" || m.type === "generate_continue" || m.type === "generate_chat" || m.type === "generate_json") {
      const kind = { generate: "generate", generate_continue: "continue", generate_chat: "chat", generate_json: "json" }[m.type];
      await runGeneration(m, kind);
      return;
    }

    if (m.type === "session_stream") {
      await runGeneration(m, "session");
      return;
    }

    if (m.type === "reset_session") {
      if (currentRequestId != null) {
        post({ type: "error", requestId: m.requestId, error: "Cannot reset during active generation" });
        post({ type: "done", requestId: m.requestId });
        return;
      }

      Module.ccall("llamatik_llama_session_reset", null, [], []);
      post({ type: "done", requestId: m.requestId });
      return;
    }

    if (m.type === "state_save" || m.type === "state_load") {
      await handleStateMessage(m);
      return;
    }

    if (typeof m.type === "string" && m.type.startsWith("lora_")) {
      await handleLoraMessage(m);
      return;
    }

    if (typeof m.type === "string" && m.type.startsWith("session_")) {
      handleSessionMessage(m);
      return;
    }

    post({ type: "worker-error", message: "Unknown worker message type: " + m.type });
  } catch (e) {
    currentRequestId = null;
    post({
      type: "worker-error",
      message: String(e && e.message ? e.message : e),
      detail: e && e.stack ? String(e.stack) : ""
    });
  }
}
