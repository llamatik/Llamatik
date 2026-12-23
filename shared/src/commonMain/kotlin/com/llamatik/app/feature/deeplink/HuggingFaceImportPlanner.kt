package com.llamatik.app.feature.deeplink

import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.model.ModelChooser
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.platform.DeviceProfile

/** One thing the user can download from a repository: a GGUF file, or all the shards of a split one. */
data class GgufOption(
    /** Path of the file in the repository; for a split model, of its first shard (the one that is loaded). */
    val path: String,
    val fileName: String,
    val quantization: String?,
    /** Every file of the option in order; one for a plain model. */
    val files: List<HuggingFaceFile>,
    val sizeMb: Int,
    /** Whether it fits this device's memory and disk; null when that is not known. */
    val fits: Boolean?,
) {
    val isSplit: Boolean get() = files.size > 1
}

enum class ImportRejection {
    /** The repository has no GGUF files the app can run. */
    NoGgufFiles,

    /** The file named in the link is not in the repository. */
    FileNotFound,

    /** The file is there but is not a model the app can run on its own (a vision projector, an imatrix, half of a split model). */
    FileNotSupported,

    /** A kind of model the app does not import yet (image, video or speech models). */
    UnsupportedKind,
}

sealed interface ImportPlan {
    data class Ready(
        val repository: HuggingFaceRepository,
        val category: ModelCategory,
        val options: List<GgufOption>,
        /** Path of the option chosen at first: the file from the link, or the best fit for the device. */
        val selectedPath: String,
        /** The link named the file, so the user is confirming rather than choosing. */
        val fileWasRequested: Boolean,
    ) : ImportPlan

    data class Rejected(val reason: ImportRejection, val detail: String? = null) : ImportPlan
}

/**
 * Decides what an import request can do with a repository, without touching the network or the screen:
 * which GGUF files count, how split models are grouped, whether the requested file exists and can be run,
 * and which file to suggest when none was asked for.
 *
 * Only GGUF models for the llama.cpp engine are supported. The kind of model is decided in one place
 * ([categoryFor]) so image models can be added later without changing the rest.
 */
object HuggingFaceImportPlanner {

    private val unsupportedKinds = setOf(
        "text-to-image", "image-to-image", "text-to-video", "image-to-video", "text-to-speech",
        "automatic-speech-recognition", "audio-to-audio", "text-to-audio",
    )
    private val embeddingKinds = setOf("feature-extraction", "sentence-similarity")

    /** Quantizations in the order they are suggested: the usual balance of size and quality first. */
    private val preferredQuantizations = listOf("Q4_K_M", "Q5_K_M", "Q4_K_S", "Q6_K", "Q4_0", "Q8_0")

    private val quantizationPattern =
        Regex("""(?<![A-Za-z0-9])((?:IQ|Q)\d(?:_[A-Z0-9]+)*|BF16|F16|F32|MXFP4)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)

    fun categoryFor(pipelineTag: String?): ModelCategory? = when {
        pipelineTag in unsupportedKinds -> null
        pipelineTag in embeddingKinds -> ModelCategory.Embed
        else -> ModelCategory.Generate
    }

    fun quantizationOf(fileName: String): String? =
        quantizationPattern.findAll(fileName.removeSuffix(".gguf").removeSuffix(".GGUF")).lastOrNull()?.value?.uppercase()

    fun plan(repository: HuggingFaceRepository, request: HuggingFaceModelImportRequest, profile: DeviceProfile): ImportPlan {
        val category = categoryFor(repository.pipelineTag)
            ?: return ImportPlan.Rejected(ImportRejection.UnsupportedKind, repository.pipelineTag)

        val allGguf = repository.files.filter { it.path.endsWith(".gguf", ignoreCase = true) }
        if (allGguf.isEmpty()) return ImportPlan.Rejected(ImportRejection.NoGgufFiles)

        val options = optionsOf(allGguf, profile)
        val requested = request.filename

        if (requested != null) {
            val option = options.firstOrNull { option -> option.files.any { it.path == requested } }
            return when {
                option != null -> ImportPlan.Ready(repository, category, options, option.path, fileWasRequested = true)
                allGguf.any { it.path == requested } -> ImportPlan.Rejected(ImportRejection.FileNotSupported, requested)
                else -> ImportPlan.Rejected(ImportRejection.FileNotFound, requested)
            }
        }

        if (options.isEmpty()) return ImportPlan.Rejected(ImportRejection.NoGgufFiles)
        return ImportPlan.Ready(repository, category, options, suggestion(options).path, fileWasRequested = false)
    }

    /** The GGUF files that can be run by themselves, split models grouped, smallest first. */
    private fun optionsOf(gguf: List<HuggingFaceFile>, profile: DeviceProfile): List<GgufOption> {
        // A projector (the vision half of a multimodal model) and an importance matrix are not models.
        val usable = gguf.filterNot { file ->
            val name = file.path.substringAfterLast('/').lowercase()
            "mmproj" in name || "imatrix" in name
        }
        val singles = usable.filter { SplitGguf.parse(it.path.substringAfterLast('/')) == null }
        val shards = usable.mapNotNull { file ->
            SplitGguf.parse(file.path.substringAfterLast('/'))?.let { part -> file to part }
        }.groupBy { (file, part) -> Triple(file.path.substringBeforeLast('/', ""), part.prefix, part.count) }

        val fromSingles = singles.map { option(listOf(it), profile) }
        // A split model counts only when every shard 1 to N is present.
        val fromShards = shards.mapNotNull { (key, members) ->
            val ordered = members.sortedBy { it.second.index }
            if (ordered.map { it.second.index } != (1..key.third).toList()) null else option(ordered.map { it.first }, profile)
        }
        return (fromSingles + fromShards).sortedWith(compareBy({ it.sizeMb }, { it.path }))
    }

    private fun option(files: List<HuggingFaceFile>, profile: DeviceProfile): GgufOption {
        val sizeMb = (files.sumOf { it.sizeBytes } / BYTES_PER_MB).toInt()
        val first = files.first()
        val fileName = first.path.substringAfterLast('/')
        return GgufOption(
            path = first.path,
            fileName = fileName,
            quantization = quantizationOf(fileName),
            files = files,
            sizeMb = sizeMb,
            fits = ModelChooser.fits(profile, sizeMb),
        )
    }

    /** The preferred quantization that fits the device, else the largest that fits, else the smallest. */
    private fun suggestion(options: List<GgufOption>): GgufOption {
        val fitting = options.filter { it.fits == true }
        for (quantization in preferredQuantizations) {
            fitting.firstOrNull { it.quantization == quantization }?.let { return it }
        }
        return fitting.maxByOrNull { it.sizeMb } ?: options.first()
    }

    private const val BYTES_PER_MB = 1_000_000L
}
