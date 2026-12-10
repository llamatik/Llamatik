package com.llamatik.app.feature.chatbot.model

import com.llamatik.app.feature.chatbot.utils.Plain
import com.llamatik.app.feature.chatbot.utils.PromptTemplate

enum class ModelSource {
    BundledCatalog,
    DownloadedCatalog,
    UserImported,
    CustomUrlDownload,
}

enum class SdCapability {
    Image,
    Video,
    ImageAndVideo,
}

/**
 * How well a text model works as the agent (tools, web search): it has to answer in a strict JSON format.
 * Null means unknown, e.g. for imported or custom models.
 */
enum class AgentSupport {
    /** Follows the tool format reliably enough to use the agent day to day. */
    Recommended,

    /** Works for simple requests but often leaves the format, or struggles with several steps. */
    Basic,

    /** Too small, too compressed, or answers in a form the agent cannot read (e.g. reasoning blocks). */
    NotSuitable,
}

/** One file of a model that comes in several (see [LlamaModel.extraFiles]). */
data class ModelFile(val url: String, val sizeMb: Int)

data class LlamaModel(
    val name: String,
    val url: String,
    val sizeMb: Int,
    val fileName: String? = null,
    val localPath: String? = null,
    val template: PromptTemplate = Plain,
    val systemPrompt: String? = null,
    // VLM-specific: companion mmproj model required for multimodal inference
    val mmprojUrl: String? = null,
    val mmprojFileName: String? = null,
    val mmprojSizeMb: Int = 0,
    val mmprojLocalPath: String? = null,
    val source: ModelSource = ModelSource.BundledCatalog,
    val displayName: String? = null,
    val sizeBytes: Long? = null,
    val quantization: String? = null,
    val importedContextLength: Int? = null,
    val createdAtEpochMs: Long? = null,
    // SD-specific: what this model can generate (null = not an SD model or unknown)
    val sdCapability: SdCapability? = null,
    // Mobile suitability rating 1–4 stars (null = not rated / not applicable)
    val mobileSuitability: Int? = null,
    // Language coverage: true = multilingual, false = English-centric, null = unknown (imported/custom/not applicable)
    val multilingual: Boolean? = null,
    // How well this model works as the agent (null = unknown / not applicable)
    val agentSupport: AgentSupport? = null,
    // The other files of a split GGUF model. [url] is the first shard, the one that is loaded; the engine finds
    // the rest next to it by name, so all shards must be kept together with their original names.
    // [sizeMb] is the size of all of them.
    val extraFiles: List<ModelFile> = emptyList(),
    // License name, and whether it restricts commercial use (such models are never chosen as a default)
    val license: String? = null,
    val restrictedLicense: Boolean = false,
    // The model the app picked for this device (see ModelChooser)
    val recommendedForDevice: Boolean = false,
    // SD companion files for video models (VAE, T5 text encoder, CLIP vision)
    val vaeUrl: String? = null,
    val vaeSizeMb: Int = 0,
    val t5xxlUrl: String? = null,
    val t5xxlSizeMb: Int = 0,
    val clipVisionUrl: String? = null,
    val clipVisionSizeMb: Int = 0,
)

val LlamaModel.isVlm: Boolean get() = mmprojUrl != null

/** The model is made of several files. */
val LlamaModel.isSplit: Boolean get() = extraFiles.isNotEmpty()

/** Every file of the model in order, first shard first, with its own size. */
val LlamaModel.allFiles: List<ModelFile>
    get() = listOf(ModelFile(url, sizeMb - extraFiles.sumOf { it.sizeMb })) + extraFiles
val LlamaModel.isUserImported: Boolean get() = source == ModelSource.UserImported
val LlamaModel.totalSizeMb: Int get() = sizeMb + mmprojSizeMb + vaeSizeMb + t5xxlSizeMb + clipVisionSizeMb
