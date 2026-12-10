package com.llamatik.app.feature.deeplink

import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelFile
import com.llamatik.app.feature.chatbot.model.ModelSource
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.platform.DeviceProfile
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Why an import cannot go ahead; the screen turns each into a plain explanation. */
enum class ImportProblem {
    InvalidLink,
    NotFound,
    Gated,
    Private,
    Unavailable,
    NoGgufFiles,
    FileNotFound,
    FileNotSupported,
    UnsupportedKind,
}

/** What the app already has for the file being imported. */
sealed interface ExistingModel {
    data object None : ExistingModel

    /** Downloaded and ready. */
    data class Installed(val name: String) : ExistingModel

    /** In the model list, but the file has not been downloaded. */
    data class Listed(val name: String) : ExistingModel
}

sealed interface ImportUiState {
    data object Loading : ImportUiState
    data class Problem(val problem: ImportProblem, val detail: String? = null) : ImportUiState
    data class Review(val plan: ImportPlan.Ready, val selectedPath: String, val existing: ExistingModel) : ImportUiState
    data class Downloading(val modelName: String, val percent: Int) : ImportUiState
    data class Done(val modelName: String) : ImportUiState
    data class DownloadFailed(val message: String?) : ImportUiState
}

/**
 * Drives the import screen: looks the repository up, plans the import, and — only when the user confirms —
 * downloads through the same [ModelDownloadOrchestrator] and the same saved-path bookkeeping as "Download
 * from URL". Nothing is downloaded, and nothing is added to the model list, before that.
 *
 * The download belongs to the app ([ModelImports]), not to this screen: closing the screen leaves it running,
 * like a download started from the models screen, and opening the same link again shows its progress. Only
 * [cancelDownload] stops it.
 */
