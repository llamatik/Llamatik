package com.llamatik.app.feature.chatbot.repositories

import co.touchlab.kermit.Logger
import com.llamatik.app.feature.chatbot.model.AgentSupport
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.model.ModelFile
import com.llamatik.app.feature.chatbot.model.ModelSource
import com.llamatik.app.feature.chatbot.model.SdCapability
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.feature.chatbot.model.allFiles
import com.llamatik.app.feature.chatbot.utils.Gemma3
import com.llamatik.app.feature.chatbot.utils.Llama3Instruct
import com.llamatik.app.feature.chatbot.utils.Plain
import com.llamatik.app.feature.chatbot.utils.QwenChat
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.platform.LlamatikTempFile
import com.llamatik.app.platform.ModelStorage
import com.llamatik.app.platform.PlatformInfo
import com.llamatik.app.platform.ServiceClient
import com.llamatik.app.platform.addBytesToFile
import com.llamatik.app.platform.writeToFile
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val DEFAULT_BUFFER_SIZE: Int = 64 * 1024
private const val BYTES_PER_MB = 1_000_000L
private const val USER_IMPORTED_MODELS_KEY = "llamatik_user_imported_models_v1"
private const val USER_CUSTOM_URL_MODELS_KEY = "llamatik_custom_url_models_v1"
private const val LAST_GENERATE_MODEL_KEY = "llamatik_last_generate_model_v1"

@Serializable
private data class PersistedImportedModel(
    val name: String,
    @SerialName("local_path") val localPath: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    val quantization: String? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    @SerialName("created_at") val createdAtEpochMs: Long? = null,
)

@Serializable
private data class ImportedModelStore(
    val models: List<PersistedImportedModel> = emptyList(),
)

@Serializable
private data class PersistedExtraFile(
    val url: String,
    @SerialName("size_mb") val sizeMb: Int = 0,
)

@Serializable
private data class PersistedCustomUrlModel(
    val name: String,
    val url: String,
    val category: String,
    @SerialName("local_path") val localPath: String? = null,
    // Known for models imported from Hugging Face; 0 for ones added by pasting a link.
    @SerialName("size_mb") val sizeMb: Int = 0,
    // The other files of a split model (the url is the first shard).
    @SerialName("extra_files") val extraFiles: List<PersistedExtraFile> = emptyList(),
)

@Serializable
private data class CustomUrlModelStore(
    val models: List<PersistedCustomUrlModel> = emptyList(),
)

/** New catalog name -> the name it was stored under before it was renamed (see getSavedModelPath). */
private val LEGACY_MODEL_NAMES = mapOf(
    "Qwen 2.5 1.5B Instruct Q2 K" to "Qwen 2.5 5B Instruct",
)

class ModelsRepository(private val service: ServiceClient) {
    val localization = getCurrentLocalization()

    /**
     * Downloads [url] into a persistent local store.
     *
     * - Native targets: uses LlamatikTempFile appendBytes() (filesystem-backed).
     * - Web/WASM: writes directly to IndexedDB via suspend addBytesToFile(), awaiting each chunk.
     *
     * NOTE:
     * On WASM, returning LlamatikTempFile is mostly for API compatibility. The persisted content
     * is written under [fileName] key (your wasm writeToFile/addBytesToFile actuals).
     */
    suspend fun downloadFileAndSave(
        url: String,
        fileName: String,
        onProgress: ((downloaded: Long, total: Long) -> Unit)? = null
    ): LlamatikTempFile {
        var file = LlamatikTempFile(fileName)

        // A connection that breaks part way is resumed from the bytes already written (see downloadResumable).
        val sink = if (PlatformInfo.isWasm) {
            object : DownloadSink {
                // IMPORTANT: suspend + await the IndexedDB write
                override suspend fun append(bytes: ByteArray) = bytes.addBytesToFile(fileName)

                // overwrite/reset any previous partial file for this name
                override suspend fun reset() = ByteArray(0).writeToFile(fileName)
            }.also { it.reset() }
        } else {
            object : DownloadSink {
                override suspend fun append(bytes: ByteArray) = file.appendBytes(bytes)

                override suspend fun reset() {
                    runCatching { file.delete(file.absolutePath()) }
                    file = LlamatikTempFile(fileName)
                }
            }
        }

        try {
            Logger.d("${localization.downloading} $url")
            service.httpClient.downloadResumable(url, sink, onProgress = onProgress)
            if (!PlatformInfo.isWasm) file.close()
            Logger.d(localization.downloadFinished)
            return file
        } catch (e: CancellationException) {
            Logger.d(e) { "Download cancelled for $url" }
            runCatching { file.delete(file.absolutePath()) }
            throw e
        } catch (t: Throwable) {
            Logger.e(t) { "Download failed for $url" }
            runCatching { file.delete(file.absolutePath()) }
            throw t
        }
    }

