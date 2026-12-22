package com.llamatik.app.feature.chatbot.viewmodel

import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.Navigator
import co.touchlab.kermit.Logger
import com.llamatik.app.AppBrand
import com.llamatik.app.feature.agent.ChatAgentCoordinator
import com.llamatik.app.feature.agent.ToolCallParser
import com.llamatik.app.feature.chatbot.download.DownloadEvent
import com.llamatik.app.feature.chatbot.download.ModelDownloadOrchestrator
import com.llamatik.app.feature.chatbot.model.GenerateSettings
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.model.ModelChooser
import com.llamatik.app.feature.chatbot.model.ModelSource
import com.llamatik.app.feature.chatbot.model.SplitGguf
import com.llamatik.app.feature.chatbot.model.allFiles
import com.llamatik.app.feature.chatbot.model.isSplit
import com.llamatik.app.feature.chatbot.model.isVlm
import com.llamatik.app.feature.chatbot.model.rememberedFirst
import com.llamatik.app.feature.chatbot.repositories.ChatHistoryRepository
import com.llamatik.app.feature.chatbot.repositories.ChatSession
import com.llamatik.app.feature.chatbot.repositories.ChatSessionSummary
import com.llamatik.app.feature.chatbot.repositories.HfLookup
import com.llamatik.app.feature.chatbot.repositories.HuggingFaceResolver
import com.llamatik.app.feature.chatbot.repositories.PersistedAuthor
import com.llamatik.app.feature.chatbot.repositories.PersistedChatMessage
import com.llamatik.app.feature.chatbot.usecases.GetModelsUseCase
import com.llamatik.app.feature.chatbot.utils.ChatKvStore
import com.llamatik.app.feature.chatbot.utils.ChatMessage
import com.llamatik.app.feature.chatbot.utils.ChatRunner
import com.llamatik.app.feature.chatbot.utils.Gemma3
import com.llamatik.app.feature.chatbot.utils.PersistedRagStore
import com.llamatik.app.feature.chatbot.utils.PromptTemplate
import com.llamatik.app.feature.chatbot.utils.VectorStoreData
import com.llamatik.app.feature.chatbot.utils.VectorStoreItem
import com.llamatik.app.feature.chatbot.utils.chunkText
import com.llamatik.app.feature.chatbot.utils.cosineD
import com.llamatik.app.feature.chatbot.utils.retrieveContext
import com.llamatik.app.feature.debugmenu.repositories.KV_CACHE_ENABLED_KEY
import com.llamatik.app.feature.news.NewsFeedDetailScreen
import com.llamatik.app.feature.news.NewsFeedScreen
import com.llamatik.app.feature.news.repositories.FeedItem
import com.llamatik.app.feature.news.usecases.GetAllNewsUseCase
import com.llamatik.app.feature.provenance.VisibleLabelPreference
import com.llamatik.app.feature.reviews.ReviewRequestManager
import com.llamatik.app.feature.server.ServerConnectionRepository
import com.llamatik.app.feature.server.ServerHealth
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.localization.getLanguageCode
import com.llamatik.app.localization.getLanguageName
import com.llamatik.app.platform.AppDispatchersIO
import com.llamatik.app.platform.AppStorage
import com.llamatik.app.platform.DeviceInfo
import com.llamatik.app.platform.ImageSaver
import com.llamatik.app.platform.LlamatikTempFile
import com.llamatik.app.platform.ModelStorage
import com.llamatik.app.platform.PlatformInfo
import com.llamatik.app.platform.RootNavigatorRepository
import com.llamatik.app.platform.ServiceClient
import com.llamatik.app.platform.VideoSaver
import com.llamatik.app.platform.decodeImageBytesToRgba
import com.llamatik.app.platform.extractPdfText
import com.llamatik.app.platform.localAbsolutePath
import com.llamatik.app.platform.localFileExists
import com.llamatik.app.platform.migrateModelPathIfNeeded
import com.llamatik.app.platform.normalizeToJpegBytes
import com.llamatik.app.platform.tts.TtsEngine
import com.llamatik.app.ui.screens.OnboardingScreen
import com.llamatik.core.platform.LlamaBridge
import com.llamatik.core.platform.LlamaSession
import com.llamatik.core.platform.MultimodalBridge
import com.llamatik.core.platform.MultimodalCapabilities
import com.llamatik.core.platform.SdProgress
import com.llamatik.core.platform.StableDiffusionBridge
import com.llamatik.core.platform.WhisperBridge
import com.llamatik.core.provenance.ContentMimeType
import com.llamatik.core.provenance.GeneratedContentExporter
import com.llamatik.core.provenance.GeneratedContentProvenance
import com.llamatik.core.provenance.GeneratedContentType
import com.llamatik.core.provenance.VisibleLabel
import com.llamatik.host.LoadedModels
import com.llamatik.network.client.LlamatikServerClient
import com.llamatik.network.client.StreamExpiredException
import com.llamatik.sdk.agent.runtime.AgentRuntimeEvent
import com.llamatik.sdk.agent.web.WebSource
import com.llamatik.sdk.agent.web.WebToolIds
import com.russhwolf.settings.Settings
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import net.thauvin.erik.urlencoder.UrlEncoderUtil
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock.System
import kotlin.time.ExperimentalTime

private const val SERVER_RECONNECT_ATTEMPTS = 4

/** How many of the best-fitting models are checked on Hugging Face before the first download. */
private const val MAX_DEFAULT_LOOKUPS = 4
private const val PRIVACY_CHATBOT_VIEWED_KEY = "privacy_chatbot_viewed_key"
private const val INITIAL_DOWNLOAD_REQUESTED_KEY = "initial_download_requested_key"
private const val USER_SKIPPED_SETUP_KEY = "user_skipped_setup_key"
private const val LORA_ACTIVE_ADAPTERS_KEY = "lora_active_adapters"
private const val DEFAULT_SYSTEM_PROMPT = """
You are Llamatik, a privacy-first local AI assistant running fully on-device.
Be clear, honest, and concise. Always reply in the same language the user is writing in. Never switch languages mid-response.
"""

private const val PDF_RAG_STORE_PATH = "rag/pdf_rag_store.json"

/** Ends a server stream the user stopped; handled like any other interruption of a cancelled request. */
private class StreamStoppedException : Exception("Stopped by the user")
enum class GenerationMode { TEXT, IMAGE, IMAGE_TO_IMAGE, VISION, VIDEO }
const val COSINE_THRESHOLD = 0.15

