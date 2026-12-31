# LlamaBridge: on-device LLM inference for Kotlin Multiplatform

Reference for `LlamaBridge` in `com.llamatik:core` (llama.cpp): generation, streaming, KV cache sessions, concurrent sessions, context window management, MTP, LoRA adapters, model metadata and chat templates.

[← Back to the README](../README.md)

The public Kotlin API is defined in `LlamaBridge` (an `expect object` with platform-specific `actual` implementations).

## API surface (LlamaBridge)

```kotlin
@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
expect object LlamaBridge {
    // Utilities
    fun getModelPath(modelFileName: String): String   // copy asset/bundle model to app files dir and return absolute path
    fun shutdown()                                    // free native resources

    // Embeddings
    fun initEmbedModel(modelPath: String): Boolean    // load embeddings model
    fun embed(input: String): FloatArray              // return embedding vector

    // Text generation (non-streaming)
    fun initGenerateModel(modelPath: String): Boolean // load generation model
    fun generate(prompt: String): String
    fun generateWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String
    ): String

    // Text generation (streaming)
    fun generateStream(prompt: String, callback: GenStream)
    fun generateStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        callback: GenStream
    )

    // Convenience streaming overload (lambda callbacks)
    fun generateWithContextStream(
        system: String,
        context: String,
        user: String,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    )

    // Text generation with JSON schema (non-streaming)
    fun generateJson(prompt: String, jsonSchema: String? = null): String
    fun generateJsonWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null
    ): String

    // Text generation with JSON schema (streaming)
    fun generateJsonStream(prompt: String, jsonSchema: String? = null, callback: GenStream)
    fun generateJsonStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null,
        callback: GenStream
    )

    // Model metadata
    fun getModelFinetuneType(): String?               // "general.finetune" GGUF key — e.g. "instruct", "chat"; null means base model

    // Chat template support
    fun getModelChatTemplate(): String?               // returns the chat template embedded in the loaded GGUF, or null
    fun applyChatTemplate(
        messages: List<Pair<String, String>>,         // list of (role, content) pairs
        addAssistantPrefix: Boolean                   // true to append the assistant turn prefix
    ): String?                                        // rendered prompt string, or null if model/template unavailable

    // KV cache session support
    fun sessionReset(): Boolean                       // clear KV state, keep model loaded
    fun sessionSave(path: String): Boolean            // persist KV state to file
    fun sessionLoad(path: String): Boolean            // restore KV state from file
    fun generateContinue(prompt: String): String      // generate using existing KV cache (blocking)
    fun generateContinueStream(prompt: String, callback: GenStream) // streaming equivalent of generateContinue

    // Concurrent sessions — each session owns an isolated KV cache; model weights are shared
    fun createSession(name: String = ""): LlamaSession? // on WASM sessions are serialized on one worker

    // Generation parameters (applied on next generate call)
    fun updateGenerateParams(
        temperature: Float,       // randomness (0.0–2.0)
        maxTokens: Int,           // max output tokens
        topP: Float,              // nucleus sampling threshold
        topK: Int,                // top-k sampling
        repeatPenalty: Float,     // penalty for repeated tokens
        contextLength: Int,       // KV context window size (requires model reload)
        numThreads: Int,          // CPU threads for inference
        useMmap: Boolean,         // memory-map model weights (requires model reload)
        flashAttention: Boolean,  // enable Flash Attention (requires model reload)
        batchSize: Int,           // token batch size for prompt processing (requires model reload)
        gpuLayers: Int = GPU_LAYERS_PLATFORM_DEFAULT, // layers to offload to GPU: GPU_LAYERS_PLATFORM_DEFAULT = all on Apple, CPU elsewhere; 0 = CPU only, -1 = all layers, N = exactly N layers (requires model reload)
    )

    fun nativeCancelGenerate()                        // cancel ongoing generation

    // Multi-Token Prediction (MTP) — speculative drafting
    fun initMtp(modelPath: String, draftLen: Int = 3): Boolean  // enable MTP; same GGUF as generation model
    fun shutdownMtp()                                 // disable MTP; generation continues without it

    // LoRA adapters (call after initGenerateModel)
    fun loadLoraAdapter(path: String, scale: Float = 1.0f): Int  // adapter handle (>= 1), or -1 on failure
    fun setLoraAdapterScale(handle: Int, scale: Float): Boolean  // 0f disables without unloading
    fun unloadLoraAdapter(handle: Int): Boolean
    fun clearLoraAdapters()                           // back to the plain base model
}

interface GenStream {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}

// Concurrent session handle — created via LlamaBridge.createSession()
expect class LlamaSession {
    val name: String                                  // human-readable label assigned at creation
    val tokenCount: Int                               // tokens in this session's KV cache, -1 if invalid
    fun stream(prompt: String, callback: GenStream)  // run inference in this session's context
    fun reset()                                      // clear the KV cache
    fun discard(keep: Int, count: Int): Boolean      // evict [keep, keep+count) and shift the rest down
    fun cancel()                                     // cancel the in-progress stream
    fun close()                                      // release native KV cache resources
}
```