    /**
     * Downloads every file of a split model into a folder of its own in the models folder, keeping the
     * original file names: the engine loads the first shard and finds the others next to it by name.
     * Returns the path of the first shard.
     *
     * Each file carries on from what an earlier run left (see [downloadResumable]), so a long download
     * that is interrupted or cancelled does not start again from zero, and a file that is already complete
     * is not fetched again. [onProgress] gets whole percents of all the files together.
     */
    suspend fun downloadSplitModel(model: LlamaModel, onProgress: ((percent: Int) -> Unit)? = null): String {
        check(ModelStorage.isSupported) { "Models made of several files cannot be downloaded on this platform" }
        val root = checkNotNull(ModelStorage.modelsDirectory()) { "No models folder" }
        val files = model.allFiles
        val folder = "$root/${SplitGguf.folderName(model.name)}"
        return service.httpClient.downloadSplitFiles(files, folder, onProgress)
    }

    fun getDefaultGenerateModels(): List<LlamaModel> {
        return listOf(
            LlamaModel(
                name = "Gemma 3 1B Instruct Q4 KM",
                multilingual = false,
                sizeMb = 806,
                url = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf?download=true",
                template = Gemma3,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Basic,
            ),
            LlamaModel(
                name = "Gemma 3 270M Instruct Q8_0",
                multilingual = true,
                sizeMb = 292,
                url = "https://huggingface.co/ggml-org/gemma-3-270m-it-GGUF/resolve/main/gemma-3-270m-it-Q8_0.gguf?download=true",
                template = Gemma3,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "Qwen 3 1.7B Q8",
                multilingual = true,
                sizeMb = 1830,
                url = "https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q8_0.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "SmolVLM 256M Instruct",
                multilingual = false,
                sizeMb = 175,
                url = "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/SmolVLM-256M-Instruct-Q8_0.gguf?download=true",
                template = Plain,
                systemPrompt = localization.smolVLM256SystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "SmolVLM 500M Instruct",
                multilingual = false,
                sizeMb = 437,
                url = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf?download=true",
                template = Plain,
                systemPrompt = localization.smolVLM500SystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "Qwen 2.5 1.5B Instruct Q2 K",
                multilingual = true,
                sizeMb = 753,
                url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q2_k.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "Phi-1_5 Q2 K",
                multilingual = false,
                sizeMb = 613,
                url = "https://huggingface.co/TKDKid1000/phi-1_5-GGUF/resolve/main/phi-1_5-Q2_K.gguf?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            LlamaModel(
                name = "Llama 3.2 1B Instruct Q2 K",
                multilingual = true,
                sizeMb = 581,
                url = "https://huggingface.co/unsloth/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q2_K.gguf?download=true",
                template = Llama3Instruct,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.NotSuitable,
            ),
            // Qwen 2.5 Instruct: answers directly (no reasoning block) and was trained for tool calling and
            // JSON output. Q4 or better; the Q2 entry above is too compressed to keep a strict format.
            // (A 3B model was removed: it is under the Qwen Research License, which restricts commercial use.)
            LlamaModel(
                name = "Qwen 2.5 1.5B Instruct Q8_0",
                multilingual = true,
                sizeMb = 1895,
                url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q8_0.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Basic,
                license = "Apache-2.0",
            ),
            LlamaModel(
                name = "Qwen 2.5 1.5B Instruct Q4 KM",
                multilingual = true,
                sizeMb = 1117,
                url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Basic,
                license = "Apache-2.0",
            ),
            // Larger Apache-2.0 models for devices with the memory for them (see ModelChooser). Single-file
            // quantizations only: the downloader does not handle split GGUF files.
            LlamaModel(
                name = "Qwen 3 4B Instruct 2507 Q4 KM",
                multilingual = true,
                sizeMb = 2497,
                url = "https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF/resolve/main/Qwen3-4B-Instruct-2507-Q4_K_M.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Recommended,
                license = "Apache-2.0",
            ),
            // The official Qwen repositories split the larger models into several files (see SplitGguf).
            LlamaModel(
                name = "Qwen 2.5 7B Instruct Q4 KM",
                multilingual = true,
                sizeMb = 4683,
                url = "https://huggingface.co/Qwen/Qwen2.5-7B-Instruct-GGUF/resolve/main/qwen2.5-7b-instruct-q4_k_m-00001-of-00002.gguf?download=true",
                extraFiles = listOf(
                    ModelFile("https://huggingface.co/Qwen/Qwen2.5-7B-Instruct-GGUF/resolve/main/qwen2.5-7b-instruct-q4_k_m-00002-of-00002.gguf?download=true", 690),
                ),
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Recommended,
                license = "Apache-2.0",
            ),
            LlamaModel(
                name = "Qwen 2.5 14B Instruct Q4 KM",
                multilingual = true,
                sizeMb = 8988,
                url = "https://huggingface.co/Qwen/Qwen2.5-14B-Instruct-GGUF/resolve/main/qwen2.5-14b-instruct-q4_k_m-00001-of-00003.gguf?download=true",
                extraFiles = listOf(
                    ModelFile("https://huggingface.co/Qwen/Qwen2.5-14B-Instruct-GGUF/resolve/main/qwen2.5-14b-instruct-q4_k_m-00002-of-00003.gguf?download=true", 3989),
                    ModelFile("https://huggingface.co/Qwen/Qwen2.5-14B-Instruct-GGUF/resolve/main/qwen2.5-14b-instruct-q4_k_m-00003-of-00003.gguf?download=true", 1007),
                ),
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Recommended,
                license = "Apache-2.0",
            ),
            LlamaModel(
                name = "Qwen 3 30B A3B Instruct 2507 Q4 KM",
                multilingual = true,
                sizeMb = 18557,
                url = "https://huggingface.co/unsloth/Qwen3-30B-A3B-Instruct-2507-GGUF/resolve/main/Qwen3-30B-A3B-Instruct-2507-Q4_K_M.gguf?download=true",
                template = QwenChat,
                systemPrompt = localization.defaultSystemPrompt.trimIndent(),
                agentSupport = AgentSupport.Recommended,
                license = "Apache-2.0",
            ),
        )
    }