class ChatBotViewModel(
    private var navigator: Navigator,
    private val settings: Settings,
    private val getAllNewsUseCase: GetAllNewsUseCase,
    private val getModelsUseCase: GetModelsUseCase,
    private val modelDownloadOrchestrator: ModelDownloadOrchestrator,
    private val reviewRequestManager: ReviewRequestManager,
    private val chatHistoryRepository: ChatHistoryRepository,
    private val ttsEngine: TtsEngine,
    val chatAgentCoordinator: ChatAgentCoordinator? = null,
    val systemPromptOverride: String? = null,
    private val rootNavigatorRepository: RootNavigatorRepository? = null,
    private val serverConnectionRepository: ServerConnectionRepository? = null,
    private val modelImports: com.llamatik.app.feature.deeplink.ModelImports? = null,
) : ScreenModel {
    val localization = getCurrentLocalization()

    data class DownloadState(
        val inProgress: Boolean = false,
        val progress: Int = 0,
        val done: Boolean = false,
        val error: String? = null
    )

    private val _downloadStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadState>> = _downloadStates.asStateFlow()

    private fun updateDownload(url: String, transform: (DownloadState) -> DownloadState) {
        val current = _downloadStates.value
        val existing = current[url] ?: DownloadState()
        _downloadStates.value = current.toMutableMap().apply { put(url, transform(existing)) }
    }

    private val _state = MutableStateFlow(
        ChatBotState(
            greeting = "",
            header = getCurrentLocalization().welcome,
            latestNews = emptyList(),
            embedModels = emptyList(),
            generateSettings = GenerateSettings()
        )
    )
    val state = _state.asStateFlow()

    init {
        liveInstances.update { it + 1 }
    }

    init {
        // Only the main chat (not companion chats) tells the embedded server what is loaded, so
        // "Share this device" reflects the model the user actually has active.
        if (serverConnectionRepository != null) {
            screenModelScope.launch {
                _state.collect { s ->
                    LoadedModels.generation.value = s.selectedGenerateModelName.takeIf { s.isGenerateModelLoaded }
                    LoadedModels.embedding.value = s.selectedEmbedModelName.takeIf { s.isEmbedModelLoaded }
                    LoadedModels.isGenerating.value = s.isGenerating
                }
            }
        }
    }

    /** True while a Llamatik server is connected, so chat can work without a local model. */
    val hasActiveServer: StateFlow<Boolean> =
        (serverConnectionRepository?.activeServer ?: MutableStateFlow(null))
            .map { it != null }
            .stateIn(screenModelScope, SharingStarted.Eagerly, serverConnectionRepository?.activeServer?.value != null)

    // Buffered: trySend on a rendezvous channel drops events whenever the collector is busy,
    // which lost OnMessageLoaded right after a burst of streamed chunks (spinner never cleared).
    /** Live health of the connected server (null when none is connected). */
    val serverHealth: StateFlow<ServerHealth?> =
        serverConnectionRepository?.health ?: MutableStateFlow(null)

    private val _sideEffects = Channel<ChatBotSideEffects>(Channel.UNLIMITED)
    val sideEffects: Flow<ChatBotSideEffects> = _sideEffects.receiveAsFlow()

    private var vectorStore: VectorStoreData? = null

    private val _conversation = MutableStateFlow(emptyList<ChatUiModel.Message>())
    val conversation: StateFlow<List<ChatUiModel.Message>> get() = _conversation

    /** Guard to ignore late callbacks when a new request starts or is stopped */
    @Volatile
    private var activeRequestId: String? = null

    /** Active inference session; each new generation creates a fresh one so concurrent calls have isolated KV caches. */
    @Volatile
    private var activeSession: LlamaSession? = null

    /**
     * True when the global LlamaBridge KV cache holds valid state from the previous turn of the
     * current conversation. Set to true after each successful onComplete, reset whenever the
     * conversation is cleared, a new chat is loaded, the model changes, or generation errors out.
     */
    @Volatile
    private var kvCacheValid: Boolean = false

    /**
     * Chat whose conversation the live KV cache holds, set when its state was saved or restored. Lets
     * reopening that chat skip a reload. Cleared whenever another generation changes the cache.
     */
    @Volatile
    private var kvOwnerChatId: String? = null

    @Volatile
    private var started = false

    @Volatile
    private var isRefreshingModelState = false

    private val downloadJobs = mutableMapOf<String, Job>()

    private var currentChatId: String? = null

    /** Whether the user has already accepted the privacy/onboarding */
    private var hasAcceptedPrivacy: Boolean =
        settings.getBoolean(PRIVACY_CHATBOT_VIEWED_KEY, false)

    fun showOnboardingIfNeeded() {
        val privacyAccepted = settings.getBoolean(PRIVACY_CHATBOT_VIEWED_KEY, false)
        if (!privacyAccepted) {
            rootNavigatorRepository?.navigator?.push(OnboardingScreen())
        } else if (!hasAcceptedPrivacy) {
            // Privacy was accepted via OnboardingScreen; sync in-memory flag and
            // trigger any pending post-onboarding setup (e.g. initial download).
            onPrivacyAccepted()
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun getGreeting(): String {
        val currentTime = System.now()
        val timeZone = TimeZone.currentSystemDefault()
        val localDateTime = currentTime.toLocalDateTime(timeZone)

        return when (localDateTime.hour) {
            in 6..11 -> getCurrentLocalization().greetingMorning
            in 12..17 -> getCurrentLocalization().greetingAfternoon
            in 18..21 -> getCurrentLocalization().greetingEvening
            else -> getCurrentLocalization().greetingNight
        }
    }

    /**
     * Key fix:
     * - Native: persist and load by absolute path.
     * - Web/WASM: persist and load by the IndexedDB key (fileName), NOT by absolutePath.
     *
     * For WASM we use the deterministic name derived from the model URL (same name used by your download layer).
     */
    private fun persistedPathForDownloadedModel(model: LlamaModel, downloadedLocalPath: String): String {
        return if (PlatformInfo.isWasm) {
            model.url.urlToFileName()
        } else {
            downloadedLocalPath
        }
    }

    private fun resolveAndMigratePath(model: LlamaModel): String? {
        val pathFromState = model.localPath
        val pathFromStorage = getModelsUseCase.getSavedModelPath(model.name).takeIf { it.isNotEmpty() }
        // Prefer the persisted path: it is updated when a file is migrated to the persistent
        // models dir, whereas model.localPath may still hold the pre-migration (now missing)
        // temp path. Using the stale one made the second resolve in a row delete the saved
        // path and trigger a fresh download.
        val rawPath = pathFromStorage ?: pathFromState
        if (rawPath.isNullOrBlank()) return null

        // User-imported local files are referenced in place: never migrate (move) them,
        // just check they are still there.
        if (model.source == ModelSource.UserImported) {
            return rawPath.takeIf { PlatformInfo.isWasm || localFileExists(it) }
        }

        // On WASM there is nothing to "migrate" in a filesystem sense — we store by key.
        if (PlatformInfo.isWasm) return rawPath

        val migrated = migrateModelPathIfNeeded(
            modelNameOrFileName = model.name,
            savedPath = rawPath
        )

        if (migrated.isBlank()) {
            // File no longer exists — clear stale saved path
            runCatching { getModelsUseCase.deleteModelPath(model) }
            return null
        }

        if (migrated != rawPath) {
            runCatching { getModelsUseCase.saveModelPath(model.name, migrated) }
        }

        // A split model works only with all its files. A missing one leaves the model "not downloaded"; the
        // files that are there are kept, so downloading it again carries on instead of starting over.
        if (model.isSplit && !allShardsPresent(migrated)) return null

        return migrated
    }

    private fun allShardsPresent(firstShardPath: String): Boolean =
        ModelStorage.isSupported && SplitGguf.shardPaths(firstShardPath).all { ModelStorage.exists(it) }

    private fun resolveAndMigrateMmprojPath(model: LlamaModel): String? {
        val mmprojKey = "${model.name}_mmproj"
        val rawPath = (model.mmprojLocalPath?.takeIf { it.isNotEmpty() }
            ?: getModelsUseCase.getSavedModelPath(mmprojKey).takeIf { it.isNotEmpty() })
            ?: return null

        if (PlatformInfo.isWasm) return rawPath

        val migrated = migrateModelPathIfNeeded(
            modelNameOrFileName = mmprojKey,
            savedPath = rawPath
        )

        if (migrated.isBlank()) return null

        if (migrated != rawPath) {
            runCatching { getModelsUseCase.saveModelPath(mmprojKey, migrated) }
        }

        return migrated
    }

    private fun resolveCompanionPath(model: LlamaModel, role: String): String? {
        val key = "${model.name}_$role"
        val rawPath = getModelsUseCase.getSavedModelPath(key).takeIf { it.isNotEmpty() }
            ?: return null
        if (PlatformInfo.isWasm) return rawPath
        val migrated = migrateModelPathIfNeeded(modelNameOrFileName = key, savedPath = rawPath)
        if (migrated.isBlank()) {
            runCatching { getModelsUseCase.deleteModelPath(key) }
            return null
        }
        if (migrated != rawPath) runCatching { getModelsUseCase.saveModelPath(key, migrated) }
        return migrated
    }

    private fun downloadCompanionIfNeeded(model: LlamaModel, role: String, url: String?) {
        if (url.isNullOrBlank()) return
        val key = "${model.name}_$role"
        if (getModelsUseCase.getSavedModelPath(key).isNotEmpty()) return
        val existingJob = downloadJobs[url]
        if (existingJob?.isActive == true) return

        val job = screenModelScope.launch(AppDispatchersIO) {
            updateDownload(url) { it.copy(inProgress = true, progress = 0, done = false, error = null) }
            val companionModel = model.copy(name = key, url = url, sizeMb = 0)
            runCatching {
                modelDownloadOrchestrator.download(companionModel).collect { ev ->
                    when (ev) {
                        is DownloadEvent.Progress ->
                            updateDownload(url) { it.copy(inProgress = true, progress = ev.percent) }
                        is DownloadEvent.Completed -> {
                            val rawPath = persistedPathForDownloadedModel(companionModel, ev.localPath)
                            val persistedPath = migrateModelPathIfNeeded(key, rawPath)
                            if (persistedPath.isBlank()) {
                                Logger.e { "StableDiffusion - companion $role file too small, treating as failed" }
                                updateDownload(url) { it.copy(inProgress = false, error = localization.downloadInvalidFile, done = false) }
                            } else {
                                getModelsUseCase.saveModelPath(key, persistedPath)
                                updateDownload(url) { it.copy(inProgress = false, progress = 100, done = true, error = null) }
                                Logger.d("StableDiffusion - companion $role downloaded to $persistedPath")
                                retryInitSdModelIfReady(model)
                            }
                        }
                        is DownloadEvent.Failed ->
                            updateDownload(url) { it.copy(inProgress = false, error = ev.message, done = false) }
                    }
                }
            }.onFailure { e ->
                Logger.e { "StableDiffusion - companion $role download error: ${e.message}" }
                updateDownload(url) { it.copy(inProgress = false, error = e.message, done = false) }
            }
        }
        downloadJobs[url] = job
    }

    private fun allCompanionsReady(model: LlamaModel): Boolean {
        if (!model.vaeUrl.isNullOrEmpty() && resolveCompanionPath(model, "vae") == null) return false
        if (!model.t5xxlUrl.isNullOrEmpty() && resolveCompanionPath(model, "t5xxl") == null) return false
        if (!model.clipVisionUrl.isNullOrEmpty() && resolveCompanionPath(model, "clip_vision") == null) return false
        return true
    }

    private fun retryInitSdModelIfReady(model: LlamaModel) {
        val primaryPath = resolveAndMigratePath(model) ?: return
        if (!allCompanionsReady(model)) return
        // Mark this model's companions as fully ready in state
        _state.value = _state.value.copy(sdCompanionsReady = _state.value.sdCompanionsReady + model.name)
        val currentSelected = _state.value.selectedStableDiffusionModelName
        if (currentSelected != null && currentSelected != model.name) return

        val vaePath = if (model.vaeUrl.isNullOrEmpty()) null else resolveCompanionPath(model, "vae")
        val t5xxlPath = if (model.t5xxlUrl.isNullOrEmpty()) null else resolveCompanionPath(model, "t5xxl")
        val clipVisionPath = if (model.clipVisionUrl.isNullOrEmpty()) null else resolveCompanionPath(model, "clip_vision")

        screenModelScope.launch(AppDispatchersIO) {
            val loaded = withTimeoutOrNull(300_000L) {
                StableDiffusionBridge.initModel(primaryPath, vaePath = vaePath, t5xxlPath = t5xxlPath, clipVisionPath = clipVisionPath)
            } ?: false
            if (loaded) {
                _state.value = _state.value.copy(
                    selectedStableDiffusionModelName = model.name,
                    isStableDiffusionModelLoaded = true,
                    isVideoGenerationSupported = StableDiffusionBridge.supportsVideoGeneration()
                )
                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoaded)
            } else {
                Logger.e { "StableDiffusion - failed to init ${model.name} with companions" }
            }
        }
    }

    fun onStarted(
        navigator: Navigator? = null,
        embedFilePath: String? = null,
        generatorFilePath: String? = null
    ) {
        navigator?.let { this.navigator = it }
        if (started) return
        started = true

        screenModelScope.launch(AppDispatchersIO) {
            embedFilePath?.let {
                LlamaBridge.initEmbedModel(embedFilePath)
                _state.value = _state.value.copy(isEmbedModelLoaded = true)
            }
            generatorFilePath?.let {
                // A recreated ViewModel (e.g. back from settings) must not reload a model that is
                // already live: the reload cancels any prompt sent in the meantime.
                loadGeneratorOnce(generatorFilePath)
                _state.value = _state.value.copy(isGenerateModelLoaded = true)
            }

            getAllNewsUseCase.invoke()
                .onSuccess { _state.value = _state.value.copy(latestNews = it) }
                .onFailure { error -> Logger.e(error.message ?: "Unknown error") }

            getModelsUseCase.getDefaultEmbedModels()
                .onSuccess { models ->
                    for (model in models) {
                        val path = resolveAndMigratePath(model) ?: continue
                        Logger.d("LlamaVM - Init Embed Model: ${model.name} at $path")
                        val loaded = LlamaBridge.initEmbedModel(path)
                        if (loaded) {
                            _state.value = _state.value.copy(
                                selectedEmbedModelName = model.name,
                                isEmbedModelLoaded = true
                            )
                            _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoaded)
                            break
                        } else {
                            Logger.e { "LlamaVM - failed to load embed model ${model.name}" }
                            _state.value = _state.value.copy(isEmbedModelLoaded = false)
                            _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoadError)
                        }
                    }

                    val normalized = models.map { m ->
                        val path = resolveAndMigratePath(m)
                        if (!path.isNullOrBlank()) m.copy(localPath = path, fileName = path) else m
                    }

                    _state.value = _state.value.copy(embedModels = normalized)
                }
                .onFailure { error -> Logger.e(error.message ?: "Unknown error") }

            getModelsUseCase.getDefaultStableDiffusionModels()
                .onSuccess { models ->
                    for (model in models) {
                        val path = resolveAndMigratePath(model) ?: continue
                        Logger.d("StableDiffusion - Init: ${model.name} at $path")
                        val vaePath = resolveCompanionPath(model, "vae")
                        val t5xxlPath = resolveCompanionPath(model, "t5xxl")
                        val clipVisionPath = resolveCompanionPath(model, "clip_vision")
                        val loaded = withTimeoutOrNull(300_000L) {
                            StableDiffusionBridge.initModel(path, vaePath = vaePath, t5xxlPath = t5xxlPath, clipVisionPath = clipVisionPath)
                        } ?: false
                        if (loaded) {
                            _state.value = _state.value.copy(
                                selectedStableDiffusionModelName = model.name,
                                isStableDiffusionModelLoaded = true,
                                isVideoGenerationSupported = StableDiffusionBridge.supportsVideoGeneration()
                            )
                            _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoaded)
                            break
                        } else {
                            Logger.e { "StableDiffusion - failed or timed out loading ${model.name}" }
                        }
                    }
                    val normalized = models.map { m ->
                        val path = resolveAndMigratePath(m)
                        if (!path.isNullOrBlank()) m.copy(localPath = path, fileName = path) else m
                    }
                    val companionsReadyNames = normalized
                        .filter { m -> !m.localPath.isNullOrEmpty() && allCompanionsReady(m) }
                        .map { it.name }
                        .toSet()
                    _state.value = _state.value.copy(
                        stableDiffusionModels = normalized,
                        sdCompanionsReady = companionsReadyNames,
                    )
                }
                .onFailure { error -> Logger.e(error.message ?: "Unknown error") }

            getModelsUseCase.getDefaultVlmModels()
                .onSuccess { models ->
                    for (model in models) {
                        val path = resolveAndMigratePath(model) ?: continue
                        val mmprojPath = resolveAndMigrateMmprojPath(model) ?: continue
                        Logger.d("LlamaVM - Init VLM Model: ${model.name} at $path + mmproj $mmprojPath")
                        val loaded = MultimodalBridge.initModel(path, mmprojPath)
                        if (loaded) {
                            _state.value = _state.value.copy(
                                selectedVlmModelName = model.name,
                                isVlmModelLoaded = true,
                                vlmCapabilities = MultimodalBridge.getCapabilities()
                            )
                            _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoaded)
                            break
                        } else {
                            Logger.e { "LlamaVM - failed to load VLM model ${model.name}" }
                            _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoadError)
                        }
                    }
                    val normalized = models.map { m ->
                        val path = resolveAndMigratePath(m)
                        val mmprojPath = resolveAndMigrateMmprojPath(m)
                        m.copy(
                            localPath = if (!path.isNullOrBlank()) path else m.localPath,
                            fileName = if (!path.isNullOrBlank()) path else m.fileName,
                            mmprojLocalPath = if (!mmprojPath.isNullOrBlank()) mmprojPath else m.mmprojLocalPath,
                        )
                    }
                    _state.value = _state.value.copy(vlmModels = normalized)
                }
                .onFailure { error -> Logger.e(error.message ?: "Unknown error") }

            // --- STT models list + attempt load any already-downloaded model ---
            getModelsUseCase.getDefaultSTTModels()
                .onSuccess { models ->
                    for (model in models) {
                        val path = resolveAndMigratePath(model) ?: continue
                        Logger.d("LlamaVM - Init STT Model: ${model.name} at $path")
                        val loaded = WhisperBridge.initModel(path)
                        if (loaded) {
                            _state.value = _state.value.copy(
                                selectedSttModelName = model.name,
                                isSttModelLoaded = true
                            )
                            _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoaded)
                            break
                        } else {
                            Logger.e { "LlamaVM - failed to load STT model ${model.name}" }
                            _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
                        }
                    }

                    val normalized = models.map { m ->
                        val path = resolveAndMigratePath(m)
                        if (!path.isNullOrBlank()) m.copy(localPath = path, fileName = path) else m
                    }

                    _state.value = _state.value.copy(sttModels = normalized)

                    val sttUserSkipped = settings.getBoolean(USER_SKIPPED_SETUP_KEY, false)
                    if (hasAcceptedPrivacy && !sttUserSkipped) {
                        startSttInitialSetupIfNeeded(normalized)
                    }
                }
                .onFailure { error -> Logger.e(error.message ?: "Unknown error") }

            val summaries = chatHistoryRepository.getSummaries()
            _state.value = _state.value.copy(chatSessions = summaries)

            _state.value = _state.value.copy(isGenerateModelLoading = true)
            getModelsUseCase.getDefaultGenerateModels()
                .onSuccess { models ->
                    // The model the user loaded last time comes first; the catalog order only decides when there is none.
                    for (model in models.rememberedFirst(getModelsUseCase.getLastGenerateModelName())) {
                        val path = resolveAndMigratePath(model) ?: continue

                        Logger.d("LlamaVM - Init Generate Model: ${model.name} at $path")
                        val isLoaded = loadGeneratorOnce(path)
                        if (isLoaded) {
                            getModelsUseCase.saveLastGenerateModelName(model.name)
                            _state.value =
                                _state.value.copy(
                                    selectedGenerateModelName = model.name,
                                    isGenerateModelLoaded = true,
                                    isGenerateModelLoading = false
                                )
                            _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                            notifyGenerateModelLoadedForReview()
                            break
                        } else {
                            Logger.e { "LlamaVM - failed to load generate model ${model.name}" }
                            _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
                        }
                    }

                    val normalized = models.map { m ->
                        val path = resolveAndMigratePath(m)
                        if (!path.isNullOrBlank()) m.copy(localPath = path, fileName = path) else m
                    }

                    val recommended = ModelChooser.recommend(DeviceInfo.profile(), normalized)?.model?.name
                    _state.value = _state.value.copy(
                        generateModels = normalized.map { it.copy(recommendedForDevice = it.name == recommended) },
                        isGenerateModelLoading = false,
                    )

                    val userSkipped = settings.getBoolean(USER_SKIPPED_SETUP_KEY, false)
                    if (hasAcceptedPrivacy && !userSkipped) {
                        startInitialSetupIfNeeded(normalized)
                    }
                }
                .onFailure { error ->
                    Logger.e(error.message ?: "Unknown error")
                    _state.value = _state.value.copy(isGenerateModelLoading = false)
                }

            getModelsUseCase.getCustomUrlModels()
                .onSuccess { entries ->
                    var s = _state.value
                    for ((model, category) in entries) {
                        val path = resolveAndMigratePath(model)
                        val resolved = if (!path.isNullOrBlank()) model.copy(localPath = path, fileName = path) else model
                        s = when (category) {
                            ModelCategory.Generate -> s.copy(generateModels = s.generateModels + resolved)
                            ModelCategory.Stt -> s.copy(sttModels = s.sttModels + resolved)
                            ModelCategory.StableDiffusion -> s.copy(stableDiffusionModels = s.stableDiffusionModels + resolved)
                            ModelCategory.Vlm -> s.copy(vlmModels = s.vlmModels + resolved)
                            ModelCategory.Embed -> s.copy(embedModels = s.embedModels + resolved)
                            ModelCategory.Lora -> s.copy(loraModels = s.loraModels + resolved)
                        }
                    }
                    _state.value = s
                    // The text model may have loaded before the adapter list was known.
                    if (_state.value.isGenerateModelLoaded && loraHandles.isEmpty()) reapplyLoraAdapters()
                }
                .onFailure { Logger.e(it) { "LlamaVM - failed to load custom URL models" } }

            _state.value = _state.value.copy(
                greeting = getGreeting(),
                header = getCurrentLocalization().welcome,
                latestNews = _state.value.latestNews,
            )

            runCatching { loadPersistedPdfRagStoreIfAny() }
                .onFailure { Logger.w(it) { "RAG - failed to load persisted PDF store" } }
        }

        onGenerateSettingsApplied(_state.value.generateSettings)
        _sideEffects.trySend(ChatBotSideEffects.OnLoaded)
    }

    fun refreshModelState() {
        if (isRefreshingModelState) return
        isRefreshingModelState = true
        screenModelScope.launch(AppDispatchersIO) {
            try {
                getModelsUseCase.getDefaultGenerateModels()
                    .onSuccess { models ->
                        val validModel = models.rememberedFirst(getModelsUseCase.getLastGenerateModelName())
                            .firstOrNull { model -> !resolveAndMigratePath(model).isNullOrBlank() }
                        if (validModel == null) {
                            if (_state.value.isGenerateModelLoaded) {
                                _state.value = _state.value.copy(
                                    selectedGenerateModelName = null,
                                    isGenerateModelLoaded = false
                                )
                            }
                        } else if (!_state.value.isGenerateModelLoaded && !_state.value.isGenerating) {
                            val path = resolveAndMigratePath(validModel) ?: return@onSuccess
                            _state.value = _state.value.copy(isGenerateModelLoading = true)
                            val isLoaded = loadGeneratorOnce(path)
                            if (isLoaded) {
                                getModelsUseCase.saveLastGenerateModelName(validModel.name)
                                _state.value = _state.value.copy(
                                    selectedGenerateModelName = validModel.name,
                                    isGenerateModelLoaded = true,
                                    isGenerateModelLoading = false
                                )
                                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                                notifyGenerateModelLoadedForReview()
                            } else {
                                _state.value = _state.value.copy(isGenerateModelLoading = false)
                            }
                        }
                    }
            } finally {
                isRefreshingModelState = false
            }
        }
    }

    private suspend fun startInitialSetupIfNeeded(models: List<LlamaModel>) {
        if (models.isEmpty()) return

        val hasLocal = models.any { model ->
            val resolved = resolveAndMigratePath(model)
            !resolved.isNullOrEmpty()
        }
        if (hasLocal) return

        // The best model that can run the agent and fits this device. Hugging Face is asked whether the file
        // is still there (renamed or deleted files are skipped); offline, the catalog's own details are used.
        val profile = DeviceInfo.profile()
        val ranked = ModelChooser.rank(profile, models)
        val resolver = HuggingFaceResolver(ServiceClient.httpClient)
        var chosen: LlamaModel? = null
        for (candidate in ranked.take(MAX_DEFAULT_LOOKUPS)) {
            when (val found = resolver.lookupAll(candidate.model.allFiles.map { it.url })) {
                is HfLookup.Found -> { chosen = candidate.model.copy(sizeMb = found.sizeMb); break }
                HfLookup.Unavailable -> { chosen = candidate.model; break }
                HfLookup.Missing, HfLookup.Gated -> Logger.w { "LlamaVM - skipping ${candidate.model.name}: not available on Hugging Face" }
            }
        }
        val defaultModel = chosen
            ?: ranked.firstOrNull()?.model
            ?: models.firstOrNull { it.name.contains("gemma 3", ignoreCase = true) }
            ?: models.first()
        Logger.d {
            "LlamaVM - device $profile, budget ${ModelChooser.budgetMb(profile)} MB: chose ${defaultModel.name} " +
                "(needs ${ModelChooser.requiredMb(defaultModel)} MB)"
        }

        val url = defaultModel.url
        Logger.d("LlamaVM - initial setup: downloading default generate model ${defaultModel.name}")

        _state.value = _state.value.copy(
            isInitialSetup = true,
            initialSetupModelName = defaultModel.name,
            initialSetupProgress = 0
        )

        updateDownload(url) { it.copy(inProgress = true, progress = 0, done = false, error = null) }

        val download: Result<String> = if (defaultModel.isSplit) {
            // Several files, kept together under their own names in a folder (see SplitGguf).
            getModelsUseCase.downloadSplitModel(defaultModel) { progress ->
                updateDownload(url) { it.copy(inProgress = true, progress = progress) }
                _state.value = _state.value.copy(initialSetupProgress = progress)
            }
        } else {
            getModelsUseCase.downloadModel(url) { bytes, totalBytes ->
                val progress = if (totalBytes > 0) {
                    ((bytes.toFloat() / totalBytes.toFloat()) * 100f).toInt()
                } else 0
                updateDownload(url) { it.copy(inProgress = true, progress = progress) }
                _state.value = _state.value.copy(initialSetupProgress = progress)
            }.map { it.absolutePath() }
        }
        download.onSuccess { downloadedPath ->
            Logger.d("LlamaVM - initial setup download finished for ${defaultModel.name}")

            val persistedPath = persistedPathForDownloadedModel(defaultModel, downloadedPath)

            getModelsUseCase.saveModelPath(defaultModel.name, persistedPath)

            _state.value = _state.value.copy(
                generateModels = _state.value.generateModels.map {
                    if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                }
            )

            val loaded = initGenerateModelWithAdapters(persistedPath)
            if (loaded) {
                getModelsUseCase.saveLastGenerateModelName(defaultModel.name)
                _state.value = _state.value.copy(
                    selectedGenerateModelName = defaultModel.name,
                    isGenerateModelLoaded = true,
                    isInitialSetup = false,
                    initialSetupProgress = 100
                )
                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                notifyGenerateModelLoadedForReview()
            } else {
                _state.value = _state.value.copy(isInitialSetup = false)
                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
            }

            updateDownload(url) { it.copy(inProgress = false, progress = 100, done = true, error = null) }
        }.onFailure { error ->
            Logger.e(error.message ?: "Unknown error") {
                "LlamaVM - initial setup download failed for ${defaultModel.name}"
            }
            _state.value = _state.value.copy(isInitialSetup = false)
            updateDownload(url) { it.copy(inProgress = false, error = error.message, done = false) }
        }
    }

    private suspend fun startSttInitialSetupIfNeeded(models: List<LlamaModel>) {
        if (models.isEmpty()) return

        val hasLocal = models.any { model ->
            val resolved = resolveAndMigratePath(model)
            !resolved.isNullOrEmpty()
        }
        if (hasLocal) return

        val defaultModel = models.firstOrNull {
            it.name.contains("whisper", ignoreCase = true) ||
                    it.name.contains("tiny", ignoreCase = true)
        } ?: models.first()

        val url = defaultModel.url
        Logger.d("LlamaVM - initial setup: downloading default STT model ${defaultModel.name}")

        _state.value = _state.value.copy(
            isInitialSetup = true,
            initialSetupModelName = defaultModel.name,
            initialSetupProgress = 0
        )

        updateDownload(url) { it.copy(inProgress = true, progress = 0, done = false, error = null) }

        getModelsUseCase.downloadModel(url) { bytes, totalBytes ->
            val progress = if (totalBytes > 0) {
                ((bytes.toFloat() / totalBytes.toFloat()) * 100f).toInt()
            } else 0
            updateDownload(url) { it.copy(inProgress = true, progress = progress) }
            _state.value = _state.value.copy(initialSetupProgress = progress)
        }.onSuccess { tempFile ->
            Logger.d("LlamaVM - initial setup download finished for STT ${defaultModel.name}")

            val downloadedPath = tempFile.absolutePath()
            val persistedPath = persistedPathForDownloadedModel(defaultModel, downloadedPath)

            getModelsUseCase.saveModelPath(defaultModel.name, persistedPath)

            _state.value = _state.value.copy(
                sttModels = _state.value.sttModels.map {
                    if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                }
            )

            val loaded = WhisperBridge.initModel(persistedPath)
            if (loaded) {
                _state.value = _state.value.copy(
                    selectedSttModelName = defaultModel.name,
                    isSttModelLoaded = true,
                    isInitialSetup = false,
                    initialSetupProgress = 100
                )
                _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoaded)
            } else {
                _state.value = _state.value.copy(isInitialSetup = false)
                _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
            }

            updateDownload(url) { it.copy(inProgress = false, progress = 100, done = true, error = null) }
        }.onFailure { error ->
            Logger.e(error.message ?: "Unknown error") {
                "LlamaVM - initial setup STT download failed for ${defaultModel.name}"
            }
            _state.value = _state.value.copy(isInitialSetup = false)
            updateDownload(url) { it.copy(inProgress = false, error = error.message, done = false) }
        }
    }

    fun onGenerateSettingsApplied(settings: GenerateSettings) {
        _state.value = _state.value.copy(generateSettings = settings)
        LlamaBridge.updateGenerateParams(
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            topP = settings.topP,
            topK = settings.topK,
            repeatPenalty = settings.repeatPenalty,
            contextLength = settings.contextLength,
            numThreads = settings.numThreads,
            useMmap = settings.useMmap,
            flashAttention = settings.flashAttention,
            batchSize = settings.batchSize,
        )
    }

    fun onEmbedModelSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val path = resolveAndMigratePath(model)

            if (!path.isNullOrEmpty()) {
                Logger.d("LlamaVM - initEmbedModel $path")
                val isLoaded = LlamaBridge.initEmbedModel(path)
                if (isLoaded) {
                    _state.value = _state.value.copy(
                        selectedEmbedModelName = model.name,
                        isEmbedModelLoaded = true
                    )
                    _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoaded)
                } else {
                    _state.value = _state.value.copy(isEmbedModelLoaded = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoadError)
                }
            } else {
                Logger.e { "LlamaVM - no local path for embed model ${model.name}" }
                _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoadError)
            }
        }
    }

    fun onGenerateModelSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val path = resolveAndMigratePath(model)

            if (!path.isNullOrEmpty()) {
                Logger.d("LlamaVM - initGenerateModel $path")
                kvCacheValid = false
                val isLoaded = initGenerateModelWithAdapters(path)
                startedGeneratorPath = if (isLoaded) path else null
                if (isLoaded) {
                    getModelsUseCase.saveLastGenerateModelName(model.name)
                    _state.value = _state.value.copy(
                        selectedGenerateModelName = model.name,
                        isGenerateModelLoaded = true
                    )
                    _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                    notifyGenerateModelLoadedForReview()
                } else {
                    Logger.e { "LlamaVM - failed to load generate model ${model.name}" }
                    _state.value = _state.value.copy(isGenerateModelLoaded = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
                }
            } else {
                Logger.e { "LlamaVM - no local path for generate model ${model.name}" }
                _state.value = _state.value.copy(isGenerateModelLoaded = false)
                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
            }
        }
    }

    fun onSttModelSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val path = resolveAndMigratePath(model)
            if (!path.isNullOrEmpty()) {
                Logger.d("LlamaVM - initSttModel $path")
                val isLoaded = WhisperBridge.initModel(path)
                if (isLoaded) {
                    _state.value = _state.value.copy(
                        selectedSttModelName = model.name,
                        isSttModelLoaded = true
                    )
                    _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoaded)
                } else {
                    _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
                }
            } else {
                Logger.e { "LlamaVM - no local path for STT model ${model.name}" }
                _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
            }
        }
    }

    fun setGenerationMode(mode: GenerationMode) {
        _state.value = _state.value.copy(
            generationMode = mode,
            pendingImg2ImgBytes = if (mode == GenerationMode.TEXT || mode == GenerationMode.VISION || mode == GenerationMode.VIDEO) null
            else _state.value.pendingImg2ImgBytes
        )
    }

    fun onStableDiffusionModelSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val path = resolveAndMigratePath(model) ?: run {
                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoadError)
                return@launch
            }

            Logger.d("StableDiffusion - selecting model ${model.name} at $path")
            val vaePath = resolveCompanionPath(model, "vae")
            val t5xxlPath = resolveCompanionPath(model, "t5xxl")
            val clipVisionPath = resolveCompanionPath(model, "clip_vision")
            val loaded = withTimeoutOrNull(300_000L) {
                StableDiffusionBridge.initModel(path, vaePath = vaePath, t5xxlPath = t5xxlPath, clipVisionPath = clipVisionPath)
            } ?: false
            if (loaded) {
                _state.value = _state.value.copy(
                    selectedStableDiffusionModelName = model.name,
                    isStableDiffusionModelLoaded = true,
                    isVideoGenerationSupported = StableDiffusionBridge.supportsVideoGeneration()
                )
                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoaded)
            } else {
                Logger.e { "StableDiffusion - failed or timed out loading ${model.name}" }
                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoadError)
            }
        }
    }

    fun onVlmModelSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val path = resolveAndMigratePath(model) ?: return@launch
            val mmprojPath = resolveAndMigrateMmprojPath(model)
            if (mmprojPath == null) {
                // mmproj not downloaded yet — start the download if there's a URL
                val mmprojUrl = model.mmprojUrl
                if (mmprojUrl != null) {
                    Logger.d { "LlamaVM - mmproj not available for ${model.name}, triggering download" }
                    downloadMmprojIfNeeded(model, mmprojUrl, path)
                } else {
                    Logger.e { "LlamaVM - no mmproj path for VLM model ${model.name}" }
                    _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoadError)
                }
                return@launch
            }

            Logger.d("LlamaVM - initVlmModel ${model.name} model=$path mmproj=$mmprojPath")
            val loaded = MultimodalBridge.initModel(path, mmprojPath)
            if (loaded) {
                _state.value = _state.value.copy(
                    selectedVlmModelName = model.name,
                    isVlmModelLoaded = true,
                    vlmCapabilities = MultimodalBridge.getCapabilities()
                )
                _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoaded)
            } else {
                _state.value = _state.value.copy(isVlmModelLoaded = false, vlmCapabilities = MultimodalCapabilities.NONE)
                _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoadError)
            }
        }
    }

    /**
     * Set the image to be analyzed in the next VISION message.
     * The bytes should be raw JPEG/PNG/BMP file data (not decoded).
     */
    fun onVisionImageSelected(imageBytes: ByteArray) {
        _state.value = _state.value.copy(
            pendingVisionImageBytes = imageBytes,
            generationMode = GenerationMode.VISION
        )
    }

    /** Clear the pending vision image and return to text mode. */
    fun onClearPendingVisionImage() {
        _state.value = _state.value.copy(
            pendingVisionImageBytes = null,
            generationMode = GenerationMode.TEXT
        )
    }

    /** Pick an image for image-to-image generation. */
    fun onPickImg2ImgImage() {
        screenModelScope.launch {
            try {
                val file = FileKit.openFilePicker() ?: return@launch
                val ext = file.name.substringAfterLast('.', "").lowercase()
                if (ext !in setOf("jpg", "jpeg", "png", "bmp", "webp", "heic", "heif")) return@launch
                val normalized = normalizeToJpegBytes(file.readBytes())
                _state.value = _state.value.copy(
                    pendingImg2ImgBytes = normalized,
                    generationMode = GenerationMode.IMAGE_TO_IMAGE
                )
            } catch (_: Throwable) {}
        }
    }

    /** Clear the pending img2img source image and return to IMAGE mode. */
    fun onClearPendingImg2ImgImage() {
        _state.value = _state.value.copy(
            pendingImg2ImgBytes = null,
            generationMode = GenerationMode.IMAGE
        )
    }

    fun onImg2ImgStrengthChanged(strength: Float) {
        _state.value = _state.value.copy(img2ImgStrength = strength)
    }

    @OptIn(ExperimentalTime::class)
    fun onImg2ImgSend(prompt: String) {
        if (_state.value.isGenerating) {
            Logger.d { "LlamaVM - onImg2ImgSend ignored because generation is already active" }
            return
        }

        val input = prompt.trim()
        if (input.isBlank()) return

        val encodedBytes = _state.value.pendingImg2ImgBytes ?: return
        val strength = _state.value.img2ImgStrength

        screenModelScope.launch {
            if (!_state.value.isTemporaryChat && currentChatId == null) {
                currentChatId = kotlin.random.Random.nextLong().toString()
            }

            _conversation.value += ChatUiModel.Message(input, ChatUiModel.Author.me)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
            _state.value = _state.value.copy(
                isGenerating = true,
                pendingImg2ImgBytes = null,
            )

            withContext(AppDispatchersIO) {
                try {
                    persistCurrentConversationIfNeeded()

                    _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)

                    if (!_state.value.isStableDiffusionModelLoaded) {
                        updateLastBotMessage(localization.imageModeEnabledButNoModelLoadedError)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }

                    val decoded = decodeImageBytesToRgba(encodedBytes)
                    if (decoded == null) {
                        updateLastBotMessage(localization.imageGenerationFailedError)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }
                    val (initRgba, initW, initH) = decoded

                    fun snapTo64(v: Int) = (v.coerceIn(64, 1024) / 64) * 64
                    val outW = snapTo64(initW)
                    val outH = snapTo64(initH)

                    val rgbaBytes = withSdProgress { StableDiffusionBridge.img2img(
                        initImageRgba = initRgba,
                        initImageW = initW,
                        initImageH = initH,
                        prompt = input,
                        negativePrompt = "",
                        width = outW,
                        height = outH,
                        steps = 20,
                        strength = strength,
                        seed = -1,
                    ) }

                    if (rgbaBytes.isEmpty()) {
                        updateLastBotMessage(localization.imageGenerationFailedError)
                    } else {
                        val fileName = "img2img_${Random.nextInt()}_${System.now().toString().replace(":", "_")}.png"
                        updateLastBotImageRgba(
                            rgbaBytes = rgbaBytes,
                            width = outW,
                            height = outH,
                            fileName = fileName,
                        )
                    }

                    persistCurrentConversationIfNeeded()
                } catch (t: Throwable) {
                    Logger.e(t.message ?: localization.imageGenerationError)
                    updateLastBotMessage("🖼️ ${localization.errorLabel}: ${t.message ?: localization.unknownError}")
                } finally {
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                    _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                }
            }
        }
    }

    /**
     * Runs a Stable Diffusion generation and publishes its progress to [ChatBotState.generationProgress].
     * The listener is registered before and cleared after the call, so it is never changed mid-generation.
     */
    private inline fun <T> withSdProgress(block: () -> T): T {
        StableDiffusionBridge.setProgressListener { p ->
            _state.update { it.copy(generationProgress = p) }
        }
        try {
            return block()
        } finally {
            StableDiffusionBridge.setProgressListener(null)
            _state.update { it.copy(generationProgress = null) }
        }
    }

    @OptIn(ExperimentalTime::class)
    fun onVisionMessageSend(prompt: String) {
        if (_state.value.isGenerating) return
        val imageBytes = _state.value.pendingVisionImageBytes ?: return
        val userInput = prompt.trim().ifBlank { "Describe this image." }
        val langCode = getLanguageCode()
        val input = if (langCode != null && langCode != "en") "$userInput\n\nReply in language code: $langCode." else userInput

        screenModelScope.launch {
            if (!_state.value.isTemporaryChat && currentChatId == null) {
                currentChatId = kotlin.random.Random.nextLong().toString()
            }

            _state.value = _state.value.copy(
                isGenerating = true,
                pendingVisionImageBytes = null
            )
            _conversation.value += ChatUiModel.Message(input, ChatUiModel.Author.me)
            _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)

            val requestId = Random.nextLong().toString()
            activeRequestId = requestId
            val acc = StringBuilder()

            withContext(AppDispatchersIO) {
                if (!_state.value.isVlmModelLoaded) {
                    updateLastBotMessage(localization.visionModeEnabledButNoModelLoadedError)
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                    return@withContext
                }

                if (!_state.value.vlmCapabilities.canAnalyzeImages) {
                    updateLastBotMessage(localization.visionModelCannotAnalyzeImagesError)
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                    return@withContext
                }

                MultimodalBridge.analyzeImageBytesStream(
                    imageBytes = imageBytes,
                    prompt     = input,
                    callback   = object : com.llamatik.core.platform.GenStream {
                        override fun onDelta(text: String) {
                            if (activeRequestId != requestId) return
                            acc.append(text)
                            val messages = _conversation.value
                            if (messages.isNotEmpty() && messages.last().author == ChatUiModel.Author.bot) {
                                _conversation.value = messages.dropLast(1) +
                                        ChatUiModel.Message(acc.toString(), ChatUiModel.Author.bot)
                            }
                            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        }

                        override fun onComplete() {
                            if (activeRequestId != requestId) return
                            activeRequestId = null
                            _state.value = _state.value.copy(isGenerating = false)
                            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        }

                        override fun onError(message: String) {
                            activeRequestId = null
                            Logger.e { "VLM error: $message" }
                            updateLastBotMessage("Vision error: $message")
                            _state.value = _state.value.copy(isGenerating = false)
                            _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                        }
                    }
                )
            }
        }
    }

    @OptIn(ExperimentalTime::class)
    fun onImagePromptSendDirect(prompt: String) {
        if (_state.value.isGenerating) {
            Logger.d { "LlamaVM - onImagePromptSendDirect ignored because generation is already active" }
            return
        }

        val input = prompt.trim()
        if (input.isBlank()) return

        screenModelScope.launch {
            if (!_state.value.isTemporaryChat && currentChatId == null) {
                currentChatId = kotlin.random.Random.nextLong().toString()
            }

            _conversation.value += ChatUiModel.Message(input, ChatUiModel.Author.me)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
            _state.value = _state.value.copy(isGenerating = true)

            withContext(AppDispatchersIO) {
                try {
                    persistCurrentConversationIfNeeded()

                    _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)

                    if (!_state.value.isStableDiffusionModelLoaded) {
                        updateLastBotMessage(localization.imageModeEnabledButNoModelLoadedError)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }

                    val rgbaBytes = withSdProgress { StableDiffusionBridge.txt2img(
                        prompt = input,
                        negativePrompt = "",
                        width = 512,
                        height = 512,
                        steps = 20,
                        seed = -1,
                    ) }

                    if (rgbaBytes.isEmpty()) {
                        updateLastBotMessage(localization.imageGenerationFailedError)
                    } else {
                        val fileName = "sd_${Random.nextInt()}_${System.now().toString().replace(":", "_")}.png"
                        updateLastBotImageRgba(
                            rgbaBytes = rgbaBytes,
                            width = 512,
                            height = 512,
                            fileName = fileName,
                        )
                    }

                    persistCurrentConversationIfNeeded()
                } catch (t: Throwable) {
                    Logger.e(t.message ?: localization.imageGenerationError)
                    updateLastBotMessage("🖼️ ${localization.errorLabel}: ${t.message ?: localization.unknownError}")
                } finally {
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                    _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                }
            }
        }
    }

    fun onVideoPromptSendDirect(prompt: String) {
        if (_state.value.isGenerating) {
            Logger.d { "LlamaVM - onVideoPromptSendDirect ignored because generation is already active" }
            return
        }

        val input = prompt.trim()
        if (input.isBlank()) return

        screenModelScope.launch {
            if (!_state.value.isTemporaryChat && currentChatId == null) {
                currentChatId = kotlin.random.Random.nextLong().toString()
            }

            _conversation.value += ChatUiModel.Message(input, ChatUiModel.Author.me)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
            _state.value = _state.value.copy(isGenerating = true)

            withContext(AppDispatchersIO) {
                try {
                    persistCurrentConversationIfNeeded()

                    _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)

                    if (!_state.value.isStableDiffusionModelLoaded) {
                        updateLastBotMessage(localization.imageModeEnabledButNoModelLoadedError)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }

                    // Check if required companion files are ready for the selected video model
                    val sdModelName = _state.value.selectedStableDiffusionModelName
                    val sdModel = _state.value.stableDiffusionModels.firstOrNull { it.name == sdModelName }
                    if (sdModel != null && !allCompanionsReady(sdModel)) {
                        val missing = buildList {
                            if (!sdModel.vaeUrl.isNullOrEmpty() && resolveCompanionPath(sdModel, "vae") == null)
                                add("VAE (${sdModel.vaeSizeMb} MB)")
                            if (!sdModel.t5xxlUrl.isNullOrEmpty() && resolveCompanionPath(sdModel, "t5xxl") == null)
                                add("T5 text encoder (${sdModel.t5xxlSizeMb} MB)")
                            if (!sdModel.clipVisionUrl.isNullOrEmpty() && resolveCompanionPath(sdModel, "clip_vision") == null)
                                add("CLIP vision (${sdModel.clipVisionSizeMb} MB)")
                        }
                        downloadCompanionIfNeeded(sdModel, "vae", sdModel.vaeUrl)
                        downloadCompanionIfNeeded(sdModel, "t5xxl", sdModel.t5xxlUrl)
                        downloadCompanionIfNeeded(sdModel, "clip_vision", sdModel.clipVisionUrl)
                        updateLastBotMessage("🎬 Video generation requires companion files that haven't been downloaded yet: ${missing.joinToString(", ")}. Downloading now — video will be available once complete.")
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }

                    val packedBytes = withSdProgress { StableDiffusionBridge.txt2video(
                        prompt = input,
                        negativePrompt = "",
                        width = 512,
                        height = 512,
                        videoFrames = 16,
                        fps = 8,
                        seed = -1L,
                    ) }

                    if (packedBytes.isEmpty()) {
                        updateLastBotMessage(localization.videoGenerationFailedError)
                    } else {
                        val packet = parseVideoPacket(packedBytes)
                        if (packet == null) {
                            updateLastBotMessage(localization.videoGenerationFailedError)
                        } else {
                            updateLastBotVideoFrames(packet.frames, packet.width, packet.height, packet.fps)
                        }
                    }

                    persistCurrentConversationIfNeeded()
                } catch (t: Throwable) {
                    Logger.e(t.message ?: localization.videoGenerationError)
                    updateLastBotMessage("🎬 ${localization.errorLabel}: ${t.message ?: localization.unknownError}")
                } finally {
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                    _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                }
            }
        }
    }

    fun onVideoSelected(message: ChatUiModel.Message) {
        if (!message.hasVideo) return
        _state.value = _state.value.copy(
            selectedVideoForPlayback = VideoData(
                frames = message.videoFrames!!,
                width = message.videoWidth ?: 512,
                height = message.videoHeight ?: 512,
                fps = message.videoFps ?: 8,
            )
        )
    }

    fun clearSelectedVideo() {
        _state.value = _state.value.copy(selectedVideoForPlayback = null)
    }

    /** The visible "AI GENERATED" badge text when the user turned it on in Settings, else null. */
    private fun visibleLabelIfEnabled(): String? =
        if (VisibleLabelPreference.isEnabled(settings)) VisibleLabel.DEFAULT_TEXT else null

    private fun newProvenance(type: GeneratedContentType) = GeneratedContentProvenance(
        contentType = type,
        engine = "stable-diffusion.cpp",
        modelName = _state.value.selectedStableDiffusionModelName,
        generatedAt = System.now().toString(),
    )

    /**
     * Encodes the generated image as PNG with AI-generated provenance metadata and saves it to
     * the gallery. A provenance failure never blocks saving; it is logged without any content.
     */
    fun onSaveImage(message: ChatUiModel.Message) {
        screenModelScope.launch(AppDispatchersIO) {
            val provenance = message.provenance ?: newProvenance(GeneratedContentType.IMAGE)
            val encoded = try {
                val rgba = message.imageRgba
                val png = message.imagePng
                when {
                    rgba != null && message.imageWidth != null && message.imageHeight != null ->
                        GeneratedContentExporter.encodePng(
                            rgba, message.imageWidth, message.imageHeight, provenance,
                            visibleLabel = visibleLabelIfEnabled(),
                        )
                    png != null -> GeneratedContentExporter.apply(png, ContentMimeType.PNG, provenance)
                    else -> null
                }
            } catch (t: Throwable) {
                Logger.w { "Image encoding failed (${t::class.simpleName})" }
                null
            }
            if (encoded == null) {
                _sideEffects.trySend(ChatBotSideEffects.OnImageSaveFailed(localization.imageSaveError))
                return@launch
            }
            if (!encoded.provenanceApplied) {
                // Deliberately log only the error type: never prompts or pixel data.
                Logger.w { "Image provenance not applied (${encoded.provenanceError?.let { it::class.simpleName }})" }
            }
            val success = ImageSaver.saveImage(encoded.bytes, encoded.mimeType)
            _sideEffects.trySend(
                if (success) ChatBotSideEffects.OnImageSaved(localization.imageSavedToGallery)
                else ChatBotSideEffects.OnImageSaveFailed(localization.imageSaveError)
            )
        }
    }

    fun onSaveVideo(
        frames: List<ByteArray>,
        width: Int,
        height: Int,
        fps: Int,
        provenance: GeneratedContentProvenance? = null,
    ) {
        screenModelScope.launch(AppDispatchersIO) {
            val label = visibleLabelIfEnabled()
            val outFrames = if (label == null) frames else frames.map { VisibleLabel.apply(it, width, height, label) }
            val success = VideoSaver.saveVideo(
                outFrames, width, height, fps,
                provenance ?: newProvenance(GeneratedContentType.VIDEO),
            )
            if (success) {
                _sideEffects.trySend(ChatBotSideEffects.OnVideoSaved(localization.videoSavedToGallery))
            } else {
                _sideEffects.trySend(ChatBotSideEffects.OnVideoSaveFailed(localization.videoSaveError))
            }
        }
    }

    private data class VideoPacket(
        val frames: List<ByteArray>,
        val width: Int,
        val height: Int,
        val fps: Int,
    )

    private fun parseVideoPacket(packed: ByteArray): VideoPacket? {
        if (packed.size < 16) return null
        fun readInt(offset: Int): Int =
            (packed[offset].toInt() and 0xFF) or
            ((packed[offset + 1].toInt() and 0xFF) shl 8) or
            ((packed[offset + 2].toInt() and 0xFF) shl 16) or
            ((packed[offset + 3].toInt() and 0xFF) shl 24)
        val frameCount = readInt(0)
        val width = readInt(4)
        val height = readInt(8)
        val fps = readInt(12)
        val frameSize = width * height * 4
        if (frameCount <= 0 || width <= 0 || height <= 0 ||
            packed.size < 16 + frameCount.toLong() * frameSize) return null
        val frames = (0 until frameCount).map { i ->
            val offset = 16 + i * frameSize
            packed.copyOfRange(offset, offset + frameSize)
        }
        return VideoPacket(frames, width, height, fps)
    }

    private fun updateLastBotVideoFrames(frames: List<ByteArray>, width: Int, height: Int, fps: Int) {
        val messages = _conversation.value
        if (messages.isEmpty()) return
        val lastIndex = messages.lastIndex
        val last = messages[lastIndex]
        if (last.author == ChatUiModel.Author.bot) {
            _conversation.value = messages.toMutableList().apply {
                this[lastIndex] = last.copy(
                    text = "",
                    imagePng = null,
                    imageFileName = null,
                    imageRgba = null,
                    imageWidth = null,
                    imageHeight = null,
                    videoFrames = frames,
                    videoWidth = width,
                    videoHeight = height,
                    videoFps = fps,
                    provenance = newProvenance(GeneratedContentType.VIDEO),
                )
            }
        }
    }

    private fun updateLastBotMessage(text: String) {
        val messages = _conversation.value
        if (messages.isEmpty()) return
        val lastIndex = messages.lastIndex
        val last = messages[lastIndex]
        if (last.author == ChatUiModel.Author.bot) {
            _conversation.value = messages.toMutableList().apply {
                this[lastIndex] = last.copy(
                    text = text,
                    imagePng = null,
                    imageFileName = null,
                    imageRgba = null,
                    imageWidth = null,
                    imageHeight = null,
                    videoFrames = null,
                    videoWidth = null,
                    videoHeight = null,
                    videoFps = null,
                )
            }
        }
    }

    private fun updateLastBotImageRgba(
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        fileName: String,
    ) {
        val messages = _conversation.value
        if (messages.isEmpty()) return
        val lastIndex = messages.lastIndex
        val last = messages[lastIndex]
        if (last.author == ChatUiModel.Author.bot) {
            _conversation.value = messages.toMutableList().apply {
                this[lastIndex] = last.copy(
                    text = "",
                    imagePng = null,
                    imageFileName = fileName,
                    imageRgba = rgbaBytes,
                    imageWidth = width,
                    imageHeight = height,
                    provenance = newProvenance(GeneratedContentType.IMAGE),
                )
            }
        }
    }

    private fun updateLastBotImage(pngBytes: ByteArray, fileName: String) {
        val messages = _conversation.value
        if (messages.isEmpty()) return
        val lastIndex = messages.lastIndex
        val last = messages[lastIndex]
        if (last.author == ChatUiModel.Author.bot) {
            _conversation.value = messages.toMutableList().apply {
                this[lastIndex] = last.copy(
                    text = "",
                    imagePng = pngBytes,
                    imageFileName = fileName,
                    provenance = newProvenance(GeneratedContentType.IMAGE),
                )
            }
        }
    }

    fun downloadDefaultModel() {
        val models = _state.value.generateModels
        if (models.isEmpty()) return
        val default = models.firstOrNull {
            it.name.contains("gemma 3", ignoreCase = true) ||
                    it.name.contains("gemma3", ignoreCase = true)
        } ?: models.first()
        _state.value = _state.value.copy(
            isInitialSetup = true,
            initialSetupModelName = default.name,
            initialSetupProgress = 0
        )
        onDownloadModel(default)
    }

    fun onDownloadModel(model: LlamaModel) {
        val url = model.url
        val existingJob = downloadJobs[url]
        if (existingJob?.isActive == true) return

        val job = screenModelScope.launch(AppDispatchersIO) {
            updateDownload(url) { it.copy(inProgress = true, progress = 0, done = false, error = null) }

            modelDownloadOrchestrator.download(model).collect { ev ->
                when (ev) {
                    is DownloadEvent.Progress -> {
                        updateDownload(url) { it.copy(inProgress = true, progress = ev.percent) }
                        val isGenerateModel = _state.value.generateModels.any { it.url == url }
                        if (_state.value.isInitialSetup && isGenerateModel) {
                            _state.value = _state.value.copy(initialSetupProgress = ev.percent)
                        }
                    }

                    is DownloadEvent.Completed -> {
                        updateDownload(url) {
                            it.copy(inProgress = false, progress = 100, done = true, error = null)
                        }

                        val rawPath = persistedPathForDownloadedModel(model, ev.localPath)
                        val persistedPath = migrateModelPathIfNeeded(model.name, rawPath)
                        getModelsUseCase.saveModelPath(model.name, persistedPath)

                        _state.value = _state.value.copy(
                            embedModels = _state.value.embedModels.map {
                                if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                            },
                            generateModels = _state.value.generateModels.map {
                                if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                            },
                            sttModels = _state.value.sttModels.map {
                                if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                            },
                            stableDiffusionModels = _state.value.stableDiffusionModels.map {
                                if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                            },
                            vlmModels = _state.value.vlmModels.map {
                                if (it.url == url) it.copy(fileName = persistedPath, localPath = persistedPath) else it
                            },
                        )

                        // Auto-initialize generate model if none is loaded yet
                        val isGenerateModel = _state.value.generateModels.any { it.url == url }
                        if (isGenerateModel && !_state.value.isGenerateModelLoaded && persistedPath.isNotBlank()) {
                            val loaded = initGenerateModelWithAdapters(persistedPath)
                            if (loaded) {
                                getModelsUseCase.saveLastGenerateModelName(model.name)
                                _state.value = _state.value.copy(
                                    selectedGenerateModelName = model.name,
                                    isGenerateModelLoaded = true,
                                    isInitialSetup = false
                                )
                                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                            } else {
                                if (_state.value.isInitialSetup) {
                                    _state.value = _state.value.copy(isInitialSetup = false)
                                }
                                _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
                            }
                        } else if (isGenerateModel && _state.value.isInitialSetup) {
                            _state.value = _state.value.copy(isInitialSetup = false)
                        }

                        // Auto-initialize STT model if none is loaded yet
                        val isSttModel = _state.value.sttModels.any { it.url == url }
                        if (isSttModel && !_state.value.isSttModelLoaded && persistedPath.isNotBlank()) {
                            val loaded = WhisperBridge.initModel(persistedPath)
                            if (loaded) {
                                _state.value = _state.value.copy(
                                    selectedSttModelName = model.name,
                                    isSttModelLoaded = true
                                )
                                _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoaded)
                            } else {
                                _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
                            }
                        }

                        // Auto-initialize SD model if none is loaded yet
                        val isSdModel = _state.value.stableDiffusionModels.any { it.url == url }
                        if (isSdModel && !_state.value.isStableDiffusionModelLoaded && persistedPath.isNotBlank()) {
                            val sdModel = _state.value.stableDiffusionModels.firstOrNull { it.url == url } ?: model
                            val vaePath = resolveCompanionPath(sdModel, "vae")
                            val t5xxlPath = resolveCompanionPath(sdModel, "t5xxl")
                            val clipVisionPath = resolveCompanionPath(sdModel, "clip_vision")
                            val loaded = withTimeoutOrNull(300_000L) {
                                StableDiffusionBridge.initModel(persistedPath, vaePath = vaePath, t5xxlPath = t5xxlPath, clipVisionPath = clipVisionPath)
                            } ?: false
                            if (loaded) {
                                _state.value = _state.value.copy(
                                    selectedStableDiffusionModelName = model.name,
                                    isStableDiffusionModelLoaded = true,
                                    isVideoGenerationSupported = StableDiffusionBridge.supportsVideoGeneration()
                                )
                                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoaded)
                            } else {
                                _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoadError)
                            }
                        }

                        // Download SD companion files; also re-init with full companions once all arrive
                        val sdModelForCompanions = _state.value.stableDiffusionModels.firstOrNull { it.url == url }
                        sdModelForCompanions?.let { m ->
                            downloadCompanionIfNeeded(m, "vae", m.vaeUrl)
                            downloadCompanionIfNeeded(m, "t5xxl", m.t5xxlUrl)
                            downloadCompanionIfNeeded(m, "clip_vision", m.clipVisionUrl)
                        }

                        // If this is a VLM model with an mmproj companion, download the mmproj too
                        if (model.isVlm) {
                            val mmprojUrl = model.mmprojUrl ?: return@collect
                            downloadMmprojIfNeeded(model, mmprojUrl, persistedPath)
                        }
                    }

                    is DownloadEvent.Failed -> {
                        updateDownload(url) {
                            it.copy(inProgress = false, done = false, error = ev.message)
                        }
                        val isGenerateModel = _state.value.generateModels.any { it.url == url }
                        if (_state.value.isInitialSetup && isGenerateModel) {
                            _state.value = _state.value.copy(isInitialSetup = false)
                        }
                    }
                }
            }
        }

        downloadJobs[url] = job
    }

    fun onCancelDownload(model: LlamaModel) {
        val url = model.url
        downloadJobs[url]?.cancel()
        downloadJobs.remove(url)

        modelDownloadOrchestrator.cancel(model)

        updateDownload(url) {
            it.copy(inProgress = false, done = false, progress = 0, error = localization.downloadCancelled)
        }
    }

    fun onDownloadCompanions(model: LlamaModel) {
        downloadCompanionIfNeeded(model, "vae", model.vaeUrl)
        downloadCompanionIfNeeded(model, "t5xxl", model.t5xxlUrl)
        downloadCompanionIfNeeded(model, "clip_vision", model.clipVisionUrl)
    }

    /**
     * Lets the user pick a model file already on disk and registers it in [category] without
     * copying it. The file is referenced in place, so removing the model never deletes it.
     */
    fun onImportLocalModel(category: ModelCategory) {
        if (PlatformInfo.isWasm) return
        screenModelScope.launch {
            try {
                val file = FileKit.openFilePicker(
                    type = FileKitType.File(extensions = listOf("gguf", "bin", "safetensors")),
                ) ?: return@launch
                val path = file.localAbsolutePath()
                // Android hands back content:// URIs, which native inference can't open.
                if (path.contains("://")) {
                    _sideEffects.trySend(ChatBotSideEffects.OnImportFailed(getCurrentLocalization().importFromFileUnsupported))
                    return@launch
                }
                val name = file.name.substringBeforeLast('.')
                val alreadyAdded = (_state.value.generateModels + _state.value.embedModels + _state.value.sttModels +
                    _state.value.stableDiffusionModels + _state.value.vlmModels + _state.value.loraModels).any { it.name == name }
                if (alreadyAdded) return@launch

                val model = LlamaModel(
                    name = name,
                    url = "",
                    sizeMb = 0,
                    fileName = path,
                    localPath = path,
                    source = ModelSource.UserImported,
                )
                getModelsUseCase.saveCustomUrlModel(model, category)
                getModelsUseCase.saveModelPath(model.name, path)
                _state.update { s ->
                    when (category) {
                        ModelCategory.Generate -> s.copy(generateModels = s.generateModels + model)
                        ModelCategory.Stt -> s.copy(sttModels = s.sttModels + model)
                        ModelCategory.StableDiffusion -> s.copy(stableDiffusionModels = s.stableDiffusionModels + model)
                        ModelCategory.Vlm -> s.copy(vlmModels = s.vlmModels + model)
                        ModelCategory.Embed -> s.copy(embedModels = s.embedModels + model)
                        ModelCategory.Lora -> s.copy(loraModels = s.loraModels + model)
                    }
                }
            } catch (t: Throwable) {
                Logger.e(t) { "LlamaVM - failed to import local model" }
            }
        }
    }

    fun onDownloadFromUrl(url: String, name: String, category: ModelCategory) {
        if (downloadJobs[url]?.isActive == true) return

        val existsInCategory = when (category) {
            ModelCategory.Generate -> _state.value.generateModels.any { it.url == url }
            ModelCategory.Stt -> _state.value.sttModels.any { it.url == url }
            ModelCategory.StableDiffusion -> _state.value.stableDiffusionModels.any { it.url == url }
            ModelCategory.Vlm -> _state.value.vlmModels.any { it.url == url }
            ModelCategory.Embed -> _state.value.embedModels.any { it.url == url }
            ModelCategory.Lora -> _state.value.loraModels.any { it.url == url }
        }
        if (existsInCategory) return

        val model = LlamaModel(
            name = name,
            url = url,
            sizeMb = 0,
            source = ModelSource.CustomUrlDownload,
        )

        getModelsUseCase.saveCustomUrlModel(model, category)

        _state.update { s ->
            when (category) {
                ModelCategory.Generate -> s.copy(generateModels = s.generateModels + model)
                ModelCategory.Stt -> s.copy(sttModels = s.sttModels + model)
                ModelCategory.StableDiffusion -> s.copy(stableDiffusionModels = s.stableDiffusionModels + model)
                ModelCategory.Vlm -> s.copy(vlmModels = s.vlmModels + model)
                ModelCategory.Embed -> s.copy(embedModels = s.embedModels + model)
                ModelCategory.Lora -> s.copy(loraModels = s.loraModels + model)
            }
        }

        val job = screenModelScope.launch(AppDispatchersIO) {
            updateDownload(url) { it.copy(inProgress = true, progress = 0, done = false, error = null) }

            modelDownloadOrchestrator.download(model).collect { ev ->
                when (ev) {
                    is DownloadEvent.Progress -> {
                        updateDownload(url) { it.copy(inProgress = true, progress = ev.percent) }
                    }

                    is DownloadEvent.Completed -> {
                        updateDownload(url) { it.copy(inProgress = false, progress = 100, done = true, error = null) }

                        val rawPath = persistedPathForDownloadedModel(model, ev.localPath)
                        val persistedPath = migrateModelPathIfNeeded(model.name, rawPath)
                        getModelsUseCase.saveModelPath(model.name, persistedPath)
                        runCatching { getModelsUseCase.updateCustomUrlModelPath(model.name, persistedPath) }

                        val updatedModel = model.copy(localPath = persistedPath, fileName = persistedPath)
                        _state.update { s ->
                            when (category) {
                                ModelCategory.Generate -> s.copy(generateModels = s.generateModels.map { if (it.url == url) updatedModel else it })
                                ModelCategory.Stt -> s.copy(sttModels = s.sttModels.map { if (it.url == url) updatedModel else it })
                                ModelCategory.StableDiffusion -> s.copy(stableDiffusionModels = s.stableDiffusionModels.map { if (it.url == url) updatedModel else it })
                                ModelCategory.Vlm -> s.copy(vlmModels = s.vlmModels.map { if (it.url == url) updatedModel else it })
                                ModelCategory.Embed -> s.copy(embedModels = s.embedModels.map { if (it.url == url) updatedModel else it })
                                ModelCategory.Lora -> s.copy(loraModels = s.loraModels.map { if (it.url == url) updatedModel else it })
                            }
                        }

                        if (persistedPath.isNotBlank()) {
                            autoLoadCustomModel(updatedModel, persistedPath, category)
                        }
                    }

                    is DownloadEvent.Failed -> {
                        updateDownload(url) { it.copy(inProgress = false, done = false, error = ev.message) }
                    }
                }
            }
        }
        downloadJobs[url] = job
    }

    /**
     * Models chosen from a Hugging Face link download in the app ([com.llamatik.app.feature.deeplink.ModelImports]),
     * not here. This shows their progress like any other download, adds a finished one to the lists, and loads
     * it when the import screen asks.
     */
    private fun observeModelImports() {
        val imports = modelImports ?: return
        screenModelScope.launch {
            imports.downloads.collect { all ->
                all.forEach { (url, download) ->
                    val wanted = when (val status = download.status) {
                        is com.llamatik.app.feature.deeplink.ImportStatus.Running -> DownloadState(inProgress = true, progress = status.percent)
                        is com.llamatik.app.feature.deeplink.ImportStatus.Finished -> DownloadState(progress = 100, done = true)
                        is com.llamatik.app.feature.deeplink.ImportStatus.Failed -> DownloadState(error = status.message)
                    }
                    if (_downloadStates.value[url] != wanted) updateDownload(url) { wanted }
                }
            }
        }
        screenModelScope.launch {
            imports.completed.collect { imported -> addImportedModel(imported.model, imported.category) }
        }
        screenModelScope.launch(AppDispatchersIO) {
            imports.loads.collect { imported ->
                autoLoadCustomModel(imported.model, imported.model.localPath.orEmpty(), imported.category)
            }
        }
    }

    private fun addImportedModel(model: LlamaModel, category: ModelCategory) {
        fun List<LlamaModel>.withModel() =
            if (any { it.url == model.url }) map { if (it.url == model.url) model else it } else this + model
        _state.update { s ->
            when (category) {
                ModelCategory.Generate -> s.copy(generateModels = s.generateModels.withModel())
                ModelCategory.Stt -> s.copy(sttModels = s.sttModels.withModel())
                ModelCategory.StableDiffusion -> s.copy(stableDiffusionModels = s.stableDiffusionModels.withModel())
                ModelCategory.Vlm -> s.copy(vlmModels = s.vlmModels.withModel())
                ModelCategory.Embed -> s.copy(embedModels = s.embedModels.withModel())
                ModelCategory.Lora -> s.copy(loraModels = s.loraModels.withModel())
            }
        }
    }

    private suspend fun autoLoadCustomModel(model: LlamaModel, path: String, category: ModelCategory) {
        when (category) {
            ModelCategory.Generate -> {
                val loaded = initGenerateModelWithAdapters(path)
                if (loaded) {
                    getModelsUseCase.saveLastGenerateModelName(model.name)
                    _state.update { s -> s.copy(selectedGenerateModelName = model.name, isGenerateModelLoaded = true) }
                    _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoaded)
                } else {
                    _sideEffects.trySend(ChatBotSideEffects.OnGenerateModelLoadError)
                }
            }
            ModelCategory.Stt -> {
                val loaded = WhisperBridge.initModel(path)
                if (loaded) {
                    _state.update { s -> s.copy(selectedSttModelName = model.name, isSttModelLoaded = true) }
                    _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoaded)
                } else {
                    _sideEffects.trySend(ChatBotSideEffects.OnSttModelLoadError)
                }
            }
            ModelCategory.StableDiffusion -> {
                val vaePath = resolveCompanionPath(model, "vae")
                val t5xxlPath = resolveCompanionPath(model, "t5xxl")
                val clipVisionPath = resolveCompanionPath(model, "clip_vision")
                val loaded = withTimeoutOrNull(300_000L) {
                    StableDiffusionBridge.initModel(path, vaePath = vaePath, t5xxlPath = t5xxlPath, clipVisionPath = clipVisionPath)
                } ?: false
                if (loaded) {
                    _state.update { s -> s.copy(
                        selectedStableDiffusionModelName = model.name,
                        isStableDiffusionModelLoaded = true,
                        isVideoGenerationSupported = StableDiffusionBridge.supportsVideoGeneration()
                    ) }
                    _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoaded)
                } else {
                    _sideEffects.trySend(ChatBotSideEffects.OnStableDiffusionModelLoadError)
                }
            }
            ModelCategory.Embed -> {
                val loaded = LlamaBridge.initEmbedModel(path)
                if (loaded) {
                    _state.update { s -> s.copy(selectedEmbedModelName = model.name, isEmbedModelLoaded = true) }
                    _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoaded)
                } else {
                    _sideEffects.trySend(ChatBotSideEffects.OnEmbedModelLoadError)
                }
            }
            ModelCategory.Vlm -> {
                // VLM requires a companion mmproj model — skip auto-load
            }
            ModelCategory.Lora -> {
                // An adapter is switched on by the user, once it matches the loaded text model
            }
        }
    }

    private fun downloadMmprojIfNeeded(vlmModel: LlamaModel, mmprojUrl: String, modelLocalPath: String) {
        val existingJob = downloadJobs[mmprojUrl]
        if (existingJob?.isActive == true) return

        val job = screenModelScope.launch(AppDispatchersIO) {
            updateDownload(mmprojUrl) { it.copy(inProgress = true, progress = 0, done = false, error = null) }

            val mmprojModel = LlamaModel(
                name = "${vlmModel.name}_mmproj",
                url  = mmprojUrl,
                sizeMb = vlmModel.mmprojSizeMb,
            )
            modelDownloadOrchestrator.download(mmprojModel).collect { ev ->
                when (ev) {
                    is DownloadEvent.Progress -> {
                        updateDownload(mmprojUrl) { it.copy(inProgress = true, progress = ev.percent) }
                    }
                    is DownloadEvent.Completed -> {
                        updateDownload(mmprojUrl) {
                            it.copy(inProgress = false, progress = 100, done = true, error = null)
                        }
                        val rawMmprojPath = persistedPathForDownloadedModel(mmprojModel, ev.localPath)
                        val mmprojPath = migrateModelPathIfNeeded("${vlmModel.name}_mmproj", rawMmprojPath)
                        getModelsUseCase.saveModelPath("${vlmModel.name}_mmproj", mmprojPath)

                        _state.value = _state.value.copy(
                            vlmModels = _state.value.vlmModels.map {
                                if (it.url == vlmModel.url) it.copy(mmprojLocalPath = mmprojPath) else it
                            }
                        )

                        // Auto-load VLM once both model and mmproj are available
                        if (!_state.value.isVlmModelLoaded) {
                            val modelPath = resolveAndMigratePath(vlmModel)
                            if (!modelPath.isNullOrBlank()) {
                                val loaded = MultimodalBridge.initModel(modelPath, mmprojPath)
                                if (loaded) {
                                    _state.value = _state.value.copy(
                                        selectedVlmModelName = vlmModel.name,
                                        isVlmModelLoaded = true,
                                        vlmCapabilities = MultimodalBridge.getCapabilities()
                                    )
                                    _sideEffects.trySend(ChatBotSideEffects.OnVlmModelLoaded)
                                }
                            }
                        }
                    }
                    is DownloadEvent.Failed -> {
                        updateDownload(mmprojUrl) {
                            it.copy(inProgress = false, done = false, error = ev.message)
                        }
                        Logger.e { "Failed to download mmproj for ${vlmModel.name}: ${ev.message}" }
                    }
                }
            }
        }
        downloadJobs[mmprojUrl] = job
    }

    fun onDeleteModel(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            try {
                Logger.d("LlamaVM - deleting model ${model.name}")

                val path = resolveAndMigratePath(model)

                if (!path.isNullOrEmpty() && model.source != ModelSource.UserImported) {
                    Logger.d("LlamaVM - delete model file at $path")
                    try {
                        if (!model.isSplit) LlamatikTempFile(model.name).delete(path)
                    } catch (e: Throwable) {
                        Logger.e(e) { "LlamaVM - failed to delete file at $path" }
                    }
                }

                if (model.isSplit) deleteSplitFiles(model)

                getModelsUseCase.deleteModelPath(model)
                if (model.source == ModelSource.CustomUrlDownload || model.source == ModelSource.UserImported) {
                    runCatching { getModelsUseCase.deleteCustomUrlModel(model.name) }
                }
                // Also delete the mmproj companion if this is a VLM model
                if (model.isVlm) {
                    runCatching {
                        val mmprojPath = model.mmprojLocalPath
                        if (!mmprojPath.isNullOrBlank()) {
                            LlamatikTempFile("${model.name}_mmproj").delete(mmprojPath)
                        }
                    }
                    getModelsUseCase.deleteModelPath(LlamaModel(name = "${model.name}_mmproj", url = "", sizeMb = 0))
                }
                if (_state.value.loraModels.any { it.name == model.name }) removeLoraAdapter(model.name)
                val isCustom = model.source == ModelSource.CustomUrlDownload || model.source == ModelSource.UserImported
                // Local files have a blank URL, so they must be matched by name.
                val isSame = { it: LlamaModel ->
                    if (model.source == ModelSource.UserImported) it.name == model.name else it.url == model.url
                }
                _state.value = _state.value.copy(
                    embedModels = if (isCustom) _state.value.embedModels.filterNot(isSame)
                        else _state.value.embedModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null) else it },
                    generateModels = if (isCustom) _state.value.generateModels.filterNot(isSame)
                        else _state.value.generateModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null) else it },
                    sttModels = if (isCustom) _state.value.sttModels.filterNot(isSame)
                        else _state.value.sttModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null) else it },
                    stableDiffusionModels = if (isCustom) _state.value.stableDiffusionModels.filterNot(isSame)
                        else _state.value.stableDiffusionModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null) else it },
                    vlmModels = if (isCustom) _state.value.vlmModels.filterNot(isSame)
                        else _state.value.vlmModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null, mmprojLocalPath = null) else it },
                    loraModels = if (isCustom) _state.value.loraModels.filterNot(isSame)
                        else _state.value.loraModels.map { if (isSame(it)) it.copy(fileName = null, localPath = null) else it },
                    selectedSttModelName = if (_state.value.selectedSttModelName == model.name) null else _state.value.selectedSttModelName,
                    isSttModelLoaded = if (_state.value.selectedSttModelName == model.name) false else _state.value.isSttModelLoaded,
                    selectedStableDiffusionModelName = if (_state.value.selectedStableDiffusionModelName == model.name) null else _state.value.selectedStableDiffusionModelName,
                    isStableDiffusionModelLoaded = if (_state.value.selectedStableDiffusionModelName == model.name) false else _state.value.isStableDiffusionModelLoaded,
                    isVideoGenerationSupported = if (_state.value.selectedStableDiffusionModelName == model.name) false else _state.value.isVideoGenerationSupported,
                    selectedVlmModelName = if (_state.value.selectedVlmModelName == model.name) null else _state.value.selectedVlmModelName,
                    isVlmModelLoaded = if (_state.value.selectedVlmModelName == model.name) false else _state.value.isVlmModelLoaded,
                    vlmCapabilities = if (_state.value.selectedVlmModelName == model.name) MultimodalCapabilities.NONE else _state.value.vlmCapabilities,
                )
            } catch (t: Throwable) {
                Logger.e(t) { "LlamaVM - error deleting model ${model.name}" }
            }
        }
    }

    /**
     * Removes every file of a split model, finished or half downloaded, and the folder they were in. It goes
     * by the file names in the catalog, not by a saved path, because a download that was never finished has none.
     */
    private fun deleteSplitFiles(model: LlamaModel) {
        val root = ModelStorage.modelsDirectory() ?: return
        val folder = "$root/${SplitGguf.folderName(model.name)}"
        model.allFiles.map { SplitGguf.fileNameOf(it.url) }.forEach { name ->
            ModelStorage.delete("$folder/$name")
            ModelStorage.delete("$folder/$name.part")
        }
        ModelStorage.deleteFolderIfEmpty(folder)
    }

    fun onUnloadModel(model: LlamaModel, category: ModelCategory) {
        screenModelScope.launch(AppDispatchersIO) {
            Logger.d("LlamaVM - unloading model ${model.name}")
            runCatching {
                when (category) {
                    ModelCategory.Generate -> LlamaBridge.shutdown()
                    ModelCategory.Embed -> LlamaBridge.shutdown()
                    ModelCategory.Stt -> WhisperBridge.release()
                    ModelCategory.StableDiffusion -> StableDiffusionBridge.release()
                    ModelCategory.Vlm -> MultimodalBridge.release()
                    ModelCategory.Lora -> removeLoraAdapter(model.name)
                }
            }
            if (category == ModelCategory.Generate || category == ModelCategory.Embed) {
                // Shutting the model down drops its adapters. The chosen ones stay saved for the next load.
                loraHandles.clear()
                _state.update { it.copy(activeLoraAdapterNames = emptySet()) }
            }
            _state.update { s ->
                when (category) {
                    ModelCategory.Generate -> s.copy(
                        selectedGenerateModelName = if (s.selectedGenerateModelName == model.name) null else s.selectedGenerateModelName,
                        isGenerateModelLoaded = if (s.selectedGenerateModelName == model.name) false else s.isGenerateModelLoaded,
                    )
                    ModelCategory.Embed -> s.copy(
                        selectedEmbedModelName = if (s.selectedEmbedModelName == model.name) null else s.selectedEmbedModelName,
                        isEmbedModelLoaded = if (s.selectedEmbedModelName == model.name) false else s.isEmbedModelLoaded,
                    )
                    ModelCategory.Stt -> s.copy(
                        selectedSttModelName = if (s.selectedSttModelName == model.name) null else s.selectedSttModelName,
                        isSttModelLoaded = if (s.selectedSttModelName == model.name) false else s.isSttModelLoaded,
                    )
                    ModelCategory.StableDiffusion -> s.copy(
                        selectedStableDiffusionModelName = if (s.selectedStableDiffusionModelName == model.name) null else s.selectedStableDiffusionModelName,
                        isStableDiffusionModelLoaded = if (s.selectedStableDiffusionModelName == model.name) false else s.isStableDiffusionModelLoaded,
                        isVideoGenerationSupported = if (s.selectedStableDiffusionModelName == model.name) false else s.isVideoGenerationSupported,
                    )
                    ModelCategory.Vlm -> s.copy(
                        selectedVlmModelName = if (s.selectedVlmModelName == model.name) null else s.selectedVlmModelName,
                        isVlmModelLoaded = if (s.selectedVlmModelName == model.name) false else s.isVlmModelLoaded,
                        vlmCapabilities = if (s.selectedVlmModelName == model.name) MultimodalCapabilities.NONE else s.vlmCapabilities,
                    )
                    ModelCategory.Lora -> s
                }
            }
        }
    }

    // ---- LoRA adapters ----
    // The engine drops adapters whenever it loads a model, so the chosen ones are saved by name and applied again
    // after every generate-model load (see [initGenerateModelWithAdapters]).

    /** Adapter name -> engine handle, for the adapters applied to the loaded text model. */
    private val loraHandles = mutableMapOf<String, Int>()

    private fun savedLoraAdapterNames(): Set<String> =
        settings.getString(LORA_ACTIVE_ADAPTERS_KEY, "").split('\n').filter { it.isNotBlank() }.toSet()

    private fun persistActiveLoraAdapters(names: Set<String>) {
        settings.putString(LORA_ACTIVE_ADAPTERS_KEY, names.joinToString("\n"))
    }

    /** Loads the text model, then applies the adapters the user had switched on. */
    private fun initGenerateModelWithAdapters(path: String): Boolean {
        val loaded = LlamaBridge.initGenerateModel(path)
        loraHandles.clear()
        _state.update { it.copy(activeLoraAdapterNames = emptySet()) }
        if (loaded) reapplyLoraAdapters()
        return loaded
    }

    private fun reapplyLoraAdapters() {
        val wanted = savedLoraAdapterNames()
        if (wanted.isEmpty()) return
        val applied = mutableSetOf<String>()
        for (model in _state.value.loraModels.filter { it.name in wanted }) {
            val path = resolveAndMigratePath(model)
            if (path.isNullOrBlank()) continue
            val handle = LlamaBridge.loadLoraAdapter(path, 1f)
            if (handle >= 0) {
                loraHandles[model.name] = handle
                applied += model.name
            } else {
                Logger.w { "LlamaVM - LoRA adapter ${model.name} does not match the loaded model" }
            }
        }
        kvCacheValid = false
        _state.update { it.copy(activeLoraAdapterNames = applied) }
    }

    /** Switches an adapter on for the loaded text model. */
    fun onLoraAdapterSelected(model: LlamaModel) {
        screenModelScope.launch(AppDispatchersIO) {
            val localization = getCurrentLocalization()
            if (!_state.value.isGenerateModelLoaded) {
                _sideEffects.trySend(ChatBotSideEffects.OnImportFailed(localization.loraNeedsGenerateModel))
                return@launch
            }
            if (loraHandles.containsKey(model.name)) return@launch
            val path = resolveAndMigratePath(model)
            val handle = if (path.isNullOrBlank()) -1 else LlamaBridge.loadLoraAdapter(path, 1f)
            if (handle < 0) {
                _sideEffects.trySend(ChatBotSideEffects.OnImportFailed(localization.loraLoadFailed))
                return@launch
            }
            loraHandles[model.name] = handle
            kvCacheValid = false
            persistActiveLoraAdapters(savedLoraAdapterNames() + model.name)
            _state.update { it.copy(activeLoraAdapterNames = it.activeLoraAdapterNames + model.name) }
        }
    }

    /** Switches an adapter off and forgets that the user wanted it. The file stays. */
    private fun removeLoraAdapter(name: String) {
        loraHandles.remove(name)?.let { LlamaBridge.unloadLoraAdapter(it) }
        kvCacheValid = false
        persistActiveLoraAdapters(savedLoraAdapterNames() - name)
        _state.update { it.copy(activeLoraAdapterNames = it.activeLoraAdapterNames - name) }
    }

    fun onSpeak(text: String) {
        if (!ttsEngine.isAvailable) return
        screenModelScope.launch {
            runCatching {
                ttsEngine.speak(text, interrupt = true)
            }.onFailure {
                Logger.withTag("TTS").w(it) { "TTS speak failed" }
            }
        }
    }

    /**
     * Remove all downloaded model files, clear saved model paths, and delete persisted PDF RAG store.
     * Updates view state accordingly.
     */
    fun onClearAllCachedModels() {
        screenModelScope.launch(AppDispatchersIO) {
            try {
                val allModels = (_state.value.generateModels +
                        _state.value.embedModels +
                        _state.value.sttModels +
                        _state.value.stableDiffusionModels +
                        _state.value.vlmModels +
                        _state.value.loraModels)
                    .filter { it.source != ModelSource.UserImported } // never touch user's own files
                    .distinctBy { it.url }

                for (model in allModels) {
                    try {
                        val path = resolveAndMigratePath(model)
                        if (!path.isNullOrBlank()) {
                            runCatching { LlamatikTempFile(model.name).delete(path) }
                        }
                    } catch (t: Throwable) {
                        Logger.e(t) { "Failed deleting model file for ${model.name}" }
                    }
                    runCatching { getModelsUseCase.deleteModelPath(model) }
                }

                // Delete persisted RAG store
                runCatching { AppStorage.delete(PDF_RAG_STORE_PATH) }

                vectorStore = null

                runCatching { LlamaBridge.clearLoraAdapters() }
                loraHandles.clear()
                persistActiveLoraAdapters(emptySet())

                _state.update { s ->
                    s.copy(
                        loraModels = s.loraModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null) },
                        activeLoraAdapterNames = emptySet(),
                        generateModels = s.generateModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null) },
                        embedModels = s.embedModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null) },
                        sttModels = s.sttModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null) },
                        stableDiffusionModels = s.stableDiffusionModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null) },
                        vlmModels = s.vlmModels.map { if (it.source == ModelSource.UserImported) it else it.copy(localPath = null, fileName = null, mmprojLocalPath = null) },
                        selectedEmbedModelName = null,
                        selectedGenerateModelName = null,
                        selectedSttModelName = null,
                        selectedStableDiffusionModelName = null,
                        selectedVlmModelName = null,
                        isEmbedModelLoaded = false,
                        isGenerateModelLoaded = false,
                        isSttModelLoaded = false,
                        isStableDiffusionModelLoaded = false,
                        isVideoGenerationSupported = false,
                        isVlmModelLoaded = false,
                        vlmCapabilities = MultimodalCapabilities.NONE,
                        ragPdfFileName = null,
                        isRagIndexing = false,
                        ragIndexingProgress = 0,
                        ragChunksCount = 0
                    )
                }

                _sideEffects.trySend(
                    ChatBotSideEffects.OnCacheCleared(localization.allCachedModelsRemoved)
                )

            } catch (t: Throwable) {
                Logger.e(t) { "Failed to clear cached models / RAG" }

                _sideEffects.trySend(
                    ChatBotSideEffects.OnCacheClearFailed(
                        t.message ?: localization.unknownError
                    )
                )
            }
        }
    }

    fun onStopSpeaking() {
        runCatching { ttsEngine.stop() }
    }

    fun String.urlToFileName(): String {
        val filename = this.substring(this.lastIndexOf("/") + 1).removeExtension()
        return UrlEncoderUtil.decode(filename)
    }

    fun String.removeExtension(): String {
        val lastIndex = this.lastIndexOf('.')
        if (lastIndex != -1) {
            return this.substring(0, lastIndex)
        }
        return this
    }

    override fun onDispose() {
        activeRequestId = null
        kvCacheValid = false
        activeSession?.cancel()
        activeSession?.close()
        activeSession = null
        _state.value = _state.value.copy(isGenerating = false)
        // Only the last live instance may free the shared native model; otherwise closing e.g. the
        // model catalog would unload the model the chat tab is still using, and the next prompt
        // would fail with "generator not ready" while the UI still shows a loaded model.
        var remaining = 0
        liveInstances.update { (it - 1).coerceAtLeast(0).also { n -> remaining = n } }
        if (remaining == 0) {
            startedGeneratorPath = null
            LlamaBridge.shutdown()
        } else {
            Logger.d("LlamaVM - onDispose: $remaining other instance(s) alive, keeping the native model loaded")
        }
    }

    private fun sanitizeForRag(s: String): String {
        val noQa = s.replace(Regex("(?mi)^\\s*(User|Question|Assistant|Answer)\\s*:\\s*.*$"), "")
        val lines = noQa.lines().filterNot { line ->
            val w = line.trim().split(Regex("\\s+")).size
            w in 2..8 && !line.contains('.') && line == line.split(' ')
                .joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
        }
        return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private suspend fun loadPersistedPdfRagStoreIfAny() {
        val bytes = AppStorage.readBytes(PDF_RAG_STORE_PATH) ?: return
        val json = Json { ignoreUnknownKeys = true }
        val persisted = json.decodeFromString(PersistedRagStore.serializer(), bytes.decodeToString())

        vectorStore = persisted.vectorStore
        _state.value = _state.value.copy(
            ragPdfFileName = persisted.pdfFileName,
            isRagIndexing = false,
            ragIndexingProgress = 100,
            ragChunksCount = persisted.vectorStore.items.size,
        )
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun persistPdfRagStore(fileName: String, store: VectorStoreData) {
        val json = Json { encodeDefaults = true }
        val persisted = PersistedRagStore(
            pdfFileName = fileName,
            createdAtEpochMs = System.now().toEpochMilliseconds(),
            vectorStore = store,
        )
        val bytes = json.encodeToString(PersistedRagStore.serializer(), persisted).encodeToByteArray()
        AppStorage.writeBytes(PDF_RAG_STORE_PATH, bytes)
    }

    fun onPickVisionImage() {
        screenModelScope.launch {
            try {
                val file = FileKit.openFilePicker() ?: return@launch
                val ext = file.name.substringAfterLast('.', "").lowercase()
                if (ext !in setOf("jpg", "jpeg", "png", "bmp", "gif", "webp", "heic", "heif")) return@launch
                onVisionImageSelected(normalizeToJpegBytes(file.readBytes()))
            } catch (_: Throwable) {}
        }
    }

    fun onPickPdfForRag() {
        screenModelScope.launch {
            try {
                val file = FileKit.openFilePicker() ?: return@launch

                val fileName = file.name
                if (!fileName.lowercase().endsWith(".pdf")) {
                    emitBot(localization.pdfSelectFile)
                    return@launch
                }

                _state.update {
                    it.copy(
                        ragPdfFileName = fileName,
                        isRagIndexing = true,
                        ragIndexingProgress = 0,
                        ragChunksCount = 0
                    )
                }

                val pdfBytes = file.readBytes()
                val text = extractPdfText(pdfBytes).trim()
                if (text.isBlank()) {
                    _state.update { it.copy(isRagIndexing = false, ragIndexingProgress = 0) }
                    emitBot(localization.pdfExtractionError)
                    return@launch
                }

                if (!_state.value.isEmbedModelLoaded) {
                    _state.update { it.copy(isRagIndexing = false, ragIndexingProgress = 0) }
                    emitBot(localization.pdfEmbedModelNeededWarning)
                    return@launch
                }

                val chunks = chunkText(text, chunkSize = 1000, chunkOverlap = 200)
                    .filter { it.isNotBlank() }

                val capped = chunks.take(2_000)
                if (capped.isEmpty()) {
                    _state.update { it.copy(isRagIndexing = false, ragIndexingProgress = 0) }
                    emitBot(localization.pdfNoUsableChunksError)
                    return@launch
                }

                val items = ArrayList<VectorStoreItem>(capped.size)
                val total = capped.size

                for ((index, chunk) in capped.withIndex()) {
                    val vec = LlamaBridge.embed(chunk)

                    if (vec.isEmpty()) {
                        Logger.e { "RAG - embedding failed for chunk $index (empty vector); aborting PDF indexing" }
                        _state.update { it.copy(isRagIndexing = false, ragIndexingProgress = 0) }
                        emitBot(localization.pdfFailedToComputeEmbeddingsError)
                        return@launch
                    }

                    items += VectorStoreItem(
                        id = "${fileName}_${index}",
                        text = chunk,
                        vector = vec.toList(),
                        metadata = mapOf(
                            "source" to JsonPrimitive("pdf"),
                            "fileName" to JsonPrimitive(fileName),
                            "chunkIndex" to JsonPrimitive(index)
                        )
                    )

                    val progress = (((index + 1) * 100.0) / total.toDouble()).toInt().coerceIn(0, 100)
                    if (index % 10 == 0 || index == total - 1) {
                        _state.update { it.copy(ragIndexingProgress = progress) }
                    }
                }

                val store = VectorStoreData(items)

                vectorStore = store
                persistPdfRagStore(
                    fileName = fileName,
                    store = store
                )

                _state.update {
                    it.copy(
                        isRagIndexing = false,
                        ragIndexingProgress = 100,
                        ragChunksCount = items.size,
                        ragPdfFileName = fileName
                    )
                }

                emitBot("${localization.pdfIndexedForRAG}: $fileName (${items.size} chunks)")

            } catch (t: Throwable) {
                t.printStackTrace()
                _state.update { it.copy(isRagIndexing = false, ragIndexingProgress = 0) }
                emitBot("${localization.pdfFailedToLoadPDFForRAG}: ${t.message ?: localization.unknownError}")
            }
        }
    }

    fun onMessageSendWithEmbed(message: String) {
        if (_state.value.isGenerating) {
            Logger.d { "LlamaVM - onMessageSendWithEmbed ignored because generation is already active" }
            return
        }

        val question = message.trim()
        if (question.isBlank()) return

        screenModelScope.launch {
            _conversation.value += ChatUiModel.Message(question, ChatUiModel.Author.me)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
            _state.value = _state.value.copy(isGenerating = true)
            kvOwnerChatId = null

            withContext(AppDispatchersIO) {
                try {
                    val qArr = LlamaBridge.embed(question)
                    if (qArr.isEmpty()) {
                        emitBot(localization.failedToComputeEmbeddings)
                        _state.value = _state.value.copy(isGenerating = false)
                        return@withContext
                    }

                    val store = if (vectorStore != null) {
                        vectorStore!!
                    } else {
                        _state.value = _state.value.copy(isGenerating = false)
                        return@withContext emitBot(localization.thereIsAProblemWithAI)
                    }

                    val qVec = qArr.toList()

                    val topItems = retrieveContext(
                        queryVector = qVec,
                        questionText = question,
                        vectorStore = store,
                        poolSize = 80,
                        topContext = 4
                    )

                    if (topItems.isEmpty()) {
                        emitBot(localization.iDontHaveEnoughInfoInSources)
                        _sideEffects.trySend(ChatBotSideEffects.OnNoResults)
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        _state.value = _state.value.copy(isGenerating = false)
                        return@withContext
                    }

                    val bestCosine = topItems.maxOf { item -> cosineD(qVec, item.vector) }

                    Logger.d("RAG - best cosine=$bestCosine topItems=${topItems.size}")

                    if (bestCosine < COSINE_THRESHOLD) {
                        emitBot(localization.iDontHaveEnoughInfoInSources)
                        _sideEffects.trySend(ChatBotSideEffects.OnNoResults)
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        _state.value = _state.value.copy(isGenerating = false)
                        return@withContext
                    }

                    val rawContext = topItems.joinToString("\n\n") { sanitizeForRag(it.text) }
                    val compact = buildCompactContext(rawContext, question, hardLimit = 1600)

                    _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)

                    val chatHistory: List<ChatMessage> =
                        toChatMessages(_conversation.value.dropLast(1)).withLanguageHint()

                    val requestId = kotlin.random.Random.nextLong().toString()
                    activeRequestId = requestId

                    val acc = StringBuilder()
                    val generateSettings = _state.value.generateSettings
                    val priorBotTextsEmbed = chatHistory
                        .filter { it.role == ChatMessage.Role.Assistant }
                        .map { it.content }

                    activeSession?.close()
                    activeSession = null

                    val shouldContinueKv = kvCacheValid
                    kvCacheValid = false

                    ChatRunner.stream(
                        session = null,
                        continueKvCache = shouldContinueKv,
                        system = currentSystemPrompt(),
                        contexts = listOf(compact),
                        messages = chatHistory,
                        template = currentGenerateTemplate(),
                        maxTokens = generateSettings.maxTokens,
                        contextTokens = generateSettings.contextLength,
                        onDelta = { chunk ->
                            if (activeRequestId != requestId) return@stream
                            if (chunk.isEmpty()) return@stream

                            acc.append(chunk)
                            _conversation.value = _conversation.value.dropLast(1) +
                                    ChatUiModel.Message(acc.toString(), ChatUiModel.Author.bot)
                            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)

                            if (looksLikeEchoOrLoop(full = acc.toString(), user = question, priorBotTexts = priorBotTextsEmbed)) {
                                val trimmed = trimLoop(acc.toString(), user = question, priorBotTexts = priorBotTextsEmbed)
                                _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(trimmed, ChatUiModel.Author.bot)
                                LlamaBridge.nativeCancelGenerate()
                                kvCacheValid = false
                                activeRequestId = null
                                _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                                _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                            }
                            _state.value = _state.value.copy(isGenerating = false)
                        },
                        onComplete = { final ->
                            if (activeRequestId != requestId) return@stream
                            kvCacheValid = true
                            _conversation.value = _conversation.value.dropLast(1) +
                                    ChatUiModel.Message(final, ChatUiModel.Author.bot)
                            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                            notifyChatCompletedForReview()
                            _state.value = _state.value.copy(isGenerating = false)
                        },
                        onError = { err ->
                            if (activeRequestId != requestId) return@stream
                            kvCacheValid = false
                            _conversation.value = _conversation.value.dropLast(1) +
                                    ChatUiModel.Message(
                                        "${localization.thereIsAProblemWithAI}: $err",
                                        ChatUiModel.Author.bot
                                    )
                            _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                            _state.value = _state.value.copy(isGenerating = false)
                        }
                    )
                    activeSession = null
                } catch (t: Throwable) {
                    activeSession = null
                    kvCacheValid = false
                    t.printStackTrace()
                    emitBot(localization.thereIsAProblemWithAI)
                    _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                    _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                    _state.value = _state.value.copy(isGenerating = false)
                }
            }
        }
    }

    fun onMessageSendDirect(message: String) {
        if (_state.value.isGenerating) {
            Logger.d { "LlamaVM - onMessageSendDirect ignored because generation is already active" }
            return
        }

        val input = message.trim()
        if (input.isBlank()) return

        screenModelScope.launch {
            if (!_state.value.isTemporaryChat && currentChatId == null) {
                currentChatId = kotlin.random.Random.nextLong().toString()
            }

            _conversation.value += ChatUiModel.Message(input, ChatUiModel.Author.me)
            _sideEffects.trySend(ChatBotSideEffects.OnMessageLoading)
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
            _state.value = _state.value.copy(isGenerating = true)
            kvOwnerChatId = null

            withContext(AppDispatchersIO) {
                try {
                    persistCurrentConversationIfNeeded()

                    _conversation.value += ChatUiModel.Message("", ChatUiModel.Author.bot)

                    // Agent path: normal chat only (not companion mode)
                    if (systemPromptOverride == null && chatAgentCoordinator?.isAgentEnabled() == true) {
                        handleAgentMessage(input)
                        return@withContext
                    }

                    val chatHistory: List<ChatMessage> =
                        toChatMessages(_conversation.value.dropLast(1)).withLanguageHint()

                    val requestId = kotlin.random.Random.nextLong().toString()
                    activeRequestId = requestId

                    activeSession?.close()
                    activeSession = null

                    val acc = StringBuilder()
                    var completed = false
                    val priorBotTexts = chatHistory
                        .filter { it.role == ChatMessage.Role.Assistant }
                        .map { it.content }

                    fun looksLikeBabble(s: String): Boolean {
                        if (s.length < 60) return false
                        val tail = s.takeLast(200)
                        val collapsed = tail.replace("\\s+".toRegex(), " ").trim()
                        val commas = collapsed.count { it == ',' }
                        if (commas > 60) return true
                        val m =
                            Regex("""\b([A-Za-z0-9]{1,3})\b(?:[,\s]+\1\b){25,}""").find(collapsed)
                        return m != null
                    }

                    // --- Server routing ---
                    // Always fetch live status so we route correctly even when the server
                    // loaded a model after the initial connection (or when the first
                    // connection happened while HTTP was blocked).
                    val serverClient = serverConnectionRepository?.makeClientForActiveServer()
                    val liveServerStatus = serverClient?.let {
                        runCatching { it.getModelsStatus() }.getOrNull()
                    }
                    Logger.d("ChatBotViewModel") {
                        "Server routing check — client=${serverClient != null}" +
                        ", statusFetched=${liveServerStatus != null}" +
                        ", generation.loaded=${liveServerStatus?.generation?.loaded}" +
                        ", server=${serverConnectionRepository?.activeServer?.value?.let { "${it.host}:${it.port}" }}"
                    }
                    if (liveServerStatus != null) {
                        // Refresh stored capabilities so the UI chips stay current.
                        serverConnectionRepository?.refreshCapabilities()
                    }
                    if (serverClient != null && liveServerStatus == null) {
                        // Status fetch failed (network error or parse error) — tell user, fall through.
                        Logger.w("ChatBotViewModel") { "Server status unreachable — falling back to local" }
                        _sideEffects.trySend(ChatBotSideEffects.OnServerRoutingSkipped(ServerRoutingSkipReason.UNREACHABLE))
                    } else if (serverClient != null && liveServerStatus?.generation?.loaded == false) {
                        // Server is reachable but has no generation model loaded.
                        Logger.w("ChatBotViewModel") { "Server has no generation model loaded — falling back to local" }
                        _sideEffects.trySend(ChatBotSideEffects.OnServerRoutingSkipped(ServerRoutingSkipReason.NO_MODEL))
                    }
                    if (serverClient != null && liveServerStatus?.generation?.loaded == true) {
                        val systemPrompt = currentSystemPrompt()
                        val contextBlock = ""
                        var attempt = 0
                        var serverSucceeded = false
                        // Set after a restart so the partial text of the expired stream is replaced.
                        var resetOnNextChunk = false
                        while (!serverSucceeded) {
                            try {
                                serverClient.streamGenerateWithContext(
                                    systemPrompt = systemPrompt,
                                    contextBlock = contextBlock,
                                    userPrompt = input,
                                ).collect { chunk ->
                                    // Stopped by the user: end the collection, which cancels the
                                    // stream on the server instead of letting it generate to the end.
                                    if (activeRequestId != requestId) throw StreamStoppedException()
                                    if (resetOnNextChunk) {
                                        acc.clear()
                                        resetOnNextChunk = false
                                    }
                                    acc.append(chunk)
                                    _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(acc.toString(), ChatUiModel.Author.bot)
                                    _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                                }
                                serverSucceeded = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (activeRequestId != requestId) return@withContext // user cancelled
                                // Dropped connections are already resumed by the client (several
                                // retries with backoff). Only a stream the server can no longer
                                // resume is worth restarting; anything else means the server is gone.
                                val restartable = e is StreamExpiredException
                                attempt++
                                Logger.w("ChatBotViewModel") {
                                    "Server stream interrupted (attempt $attempt/$SERVER_RECONNECT_ATTEMPTS): ${e.message}"
                                }
                                if (!restartable || attempt > SERVER_RECONNECT_ATTEMPTS || !reconnectToServer(serverClient, attempt)) {
                                    acc.clear()
                                    activeRequestId = null
                                    if (_conversation.value.size >= 2) {
                                        _conversation.value = _conversation.value.dropLast(2)
                                    }
                                    _sideEffects.trySend(
                                        ChatBotSideEffects.OnServerGenerationFailed(input, GenerationMode.TEXT)
                                    )
                                    _state.value = _state.value.copy(isGenerating = false)
                                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                                    return@withContext
                                }
                                resetOnNextChunk = true
                            }
                        }
                        if (activeRequestId != requestId) return@withContext
                        kvCacheValid = false
                        activeRequestId = null
                        _conversation.value = _conversation.value.dropLast(1) +
                            ChatUiModel.Message(acc.toString(), ChatUiModel.Author.bot)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        return@withContext
                    }
                    // --- End server routing ---

                    val generateSettings = _state.value.generateSettings
                    val shouldContinueKv = kvCacheValid
                    kvCacheValid = false

                    // The native model may have been freed by another screen closing; reload it once and retry.
                    var needsReload = false
                    var reloadAttempted = false
                    var keepKv = shouldContinueKv
                    try {
                      do {
                        needsReload = false
                        ChatRunner.stream(
                            session = null,
                            continueKvCache = keepKv,
                            system = currentSystemPrompt(),
                            contexts = emptyList(),
                            messages = chatHistory,
                            template = currentGenerateTemplate(),
                            maxTokens = generateSettings.maxTokens,
                            contextTokens = generateSettings.contextLength,
                            onDelta = { chunk ->
                                if (activeRequestId != requestId || completed) return@stream
                                if (chunk.isEmpty()) return@stream

                                acc.append(chunk)
                                _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(acc.toString(), ChatUiModel.Author.bot)
                                _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)

                                if (looksLikeEchoOrLoop(full = acc.toString(), user = input, priorBotTexts = priorBotTexts)) {
                                    val trimmed = trimLoop(acc.toString(), user = input, priorBotTexts = priorBotTexts)
                                    _conversation.value = _conversation.value.dropLast(1) +
                                            ChatUiModel.Message(trimmed, ChatUiModel.Author.bot)
                                    LlamaBridge.nativeCancelGenerate()
                                    kvCacheValid = false
                                    completed = true
                                    activeRequestId = null
                                    _state.value = _state.value.copy(isGenerating = false)
                                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                                    return@stream
                                }

                                if (looksLikeBabble(acc.toString())) {
                                    LlamaBridge.nativeCancelGenerate()
                                    kvCacheValid = false
                                    completed = true
                                    activeRequestId = null
                                    val cleaned = acc.toString().trim().trimEnd(',', ' ', '\n')
                                    _conversation.value = _conversation.value.dropLast(1) +
                                            ChatUiModel.Message(cleaned, ChatUiModel.Author.bot)
                                    _state.value = _state.value.copy(isGenerating = false)
                                    _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                                }
                            },
                            onComplete = { final ->
                                if (activeRequestId != requestId || completed) return@stream
                                kvCacheValid = true
                                completed = true
                                activeRequestId = null
                                _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(final, ChatUiModel.Author.bot)
                                _state.value = _state.value.copy(isGenerating = false)
                                _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                                notifyChatCompletedForReview()
                                if (systemPromptOverride != null) {
                                    val rawJson = ToolCallParser.extractFirstJsonBlock(final)
                                    val call = rawJson?.let { ToolCallParser.parse(it) }
                                    if (call != null) {
                                        _sideEffects.trySend(
                                            ChatBotSideEffects.OnToolCallDetected(call.toolId, rawJson)
                                        )
                                    }
                                }
                            },
                            onError = { err ->
                                if (activeRequestId != requestId) return@stream
                                kvCacheValid = false
                                if (!reloadAttempted && err.contains("generator not ready", ignoreCase = true)) {
                                    needsReload = true
                                    return@stream
                                }
                                _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(
                                            "${localization.thereIsAProblemWithAI}: $err",
                                            ChatUiModel.Author.bot
                                        )
                                activeRequestId = null
                                _state.value = _state.value.copy(isGenerating = false)
                                _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                            }
                        )
                        // Native streaming blocks until the reply is complete, so the cache is final here.
                        if (completed && kvCacheValid && !needsReload) saveChatKv()
                        if (needsReload) {
                            reloadAttempted = true
                            keepKv = false
                            if (!reloadGenerateModel()) {
                                _conversation.value = _conversation.value.dropLast(1) +
                                        ChatUiModel.Message(
                                            "${localization.thereIsAProblemWithAI}: generator not ready",
                                            ChatUiModel.Author.bot
                                        )
                                activeRequestId = null
                                _state.value = _state.value.copy(isGenerating = false)
                                _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                                needsReload = false
                            }
                        }
                      } while (needsReload)
                    } finally {
                        activeSession = null
                        persistCurrentConversationIfNeeded()
                        if (activeRequestId == null) {
                            _state.value = _state.value.copy(isGenerating = false)
                        }
                    }
                } catch (t: Throwable) {
                    emitBot("${localization.thereIsAProblemWithAI}: ${t.message ?: localization.unknownError}")
                    activeRequestId = null
                    _state.value = _state.value.copy(isGenerating = false)
                    _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                }
            }
        }
    }

    fun stopGeneration(reason: String = "unknown") {
        val wasGenerating = _state.value.isGenerating
        val hadActiveRequest = activeRequestId != null

        if (!wasGenerating && !hadActiveRequest) {
            Logger.d { "LlamaVM - stopGeneration() ignored, nothing active. reason=$reason" }
            return
        }

        Logger.d { "LlamaVM - stopGeneration() reason=$reason" }

        activeSession?.cancel()
        activeSession?.close()
        activeSession = null
        LlamaBridge.nativeCancelGenerate()
        activeRequestId = null
        _state.value = _state.value.copy(isGenerating = false)

        val messages = _conversation.value
        if (messages.isNotEmpty()) {
            val last = messages.last()
            if (last.author == ChatUiModel.Author.bot && last.text.isBlank()) {
                _conversation.value = messages.dropLast(1)
            }
        }

        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
    }

    private suspend fun handleAgentMessage(userMessage: String) {
        // After a restart the native generator can be missing while the UI says a model is loaded.
        // The agent calls the model directly, so load it once more and retry instead of failing.
        if (runAgentTurn(userMessage, allowReloadRetry = true)) return
        reloadGenerateModel()
        runAgentTurn(userMessage, allowReloadRetry = false)
    }

    /** Loads [path] unless that exact model is already live natively (a recreated ViewModel must not reload it). */
    private suspend fun loadGeneratorOnce(path: String): Boolean = generatorLoadMutex.withLock {
        if (startedGeneratorPath == path) return@withLock true
        val loaded = initGenerateModelWithAdapters(path)
        startedGeneratorPath = if (loaded) path else null
        loaded
    }

    /** Loads the selected (or first available) local generation model again. */
    private suspend fun reloadGenerateModel(): Boolean {
        val selected = _state.value.selectedGenerateModelName
        val candidates = _state.value.generateModels +
            getModelsUseCase.getDefaultGenerateModels().getOrNull().orEmpty()
        val model = candidates.firstOrNull { it.name == selected && !resolveAndMigratePath(it).isNullOrBlank() }
            ?: candidates.firstOrNull { !resolveAndMigratePath(it).isNullOrBlank() }
            ?: return false
        val path = resolveAndMigratePath(model) ?: return false
        Logger.w("ChatBotViewModel") { "Agent: generator not ready, reloading ${model.name}" }
        _state.value = _state.value.copy(isGenerateModelLoading = true)
        kvCacheValid = false
        val loaded = initGenerateModelWithAdapters(path)
        startedGeneratorPath = if (loaded) path else null
        _state.value = _state.value.copy(
            selectedGenerateModelName = if (loaded) model.name else _state.value.selectedGenerateModelName,
            isGenerateModelLoaded = loaded,
            isGenerateModelLoading = false,
        )
        return loaded
    }

    /**
     * Runs one agent turn and shows its events. Returns false, without showing anything, when the model
     * was not ready and [allowReloadRetry] lets the caller reload it and try again.
     */
    private suspend fun runAgentTurn(userMessage: String, allowReloadRetry: Boolean): Boolean {
        var needsReload = false
        val conversationHistory = toChatMessages(_conversation.value.dropLast(1)).withLanguageHint()
        val sessionId = currentChatId ?: userMessage.hashCode().toString()
        val acc = StringBuilder()
        // Web pages the answer is based on, listed under it like a citation list.
        var sourcesFooter = ""
        // Set when the model did not follow the tool format; shown under the answer.
        var modelWarning = false
        // Set when the answer has links nothing looked up; shown under the answer.
        var unverifiedLinks = false
        fun footer() = sourcesFooter +
            (if (modelWarning) modelFormatWarningFooter() else "") +
            (if (unverifiedLinks) "\n\n> ⚠️ ${localization.agentUnverifiedLinksWarning}" else "")
        try {
            chatAgentCoordinator!!.processMessage(
                userMessage = userMessage,
                conversationHistory = conversationHistory,
                sessionId = sessionId,
            ).collect { event ->
                when (event) {
                    is AgentRuntimeEvent.Planning -> { /* wait silently — no status flash */ }
                    is AgentRuntimeEvent.PlanReady -> {}
                    is AgentRuntimeEvent.Executing -> {
                        // Anything the model said before choosing the tool ("I will search…") is not part of the answer.
                        acc.clear()
                        // Say what is being searched or read, so the user can see where the agent is looking.
                        val detail = event.detail.takeIf { it.isNotBlank() }
                        val label = when {
                            detail == null -> event.displayName
                            event.toolId == WebToolIds.SEARCH -> "${event.displayName}: “$detail”"
                            else -> "${event.displayName}: $detail"
                        }
                        updateLastBotMessage("⚙️ $label…")
                    }
                    is AgentRuntimeEvent.Sources -> sourcesFooter = webSourcesFooter(event.sources)
                    is AgentRuntimeEvent.ModelFormatWarning -> modelWarning = true
                    is AgentRuntimeEvent.UnverifiedLinks -> unverifiedLinks = true
                    is AgentRuntimeEvent.WebLookupFailed -> {
                        val text = if (event.declined) {
                            localization.webAccessDeclined
                        } else {
                            "${localization.webSearchFailed}\n\n${event.message}"
                        }
                        _conversation.value = _conversation.value.dropLast(1) +
                            ChatUiModel.Message(text, ChatUiModel.Author.bot)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        persistCurrentConversationIfNeeded()
                    }
                    is AgentRuntimeEvent.StepCompleted -> {}
                    is AgentRuntimeEvent.GeneratingResponse -> {}
                    is AgentRuntimeEvent.ResponseDelta -> {
                        // Conversational tokens streamed in real-time by AgentPlanner
                        acc.append(event.chunk)
                        updateLastBotMessage(acc.toString())
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                    }
                    is AgentRuntimeEvent.Completed -> {
                        _conversation.value = _conversation.value.dropLast(1) +
                            ChatUiModel.Message(event.response.trimEnd() + footer(), ChatUiModel.Author.bot)
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        notifyChatCompletedForReview()
                        persistCurrentConversationIfNeeded()
                    }
                    is AgentRuntimeEvent.Failed -> {
                        if (allowReloadRetry && event.message.contains("generator not ready", ignoreCase = true)) {
                            needsReload = true
                        } else {
                            updateLastBotMessage("${localization.thereIsAProblemWithAI}: ${event.message}")
                            _state.value = _state.value.copy(isGenerating = false)
                            _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
                        }
                    }
                    is AgentRuntimeEvent.ConversationalResponse -> {
                        // Tokens already arrived via ResponseDelta; acc has the full text.
                        // Fallback: if no deltas arrived (e.g. empty response), use event.text.
                        if (acc.isEmpty() && event.text.isNotBlank() || footer().isNotEmpty()) {
                            val answer = if (acc.isNotEmpty()) acc.toString() else event.text
                            _conversation.value = _conversation.value.dropLast(1) +
                                ChatUiModel.Message(answer.trimEnd() + footer(), ChatUiModel.Author.bot)
                        }
                        _state.value = _state.value.copy(isGenerating = false)
                        _sideEffects.trySend(ChatBotSideEffects.OnMessageLoaded)
                        _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
                        notifyChatCompletedForReview()
                        persistCurrentConversationIfNeeded()
                    }
                }
            }
        } catch (t: Throwable) {
            Logger.e(t) { "AgentRuntime error for message: $userMessage" }
            updateLastBotMessage("${localization.thereIsAProblemWithAI}: ${t.message ?: localization.unknownError}")
            _state.value = _state.value.copy(isGenerating = false)
            _sideEffects.trySend(ChatBotSideEffects.OnLoadError)
        }
        return !needsReload
    }

    /** A quoted note under the answer: the selected model did not follow the tool format. */
    private fun modelFormatWarningFooter(): String {
        // This screen's own state can be stale when the model was loaded from another screen, so the
        // name of the model loaded last (saved by whichever screen loaded it) comes first.
        val name = getModelsUseCase.getLastGenerateModelName().ifBlank { _state.value.selectedGenerateModelName.orEmpty() }
        val model = name.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        return "\n\n> ⚠️ ${localization.agentModelFormatWarning}$model"
    }

    /** Markdown list of the pages an answer used; the chat renders the links. */
    private fun webSourcesFooter(sources: List<WebSource>): String {
        if (sources.isEmpty()) return ""
        val items = sources.joinToString("\n") { source ->
            val title = source.title.replace("[", "(").replace("]", ")").ifBlank { source.host }
            "- [$title](${source.url}) · ${source.host}"
        }
        return "\n\n**${localization.webSearchSources}**\n$items"
    }

    private fun emitBot(text: String) {
        _conversation.value += ChatUiModel.Message(text, ChatUiModel.Author.bot)
    }

    private fun buildCompactContext(source: String, question: String, hardLimit: Int): String {
        val qTokens = question.lowercase()
            .split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()

        val sentences = source.replace("\\s+".toRegex(), " ")
            .split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val hits = sentences.filter { s ->
            val lower = s.lowercase()
            qTokens.count { t -> lower.contains(t) } >= 1
        }

        val chosen = (hits.ifEmpty { sentences.take(6) }).joinToString(" ")
        val clipped = if (chosen.length <= hardLimit) chosen else chosen.take(hardLimit)
        return clipped
    }

    private fun isLikelyRelevant(context: String, question: String): Boolean {
        val qTokens = question.lowercase()
            .split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
        val ctx = context.lowercase()
        val hits = qTokens.count { ctx.contains(it) }
        Logger.d("LlamaVM - relevance hits=$hits tokens=${qTokens.size}")
        return hits >= 2
    }

    fun onClearConversation() {
        stopGeneration("clear_conversation")
        currentChatId = null
        screenModelScope.launch { _conversation.emit(emptyList()) }
    }

    fun onShowPrivacyScreen() {
        (rootNavigatorRepository?.navigator ?: navigator).push(OnboardingScreen())
    }

    fun onOpenFeedItemDetail(link: String) {
        navigator.push(NewsFeedDetailScreen(link))
    }

    fun onOpenNewsClicked() {
        navigator.push(NewsFeedScreen())
    }

    fun onToggleTemporaryChat() {
        stopGeneration("toggle_temporary_chat")
        currentChatId = null
        kvCacheValid = false
        _conversation.value = emptyList()
        _state.value = _state.value.copy(isTemporaryChat = !_state.value.isTemporaryChat)
    }

    private fun kvFingerprint(): String {
        val settings = _state.value.generateSettings
        return ChatKvStore.fingerprint(
            _state.value.selectedGenerateModelName,
            settings.contextLength,
            settings.flashAttention
        )
    }

    private fun isKvCacheEnabled(): Boolean = settings.getBoolean(KV_CACHE_ENABLED_KEY, true)

    /** Saves the live KV cache as the current chat's state, so reopening the chat can continue from it. */
    private suspend fun saveChatKv() {
        val id = currentChatId ?: return
        if (_state.value.isTemporaryChat || !_state.value.isGenerateModelLoaded || !isKvCacheEnabled()) return
        if (ChatKvStore.save(id, kvFingerprint())) kvOwnerChatId = id
    }

    fun onLoadChatSession(chatId: String) {
        screenModelScope.launch(AppDispatchersIO) {
            val session = chatHistoryRepository.getSession(chatId) ?: return@launch
            stopGeneration("load_chat_session")
            currentChatId = chatId
            // Reopening the chat that is already in the cache needs no reload; any other chat does.
            val alreadyLoaded = kvCacheValid && kvOwnerChatId == chatId
            if (!alreadyLoaded) {
                kvCacheValid = false
                kvOwnerChatId = null
                if (isKvCacheEnabled() && _state.value.isGenerateModelLoaded && ChatKvStore.restore(chatId, kvFingerprint())) {
                    kvCacheValid = true
                    kvOwnerChatId = chatId
                }
            }

            val restored = session.messages.map {
                ChatUiModel.Message(
                    text = it.text,
                    author = if (it.author == PersistedAuthor.ME) ChatUiModel.Author.me else ChatUiModel.Author.bot
                )
            }

            _conversation.value = restored
            _sideEffects.trySend(ChatBotSideEffects.ScrollToBottom)
        }
    }

    fun onDeleteChatSession(chatId: String) {
        screenModelScope.launch(AppDispatchersIO) {
            chatHistoryRepository.delete(chatId)
            ChatKvStore.delete(chatId)
            if (kvOwnerChatId == chatId) kvOwnerChatId = null
            if (currentChatId == chatId) {
                currentChatId = null
                kvCacheValid = false
                _conversation.value = emptyList()
            }
            refreshSessions()
        }
    }

    fun onPrivacyAccepted() {
        if (hasAcceptedPrivacy) return
        settings.putBoolean(PRIVACY_CHATBOT_VIEWED_KEY, true)
        hasAcceptedPrivacy = true

        val downloadRequested = settings.getBoolean(INITIAL_DOWNLOAD_REQUESTED_KEY, false)
        if (!downloadRequested) return

        settings.putBoolean(INITIAL_DOWNLOAD_REQUESTED_KEY, false)
        screenModelScope.launch(AppDispatchersIO) {
            val genModels = _state.value.generateModels.ifEmpty {
                getModelsUseCase.getDefaultGenerateModels().getOrElse { emptyList() }
            }
            startInitialSetupIfNeeded(genModels)

            val sttModels = _state.value.sttModels.ifEmpty {
                getModelsUseCase.getDefaultSTTModels().getOrElse { emptyList() }
            }
            startSttInitialSetupIfNeeded(sttModels)
        }
    }

    private fun toChatMessages(ui: List<ChatUiModel.Message>): List<ChatMessage> {
        return ui.mapNotNull { m ->
            when (m.author) {
                ChatUiModel.Author.me -> if (m.text.isNotBlank()) ChatMessage(ChatMessage.Role.User, m.text) else null
                ChatUiModel.Author.bot -> if (m.text.isNotBlank()) ChatMessage(ChatMessage.Role.Assistant, m.text) else null
                else -> null
            }
        }
    }

    private fun currentGenerateTemplate(): PromptTemplate {
        val state = _state.value
        val selectedName = state.selectedGenerateModelName

        val modelTemplate = state.generateModels
            .firstOrNull { it.name == selectedName }
            ?.template

        return modelTemplate ?: Gemma3
    }

    private fun currentGenerateModel(): LlamaModel? {
        val state = _state.value
        return state.generateModels.firstOrNull { it.name == state.selectedGenerateModelName }
    }

    /**
     * Waits (with backoff) for the server to be reachable again with a generation model loaded and
     * cancels any orphaned generation still running there. Returns false if the server is gone or
     * lost its model, in which case the caller should offer the local fallback.
     */
    private suspend fun reconnectToServer(client: LlamatikServerClient, attempt: Int): Boolean {
        delay(1_000L shl (attempt - 1).coerceIn(0, 3))
        val status = runCatching { client.getModelsStatus() }.getOrNull() ?: run {
            // One more chance after a short pause, e.g. during a Wi-Fi/cellular switch.
            delay(2_000L)
            runCatching { client.getModelsStatus() }.getOrNull()
        } ?: return false
        if (status.generation?.loaded != true) return false
        runCatching { client.cancelGeneration() }
        return true
    }

    private fun currentSystemPrompt(): String {
        val base = systemPromptOverride ?: currentGenerateModel()?.systemPrompt ?: DEFAULT_SYSTEM_PROMPT.trimIndent()
        val langName = getLanguageName()
        return if (langName != null) {
            "$base\nYou MUST reply exclusively in $langName. Do not switch to English or any other language."
        } else {
            base
        }
    }

    // Appends a compact language reminder to the last user message on turns 2+.
    // Skipped on the first turn because the user already writes in the target language;
    // the hint is only needed when small models drift to English after seeing prior context.
    private fun List<ChatMessage>.withLanguageHint(): List<ChatMessage> {
        val langName = getLanguageName() ?: return this
        val assistantCount = count { it.role == ChatMessage.Role.Assistant }
        if (assistantCount == 0) return this  // first turn — no hint needed
        val idx = indexOfLast { it.role == ChatMessage.Role.User }
        if (idx < 0) return this
        return toMutableList().also { list ->
            val original = list[idx]
            list[idx] = original.copy(content = "${original.content}\n\nReply in $langName.")
        }
    }

    private fun looksLikeEchoOrLoop(
        full: String,
        user: String,
        priorBotTexts: List<String> = emptyList()
    ): Boolean {
        val f = full.trim()
        if (f.isEmpty()) return false

        // User echo: user's own message reappears mid-response
        if (f.indexOf(user, startIndex = minOf(80, f.length)) >= 0) return true

        // Phrase-level loop: a 70-char phrase from the tail repeats 3+ times
        val tail = f.takeLast(minOf(500, f.length))
        val phraseLen = minOf(80, tail.length)
        if (phraseLen >= 70) {
            val phrase = tail.takeLast(phraseLen)
            var count = 0
            var pos = 0
            while (true) {
                val found = f.indexOf(phrase, pos)
                if (found < 0) break
                if (++count >= 3) return true
                pos = found + 1
            }
        }

        // Sentence-level within-turn duplicate
        val sentences = tail.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.length >= 60 }
        if (sentences.isNotEmpty()) {
            val last = sentences.last()
            val firstIdx = f.indexOf(last)
            val lastIdx = f.lastIndexOf(last)
            if (firstIdx >= 0 && lastIdx > firstIdx) return true
        }

        // Cross-turn verbatim block: only fire when a 150+ char block is reproduced exactly
        if (priorBotTexts.isNotEmpty() && f.length >= 200) {
            val blocks = f.split(Regex("(?<=[.!?\"])\\s+")).map { it.trim() }.filter { it.length >= 150 }
            for (block in blocks) {
                if (priorBotTexts.any { prior -> prior.contains(block) }) return true
            }
        }

        return false
    }

    private fun trimLoop(
        full: String,
        user: String,
        priorBotTexts: List<String> = emptyList()
    ): String {
        val f = full.trim()

        // Trim at user echo
        val idxEcho = f.indexOf(user, startIndex = minOf(80, f.length))
        if (idxEcho >= 0) return f.substring(0, idxEcho).trim()

        // Trim at first cross-turn verbatim block
        if (priorBotTexts.isNotEmpty()) {
            val sentences = f.split(Regex("(?<=[.!?\"])\\s+")).map { it.trim() }
            val out = StringBuilder()
            for (s in sentences) {
                if (s.length >= 150 && priorBotTexts.any { prior -> prior.contains(s) }) break
                if (out.isNotEmpty()) out.append(' ')
                out.append(s)
            }
            if (out.isNotEmpty()) return out.toString().trim()
        }

        // Trim within-turn sentence duplicate
        val sentences = f.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }
        if (sentences.isNotEmpty()) {
            val seen = HashSet<String>()
            val out = StringBuilder()
            for (s in sentences) {
                val key = s.lowercase()
                if (key.length >= 60 && !seen.add(key)) break
                if (out.isNotEmpty()) out.append(' ')
                out.append(s)
            }
            if (out.isNotEmpty()) return out.toString().trim()
        }
        return f
    }

    private fun notifyChatCompletedForReview() {
        screenModelScope.launch {
            runCatching { reviewRequestManager.onChatCompleted() }
        }
    }

    private fun notifyGenerateModelLoadedForReview() {
        screenModelScope.launch {
            runCatching { reviewRequestManager.onGenerateModelLoaded() }
        }
    }

    private fun buildTitle(firstUserMessage: String): String {
        val t = firstUserMessage.trim().replace("\n", " ")
        return if (t.length <= 40) t else t.take(40) + "…"
    }

    private suspend fun refreshSessions() {
        val summaries = chatHistoryRepository.getSummaries()
        _state.value = _state.value.copy(chatSessions = summaries)
        // Chats dropped by the history limit leave their saved KV cache behind; remove it here.
        ChatKvStore.prune(summaries.map { it.id })
    }

    private fun toPersistedMessages(messages: List<ChatUiModel.Message>): List<PersistedChatMessage> {
        return messages
            .filter { it.text.isNotBlank() }
            .map {
                PersistedChatMessage(
                    text = it.text,
                    author = if (it.author == ChatUiModel.Author.me) PersistedAuthor.ME else PersistedAuthor.BOT
                )
            }
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun persistCurrentConversationIfNeeded() {
        if (_state.value.isTemporaryChat) return
        val id = currentChatId ?: return

        val now = System.now().toEpochMilliseconds()
        val existing = chatHistoryRepository.getSession(id)
        val createdAt = existing?.createdAtEpochMs ?: now
        val title = existing?.title ?: buildTitle(
            _conversation.value.firstOrNull { it.author == ChatUiModel.Author.me }?.text.orEmpty()
        )

        val session = ChatSession(
            id = id,
            title = title,
            createdAtEpochMs = createdAt,
            updatedAtEpochMs = now,
            messages = toPersistedMessages(_conversation.value)
        )

        chatHistoryRepository.upsert(session)
        refreshSessions()
    }

    private companion object {
        /**
         * Number of ChatBotViewModel instances currently alive. Several screens (chat tab, models,
         * catalog, settings, companions, onboarding) each own one, but they all share the single
         * native model held by the global LlamaBridge. Counting lets [onDispose] free that model only
         * when the last instance goes away, instead of whenever any one screen is closed.
         */
        val liveInstances = MutableStateFlow(0)

        /** Path last loaded by [onStarted]; lets a recreated ViewModel skip a pointless reload. */
        @kotlin.concurrent.Volatile
        var startedGeneratorPath: String? = null

        /** Serialises generator loads so concurrent ViewModels wait for the first one instead of reloading. */
        private val generatorLoadMutex = kotlinx.coroutines.sync.Mutex()
    }
}