## Generation Parameters

All sampling and hardware parameters are set via `updateGenerateParams`. Parameters that affect model loading (`contextLength`, `useMmap`, `flashAttention`, `numThreads`) must be set **before** calling `initGenerateModel` to take effect — the others can be updated at any time.

| Parameter | Default | Description |
|---|---|---|
| `temperature` | `0.7` | Randomness of outputs (0 = deterministic, 2 = very random) |
| `maxTokens` | `256` | Maximum number of tokens to generate |
| `topP` | `0.95` | Nucleus sampling: keep tokens covering this probability mass |
| `topK` | `40` | Only sample from the top-K most likely tokens |
| `repeatPenalty` | `1.1` | Penalty multiplier for recently generated tokens |
| `contextLength` | `4096` | KV cache window size in tokens *(reload required; on WASM it reloads the model on the next request)* |
| `numThreads` | `4` | CPU threads used for inference *(reload required)* |
| `useMmap` | `true` | Memory-map model weights instead of loading into RAM *(reload required)* |
| `flashAttention` | `false` | Enable Flash Attention for faster, more memory-efficient attention *(reload required)* |
| `batchSize` | `512` | Token batch size for prompt processing — larger = faster prefill, more RAM *(reload required)* |
| `gpuLayers` | `GPU_LAYERS_PLATFORM_DEFAULT` | Transformer layers to offload to GPU. `GPU_LAYERS_PLATFORM_DEFAULT` = every layer on Apple (Metal), CPU only elsewhere; `0` = CPU only, `-1` = all layers (Metal / CUDA), `N` = exactly N layers. Also applies to `MultimodalBridge.initModel`, whose default is every layer *(reload required, ignored on WASM)* |

On WASM the sampling parameters (`temperature`, `maxTokens`, `topP`, `topK`, `repeatPenalty`) apply to every request; `numThreads`, `useMmap`, `flashAttention` and `gpuLayers` have no effect in the browser.

## KV Cache Sessions

Use the session API to persist and resume conversation state across calls without re-feeding the full prompt:

```kotlin
// Generate and keep the KV state in memory
LlamaBridge.generate("Tell me about Kotlin.")

// Save the KV state to disk
LlamaBridge.sessionSave("/path/to/session.bin")

// ... later or in a new process ...

// Restore state and continue from where you left off
LlamaBridge.sessionLoad("/path/to/session.bin")
val continuation = LlamaBridge.generateContinue("What about multiplatform support?")

// Reset state without unloading the model
LlamaBridge.sessionReset()
```

**Streaming with KV cache continuity** — use `generateContinueStream` to get token-by-token output while reusing the existing KV cache. The C++ layer tokenizes the full prompt, finds the longest common token prefix with the cached context, discards only the diverging suffix from the KV cache, and decodes just the new tokens — no re-encoding of shared history:

```kotlin
LlamaBridge.sessionLoad("/path/to/session.bin")
LlamaBridge.generateContinueStream("What about multiplatform support?", object : GenStream {
    override fun onDelta(text: String) { print(text) }
    override fun onComplete() { LlamaBridge.sessionSave("/path/to/session.bin") }
    override fun onError(message: String) { println("Error: $message") }
})
```

Falls back to a fresh `generateStream` when no session is active, so it is safe to use for every turn regardless of whether a session has been loaded. This works the same on WASM, where `sessionSave`/`sessionLoad` take a key instead of a path (the state is kept in IndexedDB) and only queue the request in the worker.

**One cache per chat** — a chat app can save the cache after each reply under a file named after the chat and `sessionLoad` it when the chat is reopened. A saved state only loads into the same model and context settings, and editing earlier messages just means the shared prefix is reused and the rest re-decoded. The Llamatik app does this, with a **Remember chats** switch and a **Clear saved chat memory** button in Settings.

## Concurrent Sessions

`LlamaBridge.createSession()` returns a `LlamaSession` handle that owns an **isolated KV cache context**. The model weights (`gen_model`) are shared across all sessions, so loading the model once is sufficient regardless of how many sessions you create. Each session can run inference independently and concurrently on any thread.

