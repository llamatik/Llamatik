package com.llamatik.core.platform


/** [LlamaBridge.updateGenerateParams] gpuLayers value that keeps the platform's own default. */
const val GPU_LAYERS_PLATFORM_DEFAULT: Int = -2

@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
expect object LlamaBridge {
    fun getModelPath(modelFileName: String): String

    fun initEmbedModel(modelPath: String): Boolean

    fun embed(input: String): FloatArray

    fun initGenerateModel(modelPath: String): Boolean

    /** One-shot generation: starts a fresh KV state (like today). */
    fun generate(prompt: String): String

    fun generateWithContext(systemPrompt: String, contextBlock: String, userPrompt: String): String

    fun generateJson(prompt: String, jsonSchema: String? = null): String

    fun generateJsonWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null
    ): String

    fun generateStream(prompt: String, callback: GenStream)

    fun generateStreamWithContext(systemPrompt: String, contextBlock: String, userPrompt: String, callback: GenStream)

    fun generateJsonStream(prompt: String, jsonSchema: String? = null, callback: GenStream)

    fun generateJsonStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null,
        callback: GenStream
    )

    fun generateWithContextStream(
        system: String,
        context: String,
        user: String,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    )

    // ===================== KV session (state) support =====================
    /** Clears KV/session state but keeps the model/context loaded. */
    fun sessionReset(): Boolean

    /**
     * Saves KV/session state to a file path. Restore it with [sessionLoad] for the same model and
     * context settings; anything else fails to load. On WASM [path] is an IndexedDB key and the
     * call only queues the work, see the WASM implementation.
     */
    fun sessionSave(path: String): Boolean

    /**
     * Loads KV/session state from a file path. On failure the session is cleared. Later
     * [generateContinueStream] calls reuse the longest prefix shared with the restored tokens, so
     * edited history is re-decoded from the first difference.
     */
    fun sessionLoad(path: String): Boolean

    /**
     * Continues generation using the existing KV cache.
     * If no session exists yet, behavior is equivalent to a fresh generate().
     */
    fun generateContinue(prompt: String): String

    /**
     * Streaming variant of [generateContinue]: appends [prompt] on top of the KV cache
     * restored by [sessionLoad] (or accumulated by prior generate calls) and streams tokens
     * via [callback]. Falls back to a fresh [generateStream] when no session is active.
     */
    fun generateContinueStream(prompt: String, callback: GenStream)

    /**
     * Returns the value of the "general.finetune" GGUF metadata key, or null if absent.
     * Typical values: "instruct", "chat". A value of "base" (or null) indicates a base model
     * that is not instruction-tuned and may produce poor results in chat/tool-call pipelines.
     */
    fun getModelFinetuneType(): String?

    /**
     * Returns the chat template string embedded in the loaded GGUF model, or null if unavailable.
     */
    fun getModelChatTemplate(): String?

    /**
     * Renders [messages] (list of role to content pairs) into a prompt string using the model's
     * own embedded chat template. Pass [addAssistantPrefix] = true when starting a new generation.
     * Returns null if the model is not loaded or the template is unavailable.
     */
    fun applyChatTemplate(messages: List<Pair<String, String>>, addAssistantPrefix: Boolean): String?

    /**
     * Create a new independent inference session backed by the already-loaded generate model.
     * Returns null if the model is not yet loaded.
     * Each session has its own KV cache, so multiple sessions may run concurrently.
     * [name] is a human-readable label stored on the session for display purposes.
     */
    fun createSession(name: String = ""): LlamaSession?

    /**
     * Load the same GGUF as the trunk model a second time as an MTP (Multi-Token Prediction)
     * head context.  Must be called after [initGenerateModel].
     *
     * The MTP head enables speculative drafting: on each trunk decode step the MTP head predicts
     * up to [draftLen] extra tokens which are verified by the trunk in a single batch, giving a
     * throughput boost with no quality loss on supporting models (e.g. Qwen3.5, GLM-4).
     *
     * @param modelPath Path to the same .gguf used for generation (MTP layers are embedded in it).
     * @param draftLen  Maximum draft tokens per step (1–8 recommended).  Pass 0 for default (3).
     * @return true on success, false if the model has no MTP layers or loading fails.
     */
    fun initMtp(modelPath: String, draftLen: Int = 3): Boolean

    /**
     * Release MTP resources.  Generation continues normally using the trunk model only.
     */
    fun shutdownMtp()

    // ===================== LoRA adapters =====================

    /**
     * Loads a LoRA adapter (GGUF, e.g. exported by Unsloth or llama.cpp's `convert_lora_to_gguf.py`)
     * and applies it on top of the loaded generate model. Must be called after [initGenerateModel].
     * The adapter must have been trained for the same base model that is loaded.
     *
     * Adapters can be stacked; each keeps its own [scale]. Loading, rescaling or unloading an
     * adapter clears cached KV state (the main context and every [LlamaSession]), because the cache
     * was computed with the previous weights. Calls wait for running generations to stop first.
     * Adapters are dropped automatically when the model is reloaded or shut down.
     *
     * @param path  Path to the adapter `.gguf`.
     * @param scale Strength of the adapter, 1.0 = as trained. 0.0 loads it disabled.
     * @return A handle (>= 1) for the other LoRA calls, or -1 on failure (no model loaded,
     *         file missing/invalid, or adapter trained for a different base model).
     *         On WASM the load runs in the worker, so the handle is returned at once and a failed load only
     *         shows later (the handle stops working). [path] is an IndexedDB key there: the adapter must be
     *         downloaded first, like a model.
     */
    fun loadLoraAdapter(path: String, scale: Float = 1.0f): Int

    /** Changes the strength of a loaded adapter. `0f` disables it without unloading, so it can be swapped back cheaply. */
    fun setLoraAdapterScale(handle: Int, scale: Float): Boolean

    /** Detaches and frees a loaded adapter. Returns false if [handle] is unknown. */
    fun unloadLoraAdapter(handle: Int): Boolean

    /** Detaches and frees every loaded adapter, returning to the plain base model. */
    fun clearLoraAdapters()

    fun shutdown()

    fun nativeCancelGenerate()

    /**
     * Sets the generation parameters. [gpuLayers] takes effect on the next model load;
     * [GPU_LAYERS_PLATFORM_DEFAULT] keeps the platform default.
     */
    fun updateGenerateParams(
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
        gpuLayers: Int = GPU_LAYERS_PLATFORM_DEFAULT,
    )
}

interface GenStream {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}