data class ChatUiModel(
    val messages: List<Message>,
    val addressee: Author,
) {
    data class Message(
        val text: String,
        val author: Author,
        val imagePng: ByteArray? = null,
        val imageFileName: String? = null,
        val imageRgba: ByteArray? = null,
        val imageWidth: Int? = null,
        val imageHeight: Int? = null,
        val videoFrames: List<ByteArray>? = null,
        val videoWidth: Int? = null,
        val videoHeight: Int? = null,
        val videoFps: Int? = null,
        /** Set for generated images/videos; describes them as AI-generated. Never contains the prompt. */
        val provenance: GeneratedContentProvenance? = null,
    ) {
        val isFromMe: Boolean get() = author.id == MY_ID
        val hasImage: Boolean get() = imagePng != null || imageRgba != null
        val hasVideo: Boolean get() = !videoFrames.isNullOrEmpty()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other == null || this::class != other::class) return false

            other as Message

            if (text != other.text) return false
            if (author != other.author) return false

            if (imagePng != null || other.imagePng != null) {
                if (imagePng == null || other.imagePng == null) return false
                if (!imagePng.contentEquals(other.imagePng)) return false
            }

            if (imageRgba != null || other.imageRgba != null) {
                if (imageRgba == null || other.imageRgba == null) return false
                if (!imageRgba.contentEquals(other.imageRgba)) return false
            }

            if (imageWidth != other.imageWidth) return false
            if (imageHeight != other.imageHeight) return false
            if (imageFileName != other.imageFileName) return false
            if (videoFrames !== other.videoFrames) return false
            if (videoWidth != other.videoWidth) return false
            if (videoHeight != other.videoHeight) return false
            if (videoFps != other.videoFps) return false

            return true
        }

        override fun hashCode(): Int {
            var result = text.hashCode()
            result = 31 * result + author.hashCode()
            result = 31 * result + (imagePng?.contentHashCode() ?: 0)
            result = 31 * result + (imageFileName?.hashCode() ?: 0)
            result = 31 * result + (imageRgba?.contentHashCode() ?: 0)
            result = 31 * result + (imageWidth ?: 0)
            result = 31 * result + (imageHeight ?: 0)
            result = 31 * result + (videoFrames?.size ?: 0)
            result = 31 * result + (videoWidth ?: 0)
            result = 31 * result + (videoHeight ?: 0)
            result = 31 * result + (videoFps ?: 0)
            return result
        }
    }

    data class Author(
        val id: String,
        val name: String
    ) {
        companion object {
            val bot = Author(BOT_ID, AppBrand.AI_NAME)
            val me = Author(MY_ID, "Me")
        }
    }

    companion object {
        const val MY_ID = "-1"
        const val BOT_ID = "1"
    }
}