```kotlin
// Load the model once
LlamaBridge.initGenerateModel(modelPath)

// Create two independent sessions with human-readable names
val sessionA = LlamaBridge.createSession(name = "Agent A") ?: error("Session creation failed")
val sessionB = LlamaBridge.createSession(name = "Agent B") ?: error("Session creation failed")

// Run them concurrently (e.g. launch in separate coroutines)
launch { sessionA.stream("Tell me about Kotlin.", callback = agentACallback) }
launch { sessionB.stream("Explain coroutines.", callback = agentBCallback) }

// Cancel an in-progress session
sessionA.cancel()

// Always close sessions when done to free native KV cache memory
sessionA.close()
sessionB.close()
```

On WASM, sessions have isolated KV caches but share one worker thread, so their requests run one at a time and `stream` does not block (`cancel()` stops the running reply). See the docs for [`LlamaSession` on WASM](https://docs.llamatik.com).

## Keeping a chat inside the context window

`LlamaSession.stream` is append-only, so a long chat eventually fills the context. `discard(keep, count)` evicts a range of tokens and shifts the rest down without re-decoding anything, and the SDK (`com.llamatik.sdk.chat`) does the token bookkeeping for you:

```kotlin
val session = LlamaBridge.createSession("chat") ?: error("sessions not supported")

// Your own prompts: evict whole old turns when the context fills up
val window = SessionContextWindow(session.asKvCache(), contextSize = 4096)
when (window.makeRoom(neededTokens)) {
    SessionContextWindow.Room.Fits, SessionContextWindow.Room.Trimmed -> { /* send only the new message */ }
    SessionContextWindow.Room.Reset -> { /* cache cleared: send the system prompt and kept history */ }
}

// A whole chat: send only new text, evict old turns, rebuild when the cache cannot be reused
val chat = ManagedChatSession(session.asPort(), contextSize = 4096)
ChatRunner.stream(managed = chat, messages = history, contextTokens = 4096, /* callbacks */)
```

`Assistant` does this by default (`assistant.reuseKvCache = false` turns it off). `Agent` is opt-in with `reuseKvCache()` because each agent then holds its own context in memory; call `agent.close()` when you are done. A mismatch between the prompt and the cache costs speed, never correctness. Models whose KV cache cannot shift fall back to rebuilding from a shorter prompt. See the docs guide *Keeping a chat inside the context window*.

## Multi-Token Prediction (MTP)

MTP is a speculative decoding technique where a lightweight **draft head** — embedded directly in the same GGUF file — predicts several tokens ahead. The trunk model then verifies all drafts in a single batched forward pass and accepts the ones that match, with **no change in output quality**.

Whether it is faster depends on the model and the device: drafting takes time, and it pays off only when enough drafts are accepted. Measure before you turn it on. On an M1 Max, Qwen3.5-0.8B generated 200 tokens more slowly with MTP than without it, both on the CPU (3.3 s vs 2.2 s) and on Metal (1.4 s vs 1.2 s).

Supported model families: **Qwen3.5**, **Qwen3.5-MoE**, **GLM-4** (and others with `nextn_predict_layers` in their GGUF metadata). The GGUF must also keep the MTP layers (`blk.N.nextn.*` tensors). Some conversions drop them, and some publishers ship them only in separate MTP builds.

```kotlin
val modelPath = LlamaBridge.getModelPath("Qwen3.5-2B-Q4_K_M.gguf")

// 1. Load the trunk model as usual
LlamaBridge.initGenerateModel(modelPath)

// 2. Enable MTP — pass the same GGUF; it is loaded a second time for the draft context
//    draftLen: max speculative tokens per step (1–8 recommended, default 3)
val mtpReady = LlamaBridge.initMtp(modelPath, draftLen = 3)
if (!mtpReady) {
    println("MTP could not be enabled — running without speculative drafting.")
}

// 3. Use the API exactly as before — MTP is transparent
LlamaBridge.generateStream(
    prompt = prompt,
    callback = object : GenStream {
        override fun onDelta(text: String) { print(text) }
        override fun onComplete()          { println("\n[done]") }
        override fun onError(msg: String)  { println("Error: $msg") }
    }
)

// 4. Optionally disable MTP at runtime (trunk model stays loaded)
LlamaBridge.shutdownMtp()
```

**Notes:**
- `initMtp` must be called **after** `initGenerateModel` because the trunk context must already exist.
- `initMtp` loads the whole GGUF again, not only the MTP layers, so the model's memory use grows while MTP is on.
- `initMtp` returns `false` when the model has no MTP layers or its draft context cannot be created, for example when there is not enough memory. Generation then runs without MTP.
- MTP is active for streaming generation only (`generateStream` / `generateStreamWithContext` / `generateWithContextStream`). Non-streaming and JSON-constrained paths run the standard decode loop.
- `shutdown()` also releases MTP resources automatically.
- On WASM, `initMtp` always returns `false` (not supported).

## LoRA Adapters

A LoRA adapter is a small file (typically tens of MB) that changes the behaviour of a base model without shipping a second full copy of it. Train one with [Unsloth](https://github.com/unslothai/unsloth) or similar, convert it to GGUF, and apply it at runtime. Several adapters can share one base model, and you can switch between them without reloading.

```kotlin
// 1. Load the base model the adapter was trained on
LlamaBridge.initGenerateModel(LlamaBridge.getModelPath("base-model-Q8_0.gguf"))

// 2. Attach the adapter (handle >= 1, or -1 on failure)
val handle = LlamaBridge.loadLoraAdapter(LlamaBridge.getModelPath("my-adapter.gguf"), scale = 1.0f)
check(handle >= 0) { "Adapter did not load: wrong base model or not a LoRA GGUF?" }

// 3. Use the API as before; the adapter is active everywhere, including LlamaSession
val reply = LlamaBridge.generate("Hello!")

// 4. Blend or switch off without reloading from disk
LlamaBridge.setLoraAdapterScale(handle, 0.5f)
LlamaBridge.setLoraAdapterScale(handle, 0f)       // plain base model

// 5. Remove
LlamaBridge.unloadLoraAdapter(handle)             // or LlamaBridge.clearLoraAdapters()
```

**Notes:**
- Call after `initGenerateModel`. Loading a new model, or `shutdown()`, drops all adapters.
- The adapter must have been trained for the same base model that is loaded.
- Every change (load, rescale, unload) clears cached KV state, including every `LlamaSession`, because it was computed with the previous weights. The next turn re-reads the history. Changes also wait for running generations to stop.
- Adapters apply to the main model, not to the MTP draft head. Output is still verified by the adapted model, so it stays correct.
- **In the app:** open **Models → LoRA adapters**. Add an adapter with the **+** button (download from a URL) or the folder button (pick a `.gguf` file; not on web), then tap it to switch it on for the loaded text model. Switched-on adapters are remembered and applied again after the model reloads.
- **On WASM** the work runs in the worker, so `loadLoraAdapter` returns a handle at once and a failed load shows up later (the handle stops working). `path` is an IndexedDB key: download the adapter first, like a model. It needs a `llamatik_wasm` build that exports the LoRA functions; rebuild the engine if the worker reports otherwise. Not run in a browser yet.
- Full workflow, including exporting from Unsloth: [docs/UNSLOTH_TO_LLAMATIK.md](UNSLOTH_TO_LLAMATIK.md).

## Model Metadata

`getModelFinetuneType()` reads the `general.finetune` key from the loaded GGUF's metadata. Use it after `initGenerateModel` to check whether the model is instruction-tuned before sending it chat-style prompts or tool-call XML.

| Return value | Meaning |
|---|---|
| `"instruct"` / `"chat"` | Instruction-tuned — suitable for chat, tool calls, structured output |
| `"base"` | Base model — will complete text but does not reliably follow instructions |
| `null` | Key absent in the GGUF — treat as base model |

```kotlin
LlamaBridge.initGenerateModel(modelPath)

when (LlamaBridge.getModelFinetuneType()?.lowercase()) {
    "instruct", "chat" -> { /* proceed normally */ }
    else -> showWarning("This appears to be a base model. For best results, use an instruction-tuned model.")
}
```

## Chat Templates

Most modern GGUF models ship with an embedded chat template (a Jinja-style string that describes how to format conversation turns for that model family). The two template helpers give you direct access to it:

| Method | Description |
|---|---|
| `getModelChatTemplate()` | Returns the raw template string from the loaded model, or `null` if the model is not loaded or has no embedded template. |
| `applyChatTemplate(messages, addAssistantPrefix)` | Renders a list of `(role, content)` pairs into a single prompt string using the model's own template. Pass `addAssistantPrefix = true` when you want the model to begin generating the next assistant turn. Returns `null` when the model is not loaded. |

```kotlin
// Build a multi-turn conversation prompt using the model's own template
val prompt = LlamaBridge.applyChatTemplate(
    messages = listOf(
        "system" to "You are a helpful assistant.",
        "user"   to "What is Kotlin Multiplatform?",
    ),
    addAssistantPrefix = true          // appends the assistant-turn prefix so the model starts generating
)

if (prompt != null) {
    val response = LlamaBridge.generate(prompt)
    println(response)
}

// Inspect the raw template if needed (e.g. for debugging or custom rendering)
val templateString = LlamaBridge.getModelChatTemplate()
println(templateString)
```

**Note**: `applyChatTemplate` relies on the template embedded in the GGUF file, which is model-specific. If the model has no embedded template (older GGUF files), both helpers return `null` and you should format the prompt manually.