class HuggingFaceImportViewModel(
    private val request: HuggingFaceModelImportRequest,
    private val reader: HuggingFaceRepositoryReader,
    private val library: ModelLibrary,
    private val imports: ModelImports,
    private val profile: DeviceProfile,
) : ScreenModel {

    private val _state = MutableStateFlow<ImportUiState>(ImportUiState.Loading)
    val state: StateFlow<ImportUiState> = _state.asStateFlow()

    private var watching: Job? = null
    private var downloading: LlamaModel? = null
    private var imported: ImportedModel? = null

    // What was on screen when the download started, so cancelling goes back to it without asking again.
    private var reviewBeforeDownload: ImportUiState.Review? = null

    init {
        load()
    }

    fun load() {
        _state.value = ImportUiState.Loading
        screenModelScope.launch {
            _state.value = when (val lookup = reader.lookup(request.repositoryId)) {
                RepositoryLookup.NotFound -> ImportUiState.Problem(ImportProblem.NotFound)
                RepositoryLookup.Gated -> ImportUiState.Problem(ImportProblem.Gated)
                RepositoryLookup.Private -> ImportUiState.Problem(ImportProblem.Private)
                RepositoryLookup.Unavailable -> ImportUiState.Problem(ImportProblem.Unavailable)
                is RepositoryLookup.Found -> when (val plan = HuggingFaceImportPlanner.plan(lookup.repository, request, profile)) {
                    is ImportPlan.Rejected -> ImportUiState.Problem(
                        when (plan.reason) {
                            ImportRejection.NoGgufFiles -> ImportProblem.NoGgufFiles
                            ImportRejection.FileNotFound -> ImportProblem.FileNotFound
                            ImportRejection.FileNotSupported -> ImportProblem.FileNotSupported
                            ImportRejection.UnsupportedKind -> ImportProblem.UnsupportedKind
                        },
                        plan.detail,
                    )
                    is ImportPlan.Ready -> {
                        val review = ImportUiState.Review(plan, plan.selectedPath, existingFor(plan, plan.selectedPath))
                        // The same link was opened while its download is still running: show it.
                        val running = modelFor(plan, plan.options.first { it.path == plan.selectedPath })
                        if (imports.isRunning(running)) {
                            reviewBeforeDownload = review
                            watch(running)
                            ImportUiState.Downloading(running.name, (imports.downloads.value[running.url]?.status as? ImportStatus.Running)?.percent ?: 0)
                        } else {
                            review
                        }
                    }
                }
            }
        }
    }

    fun select(path: String) {
        val review = _state.value as? ImportUiState.Review ?: return
        if (review.plan.options.none { it.path == path }) return
        _state.value = review.copy(selectedPath = path, existing = existingFor(review.plan, path))
    }

    /** The user confirmed. Starts the download of the selected file. */
    fun download() {
        val review = _state.value as? ImportUiState.Review ?: return
        // Already on this device: nothing to download (the screen offers to open it instead).
        if (review.existing is ExistingModel.Installed) return
        val option = review.plan.options.first { it.path == review.selectedPath }
        val model = modelFor(review.plan, option)
        reviewBeforeDownload = review
        _state.value = ImportUiState.Downloading(model.name, 0)
        imports.start(model, review.plan.category)
        watch(model)
    }

    /** Follows the app's download of [model] and shows what it is doing. */
    private fun watch(model: LlamaModel) {
        watching?.cancel()
        downloading = model
        watching = screenModelScope.launch {
            imports.downloads.map { it[model.url] }.distinctUntilChanged().collect { download ->
                when (val status = download?.status) {
                    is ImportStatus.Running -> _state.value = ImportUiState.Downloading(model.name, status.percent)
                    is ImportStatus.Finished -> {
                        imported = ImportedModel(model.copy(localPath = status.localPath, fileName = status.localPath), download.category)
                        _state.value = ImportUiState.Done(model.name)
                    }
                    is ImportStatus.Failed -> _state.value = ImportUiState.DownloadFailed(status.message)
                    null -> Unit
                }
            }
        }
    }

    /** Stops the download and goes back to the review, without leaving anything in the model list. */
    fun cancelDownload() {
        watching?.cancel()
        watching = null
        downloading?.let { imports.cancel(it) }
        downloading = null
        reviewBeforeDownload?.let { _state.value = it } ?: load()
    }

    /** After a finished download: asks the chat to load the model now. */
    fun loadModel() {
        imported?.let { imports.requestLoad(it) }
    }

    override fun onDispose() {
        // Only stops watching: the download goes on in the app.
        watching?.cancel()
        super.onDispose()
    }

    private fun existingFor(plan: ImportPlan.Ready, path: String): ExistingModel {
        val option = plan.options.first { it.path == path }
        val known = knownModelFor(plan, option) ?: return ExistingModel.None
        return if (library.isDownloaded(known)) ExistingModel.Installed(known.name) else ExistingModel.Listed(known.name)
    }

    /** A model already in the list (the catalog, or one added before) for the same file, by its address. */
    private fun knownModelFor(plan: ImportPlan.Ready, option: GgufOption): LlamaModel? {
        val wanted = comparable(downloadUrl(plan.repository.id, option.path))
        val known = library.knownModels()
        return known.firstOrNull { it.url.isNotBlank() && comparable(it.url) == wanted }
    }

    /** The model to download: the one already in the list, or a new custom model for this file. */
    private fun modelFor(plan: ImportPlan.Ready, option: GgufOption): LlamaModel {
        knownModelFor(plan, option)?.let { return it }
        val repo = plan.repository.id
        val stem = SplitGguf.parse(option.fileName)?.prefix ?: option.fileName.removeSuffix(".gguf").removeSuffix(".GGUF")
        return LlamaModel(
            name = "$stem ($repo)",
            url = downloadUrl(repo, option.path),
            sizeMb = option.sizeMb,
            extraFiles = option.files.drop(1).map { ModelFile(downloadUrl(repo, it.path), (it.sizeBytes / BYTES_PER_MB).toInt()) },
            source = ModelSource.CustomUrlDownload,
        )
    }

    companion object {
        private const val BYTES_PER_MB = 1_000_000L

        /**
         * The address of a file in a Hugging Face repository. Built only from a validated repository id and a
         * path the repository's own file list contained, never from text in a link.
         */
        fun downloadUrl(repositoryId: String, path: String): String =
            "https://huggingface.co/$repositoryId/resolve/main/$path?download=true"

        /** Addresses compared without their query and letter case, so `?download=true` does not matter. */
        fun comparable(url: String): String = url.substringBefore('?').trimEnd('/').lowercase()
    }
}
