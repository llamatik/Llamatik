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

async function ensureModel(idbKey, fsPath) {
  const mod = await loadModule();
  const requestedKey = `${idbKey}::${fsPath}`;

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
    if (!(mod.__llamatik_model_loaded && mod.__llamatik_model_path === fsPath)) {
      await loadFileFromIdb(idbKey, fsPath);

      const ok = mod.ccall("llamatik_llama_init_generate", "number", ["string"], [fsPath]);
      if (ok !== 1) {
        throw new Error("llamatik_llama_init_generate returned " + ok);
      }

      mod.__llamatik_model_loaded = true;
      mod.__llamatik_model_path = fsPath;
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
    case "session_stream": {
      currentRequestId = rid;
      Module.__llamatik_hold_done = true;
      try {
        Module.ccall("llamatik_session_stream", null, ["number", "string"], [id, m.prompt]);
      } finally {
        Module.__llamatik_hold_done = false;
        currentRequestId = null;
      }
      sessionInfo(m, true);
      post({ type: "done", requestId: rid });
      return;
    }
    default:
      post({ type: "worker-error", message: "Unknown session message type: " + m.type });
  }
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
  messageChain = messageChain.then(() => handleMessage(ev)).catch(() => {});
};

async function handleMessage(ev) {
  const m = ev.data || {};

  try {
    if (m.type === "init") {
      try {
        await ensureModel(m.idbKey, m.fsPath);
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

    if (m.type === "generate") {
      if (currentRequestId != null) {
        post({ type: "error", requestId: m.requestId, error: "Generation already in progress" });
        post({ type: "done", requestId: m.requestId });
        return;
      }

      currentRequestId = m.requestId;
      Module.ccall("llamatik_llama_generate_stream", null, ["string"], [m.prompt]);
      return;
    }

    if (m.type === "generate_continue") {
      if (currentRequestId != null) {
        post({ type: "error", requestId: m.requestId, error: "Generation already in progress" });
        post({ type: "done", requestId: m.requestId });
        return;
      }

      currentRequestId = m.requestId;
      Module.ccall("llamatik_llama_generate_continue_stream", null, ["string"], [m.prompt]);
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
