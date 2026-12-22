package com.llamatik.app.feature.deeplink

import co.touchlab.kermit.Logger
import com.llamatik.app.feature.chatbot.download.DownloadEvent
import com.llamatik.app.feature.chatbot.download.ModelDownloadOrchestrator
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ImportStatus {
    data class Running(val percent: Int) : ImportStatus
    data class Finished(val localPath: String) : ImportStatus
    data class Failed(val message: String?) : ImportStatus
}

data class ImportDownload(val model: LlamaModel, val category: ModelCategory, val status: ImportStatus)

/** A model that finished downloading; [model] has its [LlamaModel.localPath] set. */
data class ImportedModel(val model: LlamaModel, val category: ModelCategory)

/**
 * Downloads for models chosen from a Hugging Face link. They belong to the app, not to the import screen, so
 * they go on when the screen is closed, like a download started from the models screen.
 *
 * It uses the existing [ModelDownloadOrchestrator] and the same bookkeeping as "Download from URL"
 * ([ModelLibrary.add]). The model lists that are on screen learn about progress through [downloads] and
 * about a finished model through [completed]; [requestLoad] asks the chat to load one.
 */
class ModelImports(
    private val orchestrator: ModelDownloadOrchestrator,
    private val library: ModelLibrary,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val _downloads = MutableStateFlow<Map<String, ImportDownload>>(emptyMap())

    /** By download address. A finished or failed one stays until the same model is downloaded again. */
    val downloads: StateFlow<Map<String, ImportDownload>> = _downloads.asStateFlow()

    private val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())

    private val _completed = MutableSharedFlow<ImportedModel>(extraBufferCapacity = 16)
    val completed: SharedFlow<ImportedModel> = _completed.asSharedFlow()

    // A request is handed to exactly one listener: loading the same model twice would waste memory.
    private val loadRequests = Channel<ImportedModel>(Channel.UNLIMITED)
    val loads: Flow<ImportedModel> = loadRequests.receiveAsFlow()

    fun isRunning(model: LlamaModel): Boolean = _downloads.value[model.url]?.status is ImportStatus.Running

    /** Starts the download unless this model is already downloading. Returns whether it started. */
    fun start(model: LlamaModel, category: ModelCategory): Boolean {
        var claimed = false
        _downloads.update { current ->
            if (current[model.url]?.status is ImportStatus.Running) {
                claimed = false
                current
            } else {
                claimed = true
                current + (model.url to ImportDownload(model, category, ImportStatus.Running(0)))
            }
        }
        if (!claimed) return false

        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) { run(model, category) }
        jobs.update { it + (model.url to job) }
        job.start()
        return true
    }

    /** Stops the download; the model is not added to the list. */
    fun cancel(model: LlamaModel) {
        jobs.value[model.url]?.cancel()
        jobs.update { it - model.url }
        orchestrator.cancel(model)
        _downloads.update { it - model.url }
    }

    fun requestLoad(imported: ImportedModel) {
        loadRequests.trySend(imported)
    }

    private suspend fun run(model: LlamaModel, category: ModelCategory) {
        try {
            orchestrator.download(model).collect { event ->
                when (event) {
                    is DownloadEvent.Progress -> set(model, category, ImportStatus.Running(event.percent))
                    is DownloadEvent.Completed -> {
                        val path = library.add(model, category, event.localPath)
                        set(model, category, ImportStatus.Finished(path))
                        _completed.emit(ImportedModel(model.copy(localPath = path, fileName = path), category))
                    }
                    is DownloadEvent.Failed -> set(model, category, ImportStatus.Failed(event.message))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "Import download failed for ${model.name}" }
            set(model, category, ImportStatus.Failed(e.message))
        } finally {
            jobs.update { it - model.url }
        }
    }

    private fun set(model: LlamaModel, category: ModelCategory, status: ImportStatus) {
        // A download that was cancelled has no entry any more and must not reappear.
        _downloads.update { current ->
            if (current[model.url] == null) current else current + (model.url to ImportDownload(model, category, status))
        }
    }
}