    fun getDefaultEmbedModels(): List<LlamaModel> {
        return listOf(
            LlamaModel(
                name = "Nomic Embed Text v1.5 Q4",
                multilingual = false,
                sizeMb = 77,
                url = "https://huggingface.co/nomic-ai/nomic-embed-text-v1.5-GGUF/resolve/main/nomic-embed-text-v1.5.Q4_0.gguf?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
        )
    }

    fun getDefaultSTTModel(): List<LlamaModel> {
        return listOf(
            LlamaModel(
                name = "Whisper Base q8_0",
                multilingual = true,
                sizeMb = 82,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q8_0.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
            LlamaModel(
                name = "Whisper Base",
                multilingual = true,
                sizeMb = 148,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
            LlamaModel(
                name = "Whisper Tiny",
                multilingual = true,
                sizeMb = 78,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
            LlamaModel(
                name = "Whisper Tiny q8_0",
                multilingual = true,
                sizeMb = 44,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q8_0.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
            LlamaModel(
                name = "Whisper Small q8_0",
                multilingual = true,
                sizeMb = 264,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q8_0.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
            LlamaModel(
                name = "Whisper Medium q8_0",
                multilingual = true,
                sizeMb = 823,
                url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium-q8_0.bin?download=true",
                template = Plain,
                systemPrompt = localization.defaultSystemPrompt.trimIndent()
            ),
        )
    }

    fun getDefaultVlmModels(): List<LlamaModel> {
        return listOf(
            LlamaModel(
                name = "SmolVLM 256M Instruct (Vision)",
                multilingual = false,
                sizeMb = 175,
                url = "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/SmolVLM-256M-Instruct-Q8_0.gguf?download=true",
                template = Plain,
                systemPrompt = localization.smolVLM256SystemPrompt.trimIndent(),
                mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-256M-Instruct-f16.gguf?download=true",
                mmprojSizeMb = 90,
            ),
            LlamaModel(
                name = "SmolVLM 500M Instruct (Vision)",
                multilingual = false,
                sizeMb = 437,
                url = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf?download=true",
                template = Plain,
                systemPrompt = localization.smolVLM500SystemPrompt.trimIndent(),
                mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-500M-Instruct-f16.gguf?download=true",
                mmprojSizeMb = 170,
            ),
        )
    }

    fun getDefaultStableDiffusionModels(): List<LlamaModel> {
        return listOf(
            // ── Image generation ──────────────────────────────────────────────
            LlamaModel(
                name = "Stable Diffusion v1.5 Q4_0",
                sizeMb = 1750,
                url = "https://huggingface.co/gpustack/stable-diffusion-v1-5-GGUF/resolve/main/stable-diffusion-v1-5-Q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Image,
                mobileSuitability = 4,
            ),
            LlamaModel(
                name = "SD Turbo v2.1 Q4_0",
                sizeMb = 2190,
                url = "https://huggingface.co/gpustack/stable-diffusion-v2-1-turbo-GGUF/resolve/main/stable-diffusion-v2-1-turbo_Q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Image,
                mobileSuitability = 3,
            ),
            LlamaModel(
                name = "DreamShaper 8 LCM Q4_0",
                sizeMb = 1600,
                url = "https://huggingface.co/haven-ai-companion/dreamshaper8-lcm-gguf/resolve/main/DreamShaper8_LCM_q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Image,
                mobileSuitability = 4,
            ),
            LlamaModel(
                name = "DreamShaper XL v2 Turbo Q4_K_S",
                sizeMb = 2800,
                url = "https://huggingface.co/off-grid-ai/dreamshaper-xl-v2-turbo-GGUF/resolve/main/dreamshaper-xl-v2-turbo-Q4_K_S.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Image,
                mobileSuitability = 3,
            ),
            // ── Video generation (requires VAE + T5 text encoder companion files) ─────
            LlamaModel(
                name = "Wan 2.1 T2V 1.3B Q4_0",
                sizeMb = 866,
                url = "https://huggingface.co/samuelchristlie/Wan2.1-T2V-1.3B-GGUF/resolve/main/Wan2.1-T2V-1.3B-Q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Video,
                mobileSuitability = 3,
                vaeUrl = "https://huggingface.co/Comfy-Org/Wan_2.1_ComfyUI_repackaged/resolve/main/split_files/vae/wan_2.1_vae.safetensors?download=true",
                vaeSizeMb = 243,
                t5xxlUrl = "https://huggingface.co/city96/umt5-xxl-encoder-gguf/resolve/main/umt5-xxl-encoder-Q4_K_M.gguf?download=true",
                t5xxlSizeMb = 3487,
            ),
            LlamaModel(
                name = "Wan 2.2 TI2V 5B Q4_0",
                sizeMb = 3030,
                url = "https://huggingface.co/QuantStack/Wan2.2-TI2V-5B-GGUF/resolve/main/Wan2.2-TI2V-5B-Q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.ImageAndVideo,
                mobileSuitability = 2,
                vaeUrl = "https://huggingface.co/Comfy-Org/Wan_2.2_ComfyUI_Repackaged/resolve/main/split_files/vae/wan2.2_vae.safetensors?download=true",
                vaeSizeMb = 430,
                t5xxlUrl = "https://huggingface.co/city96/umt5-xxl-encoder-gguf/resolve/main/umt5-xxl-encoder-Q4_K_M.gguf?download=true",
                t5xxlSizeMb = 3487,
            ),
            LlamaModel(
                name = "Wan 2.1 I2V 14B 480P Q4_0",
                sizeMb = 10200,
                url = "https://huggingface.co/city96/Wan2.1-I2V-14B-480P-gguf/resolve/main/wan2.1-i2v-14b-480p-Q4_0.gguf?download=true",
                template = Plain,
                sdCapability = SdCapability.Video,
                mobileSuitability = 1,
                vaeUrl = "https://huggingface.co/Comfy-Org/Wan_2.1_ComfyUI_repackaged/resolve/main/split_files/vae/wan_2.1_vae.safetensors?download=true",
                vaeSizeMb = 243,
                t5xxlUrl = "https://huggingface.co/city96/umt5-xxl-encoder-gguf/resolve/main/umt5-xxl-encoder-Q4_K_M.gguf?download=true",
                t5xxlSizeMb = 3487,
                clipVisionUrl = "https://huggingface.co/Comfy-Org/Wan_2.1_ComfyUI_repackaged/resolve/main/split_files/clip_vision/clip_vision_h.safetensors?download=true",
                clipVisionSizeMb = 600,
            ),
        )
    }

    fun getSavedModelPath(modelName: String): String {
        val settings = Settings()
        val current = settings.getString(modelName, "")
        if (current.isNotEmpty()) return current
        // Catalog entries that were renamed keep their downloaded file: move the path stored under the old name.
        val legacyName = LEGACY_MODEL_NAMES[modelName] ?: return ""
        val legacyPath = settings.getString(legacyName, "")
        if (legacyPath.isNotEmpty()) {
            settings.putString(modelName, legacyPath)
            settings.remove(legacyName)
        }
        return legacyPath
    }

    /** The generation model the user last loaded, so the same one is loaded again after a restart. */
    fun getLastGenerateModelName(): String = Settings().getString(LAST_GENERATE_MODEL_KEY, "")

    fun saveLastGenerateModelName(modelName: String) {
        Settings().putString(LAST_GENERATE_MODEL_KEY, modelName)
    }

    fun saveModelPath(modelName: String, modelPath: String) {
        Settings().putString(modelName, modelPath)
    }

    fun deleteModelPath(modelName: String) {
        val settings = Settings()
        settings.remove(modelName)
        LEGACY_MODEL_NAMES[modelName]?.let { settings.remove(it) }
    }

    // ---- User-imported model persistence ----

    private val importedJson = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun getImportedModels(): List<LlamaModel> {
        val raw = Settings().getString(USER_IMPORTED_MODELS_KEY, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            importedJson.decodeFromString(ImportedModelStore.serializer(), raw).models
                .map { it.toLlamaModel() }
        }.getOrElse { emptyList() }
    }

    fun saveImportedModel(model: LlamaModel) {
        require(model.source == ModelSource.UserImported) { "Only UserImported models may be saved here." }
        val store = readImportedStore()
        val updated = store.models
            .filterNot { it.name == model.name }
            .toMutableList()
            .apply { add(model.toPersistedImportedModel()) }
        writeImportedStore(ImportedModelStore(updated))
        saveModelPath(model.name, model.localPath ?: "")
    }

    fun deleteImportedModel(modelName: String) {
        val store = readImportedStore()
        writeImportedStore(ImportedModelStore(store.models.filterNot { it.name == modelName }))
        deleteModelPath(modelName)
    }

    private fun readImportedStore(): ImportedModelStore {
        val raw = Settings().getString(USER_IMPORTED_MODELS_KEY, "")
        if (raw.isBlank()) return ImportedModelStore()
        return runCatching {
            importedJson.decodeFromString(ImportedModelStore.serializer(), raw)
        }.getOrElse { ImportedModelStore() }
    }

    private fun writeImportedStore(store: ImportedModelStore) {
        Settings().putString(USER_IMPORTED_MODELS_KEY, importedJson.encodeToString(ImportedModelStore.serializer(), store))
    }

    // ---- Custom URL model persistence ----

    fun getCustomUrlModels(): List<Pair<LlamaModel, ModelCategory>> {
        val raw = Settings().getString(USER_CUSTOM_URL_MODELS_KEY, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            importedJson.decodeFromString(CustomUrlModelStore.serializer(), raw).models
                .mapNotNull { persisted ->
                    val category = ModelCategory.fromKey(persisted.category) ?: return@mapNotNull null
                    val model = LlamaModel(
                        name = persisted.name,
                        url = persisted.url,
                        sizeMb = persisted.sizeMb,
                        extraFiles = persisted.extraFiles.map { ModelFile(it.url, it.sizeMb) },
                        localPath = persisted.localPath,
                        // A blank URL marks a local file referenced in place (never downloaded).
                        source = if (persisted.url.isBlank()) ModelSource.UserImported else ModelSource.CustomUrlDownload,
                    )
                    model to category
                }
        }.getOrElse { emptyList() }
    }

    fun saveCustomUrlModel(model: LlamaModel, category: ModelCategory) {
        val store = readCustomUrlStore()
        val updated = store.models
            .filterNot { it.name == model.name }
            .toMutableList()
            .apply {
                add(
                    PersistedCustomUrlModel(
                        name = model.name,
                        url = model.url,
                        category = category.key,
                        localPath = model.localPath,
                        sizeMb = model.sizeMb,
                        extraFiles = model.extraFiles.map { PersistedExtraFile(it.url, it.sizeMb) },
                    ),
                )
            }
        writeCustomUrlStore(CustomUrlModelStore(updated))
    }

    fun updateCustomUrlModelPath(modelName: String, localPath: String?) {
        val store = readCustomUrlStore()
        val updated = store.models.map { persisted ->
            if (persisted.name == modelName) persisted.copy(localPath = localPath) else persisted
        }
        writeCustomUrlStore(CustomUrlModelStore(updated))
    }

    fun deleteCustomUrlModel(modelName: String) {
        val store = readCustomUrlStore()
        writeCustomUrlStore(CustomUrlModelStore(store.models.filterNot { it.name == modelName }))
        deleteModelPath(modelName)
    }

    private fun readCustomUrlStore(): CustomUrlModelStore {
        val raw = Settings().getString(USER_CUSTOM_URL_MODELS_KEY, "")
        if (raw.isBlank()) return CustomUrlModelStore()
        return runCatching {
            importedJson.decodeFromString(CustomUrlModelStore.serializer(), raw)
        }.getOrElse { CustomUrlModelStore() }
    }

    private fun writeCustomUrlStore(store: CustomUrlModelStore) {
        Settings().putString(USER_CUSTOM_URL_MODELS_KEY, importedJson.encodeToString(CustomUrlModelStore.serializer(), store))
    }
}

private fun PersistedImportedModel.toLlamaModel() = LlamaModel(
    name = name,
    url = "",
    sizeMb = sizeBytes?.let { (it / 1_048_576).toInt() } ?: 0,
    localPath = localPath,
    source = ModelSource.UserImported,
    displayName = displayName,
    sizeBytes = sizeBytes,
    quantization = quantization,
    importedContextLength = contextLength,
    createdAtEpochMs = createdAtEpochMs,
)

private fun LlamaModel.toPersistedImportedModel() = PersistedImportedModel(
    name = name,
    localPath = localPath ?: "",
    displayName = displayName,
    sizeBytes = sizeBytes,
    quantization = quantization,
    contextLength = importedContextLength,
    createdAtEpochMs = createdAtEpochMs,
)