data class ChatBotState(
    val greeting: String,
    val header: String,
    val isPrivacyMessageDisplayed: Boolean = false,
    val latestNews: List<FeedItem>,
    val embedModels: List<LlamaModel> = emptyList(),
    val generateModels: List<LlamaModel> = emptyList(),
    val sttModels: List<LlamaModel> = emptyList(),
    val stableDiffusionModels: List<LlamaModel> = emptyList(),
    // Names of SD models where all required companion files have been downloaded
    val sdCompanionsReady: Set<String> = emptySet(),
    val vlmModels: List<LlamaModel> = emptyList(),
    // LoRA adapters the user added, and the names of the ones applied to the loaded text model right now
    val loraModels: List<LlamaModel> = emptyList(),
    val activeLoraAdapterNames: Set<String> = emptySet(),
    val isEmbedModelLoaded: Boolean = false,
    val isGenerateModelLoaded: Boolean = false,
    val isGenerateModelLoading: Boolean = false,
    val isSttModelLoaded: Boolean = false,
    val isStableDiffusionModelLoaded: Boolean = false,
    val isVideoGenerationSupported: Boolean = false,
    val isVlmModelLoaded: Boolean = false,
    /** Live progress of the running image/video generation; null when idle or unknown. */
    val generationProgress: SdProgress? = null,
    val vlmCapabilities: MultimodalCapabilities = MultimodalCapabilities.NONE,
    val selectedEmbedModelName: String? = null,
    val selectedGenerateModelName: String? = null,
    val selectedSttModelName: String? = null,
    val selectedStableDiffusionModelName: String? = null,
    val selectedVlmModelName: String? = null,
    val isGenerating: Boolean = false,
    val isInitialSetup: Boolean = false,
    val initialSetupModelName: String? = null,
    val initialSetupProgress: Int = 0,
    val generateSettings: GenerateSettings = GenerateSettings(),
    val chatSessions: List<ChatSessionSummary> = emptyList(),
    val isTemporaryChat: Boolean = false,
    val generationMode: GenerationMode = GenerationMode.TEXT,
    val pendingVisionImageBytes: ByteArray? = null,
    val pendingImg2ImgBytes: ByteArray? = null,
    val img2ImgStrength: Float = 0.75f,
    val selectedVideoForPlayback: VideoData? = null,

    val ragPdfFileName: String? = null,
    val isRagIndexing: Boolean = false,
    val ragIndexingProgress: Int = 0,
    val ragChunksCount: Int = 0,
)

