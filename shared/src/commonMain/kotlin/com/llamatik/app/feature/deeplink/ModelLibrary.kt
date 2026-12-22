package com.llamatik.app.feature.deeplink

import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.model.ModelSource
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.feature.chatbot.model.isSplit
import com.llamatik.app.feature.chatbot.usecases.GetModelsUseCase
import com.llamatik.app.platform.ModelStorage
import com.llamatik.app.platform.localFileExists
import com.llamatik.app.platform.migrateModelPathIfNeeded

/**
 * The part of the app's model store that importing from Hugging Face needs. It is the same store the model
 * screens use ([GetModelsUseCase]); the interface only keeps the import logic free of file-system calls.
 */
interface ModelLibrary {
    /** Every model the app lists: the catalog and the ones added from a link or a file. */
    fun knownModels(): List<LlamaModel>

    fun isDownloaded(model: LlamaModel): Boolean

    /**
     * A download finished at [downloadedPath]: keeps the file where models live, remembers where it is, and,
     * for a model that was not in the list, adds it. Returns the final path.
     */
    fun add(model: LlamaModel, category: ModelCategory, downloadedPath: String): String
}

class AppModelLibrary(private val models: GetModelsUseCase) : ModelLibrary {

    override fun knownModels(): List<LlamaModel> =
        models.getDefaultGenerateModels().getOrNull().orEmpty() +
            models.getDefaultEmbedModels().getOrNull().orEmpty() +
            models.getCustomUrlModels().getOrNull().orEmpty().map { it.first }

    override fun isDownloaded(model: LlamaModel): Boolean {
        val saved = models.getSavedModelPath(model.name)
        if (saved.isEmpty() || !localFileExists(saved)) return false
        // A split model works only with every file.
        return !model.isSplit || (ModelStorage.isSupported && SplitGguf.shardPaths(saved).all { ModelStorage.exists(it) })
    }

    /** The same bookkeeping as the "Download from URL" flow. */
    override fun add(model: LlamaModel, category: ModelCategory, downloadedPath: String): String {
        val persisted = migrateModelPathIfNeeded(model.name, downloadedPath)
        models.saveModelPath(model.name, persisted)
        if (model.source == ModelSource.CustomUrlDownload) {
            models.saveCustomUrlModel(model.copy(localPath = persisted, fileName = persisted), category)
        }
        return persisted
    }
}