data class VideoData(
    val frames: List<ByteArray>,
    val width: Int,
    val height: Int,
    val fps: Int,
)

sealed class ChatBotSideEffects {
    data object Initial : ChatBotSideEffects()
    data object OnLoaded : ChatBotSideEffects()
    data object OnMessageLoading : ChatBotSideEffects()
    data object OnMessageLoaded : ChatBotSideEffects()
    data object OnNoResults : ChatBotSideEffects()
    data object OnLoadError : ChatBotSideEffects()
    data object ScrollToBottom : ChatBotSideEffects()
    data object OnEmbedModelLoaded : ChatBotSideEffects()
    data object OnEmbedModelLoadError : ChatBotSideEffects()
    data object OnGenerateModelLoaded : ChatBotSideEffects()
    data object OnGenerateModelLoadError : ChatBotSideEffects()
    data object OnSttModelLoaded : ChatBotSideEffects()
    data object OnSttModelLoadError : ChatBotSideEffects()
    data object OnSettingsChanged : ChatBotSideEffects()
    data object OnStableDiffusionModelLoaded : ChatBotSideEffects()
    data object OnStableDiffusionModelLoadError : ChatBotSideEffects()
    data object OnVlmModelLoaded : ChatBotSideEffects()
    data object OnVlmModelLoadError : ChatBotSideEffects()
    data class OnCacheCleared(val message: String) : ChatBotSideEffects()
    data class OnCacheClearFailed(val message: String) : ChatBotSideEffects()
    data class OnToolCallDetected(val toolId: String, val rawJson: String) : ChatBotSideEffects()
    data class OnImportFailed(val message: String) : ChatBotSideEffects()
    data class OnVideoSaved(val message: String) : ChatBotSideEffects()
    data class OnVideoSaveFailed(val message: String) : ChatBotSideEffects()
    data class OnImageSaved(val message: String) : ChatBotSideEffects()
    data class OnImageSaveFailed(val message: String) : ChatBotSideEffects()
    data class OnServerGenerationFailed(val prompt: String, val mode: GenerationMode) : ChatBotSideEffects()
    /** Emitted when a server is connected but generation was silently routed locally. */
    data class OnServerRoutingSkipped(val reason: ServerRoutingSkipReason) : ChatBotSideEffects()
}

enum class ServerRoutingSkipReason {
    /** The server responded but has no generation model loaded yet. */
    NO_MODEL,
    /** The server could not be reached or its status response could not be parsed. */
    UNREACHABLE,
}
