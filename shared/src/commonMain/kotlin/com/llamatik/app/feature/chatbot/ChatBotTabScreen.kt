package com.llamatik.app.feature.chatbot

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.koin.koinScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import com.llamatik.app.AppBrand
import com.llamatik.app.feature.agent.WebAccessBroker
import com.llamatik.app.feature.chatbot.ui.AiGeneratedIndicator
import com.llamatik.app.feature.chatbot.ui.ChatInputBox
import com.llamatik.app.feature.chatbot.ui.shouldShowAiGeneratedIndicator
import com.llamatik.app.feature.chatbot.ui.textForCopy
import com.llamatik.app.feature.chatbot.viewmodel.ChatBotSideEffects
import com.llamatik.app.feature.chatbot.viewmodel.ChatBotState
import com.llamatik.app.feature.chatbot.viewmodel.ChatBotViewModel
import com.llamatik.app.feature.chatbot.viewmodel.ChatUiModel
import com.llamatik.app.feature.chatbot.viewmodel.ServerRoutingSkipReason
import com.llamatik.app.feature.chathistory.PendingSessionRepository
import com.llamatik.app.feature.models.ModelsTabScreen
import com.llamatik.app.feature.server.ServerHealth
import com.llamatik.app.feature.sharing.ShareDeviceRepository
import com.llamatik.app.feature.sharing.SharingStatusIndicator
import com.llamatik.app.localization.Localization
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.localization.getLanguageCode
import com.llamatik.app.permissions.rememberAudioPermissionRequester
import com.llamatik.app.platform.AudioPaths
import com.llamatik.app.platform.AudioRecorder
import com.llamatik.app.platform.LaunchPrompt
import com.llamatik.app.platform.decodeImageBytesToImageBitmap
import com.llamatik.app.platform.rgbaToImageBitmap
import com.llamatik.app.resources.Res
import com.llamatik.app.resources.a_pair_of_llamas_in_a_field_with_clouds_and_mounta
import com.llamatik.app.ui.components.LlamatikDialog
import com.llamatik.app.ui.components.NewsCardSmall
import com.llamatik.app.ui.icon.LlamatikIcons
import com.llamatik.app.ui.theme.LlamatikTheme
import com.llamatik.app.ui.theme.Typography
import com.llamatik.core.platform.SdProgress
import com.llamatik.core.platform.WhisperBridge
import com.llamatik.sdk.agent.web.WebAccessDecision
import com.mikepenz.markdown.m3.Markdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.koin.core.parameter.ParametersHolder
import org.koin.mp.KoinPlatform

private const val CHAT_BUBBLE_MAX_WIDTH_DP = 800

class ChatBotTabScreen : Screen {

    @Composable
    override fun Content() {
        val localization = getCurrentLocalization()
        val navigator = LocalNavigator.currentOrThrow
        val isLoading = remember { mutableStateOf(false) }
        val showSuggestions = remember { mutableStateOf(true) }

        val viewModel = koinScreenModel<ChatBotViewModel>(
            parameters = { ParametersHolder(listOf(navigator).toMutableList(), false) }
        )

        // Dialog state (stable UI state rendered from Content)
        val isDialogOpen = remember { mutableStateOf(false) }
        val dialogMessage = remember { mutableStateOf("") }
        val serverFallbackEffect = remember { mutableStateOf<ChatBotSideEffects.OnServerGenerationFailed?>(null) }
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(Unit) {
            viewModel.showOnboardingIfNeeded()
            viewModel.onStarted(navigator)
        }

        val tabNavigator = LocalTabNavigator.current
        LaunchedEffect(tabNavigator.current.key) {
            viewModel.refreshModelState()
        }

        val pendingSessionRepository = remember { KoinPlatform.getKoin().get<PendingSessionRepository>() }
        LaunchedEffect(Unit) {
            pendingSessionRepository.pendingId.collect { id ->
                if (id != null) {
                    viewModel.onLoadChatSession(id)
                    showSuggestions.value = false
                    pendingSessionRepository.consume()
                }
            }
        }


        val state by viewModel.state.collectAsState()
        val conversation = viewModel.conversation.collectAsState()

        SetupSideEffects(
            viewModel = viewModel,
            isLoading = isLoading,
            isDialogOpen = isDialogOpen,
            dialogMessage = dialogMessage,
            serverFallbackEffect = serverFallbackEffect,
            snackbarHostState = snackbarHostState,
        )

        LlamatikTheme {
            Box(modifier = Modifier.fillMaxSize()) {
                ChatBotScreenView(
                    viewModel,
                    localization,
                    conversation.value,
                    isLoading,
                    state,
                    showSuggestions,
                )

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    snackbar = { data -> Snackbar(snackbarData = data) },
                )

                if (state.isInitialSetup) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(24.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(48.dp),
                            )
                            Text(
                                text = localization.settingUpLlamatik,
                                style = Typography.get().titleMedium
                            )
                            Text(
                                text = localization.downloadingMainModels,
                                style = Typography.get().bodyMedium,
                                textAlign = TextAlign.Center
                            )
                            if (state.initialSetupProgress > 0) {
                                Text(
                                    text = "${localization.progress}: ${
                                        state.initialSetupProgress.coerceIn(0, 100)
                                    }%",
                                    style = Typography.get().labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            if (isDialogOpen.value) {
                LlamatikDialog(
                    message = dialogMessage.value,
                    onDismissRequest = { isDialogOpen.value = false },
                    onConfirmation = { isDialogOpen.value = false },
                    imageDescription = "",
                    dismissButtonText = localization.dismiss
                )
            }

            serverFallbackEffect.value?.let { fallback ->
                AlertDialog(
                    onDismissRequest = { serverFallbackEffect.value = null },
                    title = { Text(localization.serverFallbackTitle) },
                    text = { Text(localization.serverFallbackMessage) },
                    confirmButton = {
                        Button(onClick = {
                            serverFallbackEffect.value = null
                            viewModel.onMessageSendDirect(fallback.prompt)
                        }) {
                            Text(localization.serverFallbackConfirm)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { serverFallbackEffect.value = null }) {
                            Text(localization.serverFallbackDismiss)
                        }
                    }
                )
            }

            // The agent asks here, before its first use of the network, and says what that implies.
            val webAccessBroker = remember { KoinPlatform.getKoin().get<WebAccessBroker>() }
            val webAccessRequest by webAccessBroker.pending.collectAsState()
            webAccessRequest?.let { request ->
                AlertDialog(
                    onDismissRequest = { webAccessBroker.resolve(WebAccessDecision.DENY) },
                    title = { Text(localization.webSearchConsentTitle) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                localization.webSearchConsentMessage(request.destination, request.detail, request.isSearch),
                            )
                            if (request.isSearch && request.readsPages) {
                                Text(localization.webSearchConsentReadsPages)
                            }
                            Text(
                                localization.webSearchConsentPrivacy,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { webAccessBroker.resolve(WebAccessDecision.ALLOW_ONCE) }) {
                                Text(localization.webSearchConsentAllowOnce)
                            }
                        }
                    },
                    confirmButton = {
                        Button(onClick = { webAccessBroker.resolve(WebAccessDecision.ALLOW_ALWAYS) }) {
                            Text(localization.webSearchConsentAllowAlways)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { webAccessBroker.resolve(WebAccessDecision.DENY) }) {
                            Text(localization.webSearchConsentDeny)
                        }
                    },
                )
            }
        }
    }

    @Composable
    private fun SetupSideEffects(
        viewModel: ChatBotViewModel,
        isLoading: MutableState<Boolean>,
        isDialogOpen: MutableState<Boolean>,
        dialogMessage: MutableState<String>,
        serverFallbackEffect: MutableState<ChatBotSideEffects.OnServerGenerationFailed?>,
        snackbarHostState: SnackbarHostState,
    ) {
        val localization = getCurrentLocalization()
        LaunchedEffect(viewModel) {
            viewModel.sideEffects.collect { effect ->
                when (effect) {
                    ChatBotSideEffects.Initial -> {}
                    ChatBotSideEffects.OnLoadError -> {}
                    is ChatBotSideEffects.OnLoaded -> {}
                    ChatBotSideEffects.OnMessageLoaded -> { isLoading.value = false }
                    ChatBotSideEffects.OnMessageLoading -> { isLoading.value = true }
                    ChatBotSideEffects.OnNoResults -> { isLoading.value = false }
                    ChatBotSideEffects.ScrollToBottom -> {}
                    ChatBotSideEffects.OnEmbedModelLoaded -> {}
                    ChatBotSideEffects.OnGenerateModelLoaded -> {}
                    ChatBotSideEffects.OnSttModelLoaded -> {}
                    ChatBotSideEffects.OnStableDiffusionModelLoaded -> {}
                    ChatBotSideEffects.OnSettingsChanged -> {}
                    ChatBotSideEffects.OnEmbedModelLoadError -> {}
                    ChatBotSideEffects.OnGenerateModelLoadError -> {}
                    ChatBotSideEffects.OnSttModelLoadError -> {}
                    ChatBotSideEffects.OnStableDiffusionModelLoadError -> {}
                    ChatBotSideEffects.OnVlmModelLoaded -> {}
                    ChatBotSideEffects.OnVlmModelLoadError -> {}
                    is ChatBotSideEffects.OnCacheCleared -> {
                        isLoading.value = false
                        viewModel.stopGeneration("cache_cleared")
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnCacheClearFailed -> {
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnVideoSaved -> {
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnVideoSaveFailed -> {
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnImageSaved -> {
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnImageSaveFailed -> {
                        dialogMessage.value = effect.message
                        isDialogOpen.value = true
                    }
                    is ChatBotSideEffects.OnImportFailed -> {}  // shown on the models screen
                    is ChatBotSideEffects.OnToolCallDetected -> {}  // companion only
                    is ChatBotSideEffects.OnServerGenerationFailed -> {
                        isLoading.value = false
                        serverFallbackEffect.value = effect
                    }
                    is ChatBotSideEffects.OnServerRoutingSkipped -> {
                        val msg = when (effect.reason) {
                            ServerRoutingSkipReason.NO_MODEL -> localization.serverNoModelLoaded
                            ServerRoutingSkipReason.UNREACHABLE -> localization.serverUnreachableForGeneration
                        }
                        snackbarHostState.showSnackbar(msg)
                    }
                }
            }
        }
    }

    @Composable
    fun ChatBotScreenView(
        viewModel: ChatBotViewModel,
        localization: Localization,
        conversation: List<ChatUiModel.Message>,
        isLoading: MutableState<Boolean>,
        state: ChatBotState,
        showSuggestions: MutableState<Boolean>,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), propagateMinConstraints = true) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Column(
                                modifier = Modifier
                                    .padding(top = 16.dp)
                            ) {
                                Text(
                                    text = state.greeting,
                                    style = Typography.get().labelSmall
                                )
                                Text(
                                    text = state.header,
                                    style = Typography.get().bodyLarge
                                )
                            }
                        },
                        colors = TopAppBarDefaults.mediumTopAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        ),
                        actions = {
                            val serverHealth by viewModel.serverHealth.collectAsState()
                            val hasServer by viewModel.hasActiveServer.collectAsState()
                            if (hasServer) {
                                ServerStatusDot(serverHealth)
                            }
                            val sharingStatus by remember {
                                KoinPlatform.getKoin().get<ShareDeviceRepository>()
                            }.status.collectAsState()
                            SharingStatusIndicator(sharingStatus, localization)
                            IconButton(
                                onClick = {
                                    showSuggestions.value = false
                                    viewModel.onToggleTemporaryChat()
                                }
                            ) {
                                Icon(
                                    imageVector = LlamatikIcons.TemporaryChat,
                                    contentDescription = localization.temporaryChat,
                                    tint = if (state.isTemporaryChat)
                                        MaterialTheme.colorScheme.primary
                                    else
                                        MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = {
                                    showSuggestions.value = true
                                    viewModel.onClearConversation()
                                }
                            ) {
                                Icon(
                                    imageVector = LlamatikIcons.NewConversation,
                                    contentDescription = localization.deleteConversation
                                )
                            }
                        }
                    )
                }
            ) { paddingValues ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.surfaceDim)
                    )

                    val hasActiveServer by viewModel.hasActiveServer.collectAsState()
                    if (state.isGenerateModelLoading && !state.isGenerateModelLoaded && !hasActiveServer) {
                        ModelLoadingEmptyState(localization = localization)
                    } else if (!state.isGenerateModelLoaded && !hasActiveServer && !state.isInitialSetup) {
                        NoModelEmptyState(
                            localization = localization,
                            onDownloadDefault = { viewModel.downloadDefaultModel() }
                        )
                    } else {
                        val chatUiModel = ChatUiModel(
                            messages = conversation,
                            addressee = ChatUiModel.Author.bot
                        )
                        ChatView(
                            localization,
                            viewModel,
                            chatUiModel,
                            isLoading,
                            state,
                            showSuggestions,
                        )
                    }
                }
            }
        }
    }

    /** Green = online, yellow = reachable but no text model, red = unreachable, grey = checking. */
    @Composable
    private fun ServerStatusDot(health: ServerHealth?) {
        val color = when (health) {
            ServerHealth.ONLINE -> Color(0xFF2E7D32)
            ServerHealth.DEGRADED -> Color(0xFFF9A825)
            ServerHealth.OFFLINE -> Color(0xFFC62828)
            null -> MaterialTheme.colorScheme.outline
        }
        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .size(10.dp)
                .background(color, CircleShape)
        )
    }

    @Composable
    fun ChatHeader() {
        var sizeImage by remember { mutableStateOf(IntSize.Zero) }
        val gradient = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                MaterialTheme.colorScheme.background
            ),
            startY = sizeImage.height.toFloat() / 3,
            endY = sizeImage.height.toFloat()
        )

        Box {
            Image(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .onGloballyPositioned {
                        sizeImage = it.size
                    },
                contentScale = ContentScale.FillWidth,
                painter = painterResource(Res.drawable.a_pair_of_llamas_in_a_field_with_clouds_and_mounta),
                contentDescription = null
            )
            Box(modifier = Modifier.matchParentSize().background(gradient))
        }
    }

    @Composable
    fun ChatView(
        localization: Localization,
        viewModel: ChatBotViewModel,
        chatUiModel: ChatUiModel,
        isLoading: MutableState<Boolean>,
        state: ChatBotState,
        showSuggestions: MutableState<Boolean>,
    ) {
        val audioPermissionRequester = rememberAudioPermissionRequester()
        var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(LaunchPrompt.consume()?.let { TextFieldValue(it, TextRange(it.length)) } ?: TextFieldValue())
        }
        val speakingMessageKey = remember { mutableStateOf<String?>(null) }

        val listState = rememberLazyListState()
        LaunchedEffect(chatUiModel.messages.size) {
            if (chatUiModel.messages.isNotEmpty()) {
                listState.animateScrollToItem(chatUiModel.messages.size - 1)
            }
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (chatUiModel.messages.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.Top,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ChatHeader()
                    if (state.isTemporaryChat) {
                        TemporaryChatIndicator(localization = localization)
                    }
                    LatestNewsCarousel(viewModel, localization, state)
                }
            } else {
                if (state.isTemporaryChat) {
                    TemporaryChatIndicator(localization = localization)
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .widthIn(max = 1000.dp)
                        .align(Alignment.CenterHorizontally)
                        .weight(1f)
                ) {
                    items(chatUiModel.messages.size) { item ->
                        val messageKey = "msg_$item"
                        ChatItem(
                            localization = localization,
                            message = chatUiModel.messages[item],
                            showLoading = isLoading.value && item == chatUiModel.messages.size - 1,
                            progress = if (isLoading.value && item == chatUiModel.messages.size - 1) state.generationProgress else null,
                            isSpeaking = speakingMessageKey.value == messageKey,
                            onSpeak = { text ->
                                speakingMessageKey.value = messageKey
                                viewModel.onSpeak(text)
                            },
                            onStop = {
                                speakingMessageKey.value = null
                                viewModel.onStopSpeaking()
                            },
                            onVideoClick = { message ->
                                viewModel.onVideoSelected(message)
                            },
                            onSaveVideo = { message ->
                                val frames = message.videoFrames ?: return@ChatItem
                                val w = message.videoWidth ?: return@ChatItem
                                val h = message.videoHeight ?: return@ChatItem
                                val fps = message.videoFps ?: return@ChatItem
                                viewModel.onSaveVideo(frames, w, h, fps, message.provenance)
                            },
                            onSaveImage = { message -> viewModel.onSaveImage(message) },
                        )
                    }
                }
            }

            val scope = rememberCoroutineScope()
            val recorder = remember { AudioRecorder() }
            var isListening by remember { mutableStateOf(false) }
            var isTranscribing by remember { mutableStateOf(false) }

            val whisperReady = state.isSttModelLoaded
            val tempWavPath = AudioPaths.tempWavPath()

            ChatInputBox(
                localization = localization,
                state = state,
                viewModel = viewModel,
                showSuggestions = showSuggestions,
                input = input,
                onInputChange = { input = it },
                isListening = isListening,
                isTranscribing = isTranscribing,
                onMicClick = {
                    audioPermissionRequester.requestAndRun(
                        onGranted = {
                            if (!whisperReady || isTranscribing) return@requestAndRun

                            scope.launch {
                                try {
                                    if (!recorder.isRecording) {
                                        // Start recording
                                        showSuggestions.value = false
                                        recorder.start(tempWavPath)
                                        isListening = true
                                    } else {
                                        // Stop recording and transcribe
                                        isListening = false
                                        isTranscribing = true

                                        val wavPath = recorder.stop()

                                        val text = withContext(Dispatchers.Default) {
                                            val lang = getLanguageCode()
                                            WhisperBridge.transcribeWav(wavPath, language = lang).trim()
                                        }

                                        if (text.isNotBlank()) {
                                            val newText =
                                                if (input.text.isBlank()) text
                                                else "${input.text.trimEnd()} $text"
                                            input = input.copy(text = newText)
                                        }
                                    }
                                } catch (t: Throwable) {
                                    isListening = false
                                    isTranscribing = false
                                    runCatching { if (recorder.isRecording) recorder.stop() }
                                    println("[VoiceInput] Error: ${t.message}\n${t.stackTraceToString()}")
                                } finally {
                                    isTranscribing = false
                                }
                            }
                        }
                    )
                }
            )

        }
    }

    @Composable
    fun ChatItem(
        localization: Localization,
        message: ChatUiModel.Message,
        showLoading: Boolean,
        progress: SdProgress? = null,
        isSpeaking: Boolean,
        onSpeak: (String) -> Unit,
        onStop: () -> Unit,
        onVideoClick: (ChatUiModel.Message) -> Unit = {},
        onSaveVideo: (ChatUiModel.Message) -> Unit = {},
        onSaveImage: (ChatUiModel.Message) -> Unit = {},
    ) {
        val navigator = LocalNavigator.currentOrThrow
        val clipboard = LocalClipboardManager.current

        // Encoded images (PNG/JPEG/WEBP/PPM) – kept for future/back-compat.
        val encodedImageBitmap = remember(message.imagePng) {
            message.imagePng?.let { decodeImageBytesToImageBitmap(it, message.imageFileName) }
        }

        // StableDiffusion currently returns raw RGBA bytes.
        val rgbaImageBitmap = remember(message.imageRgba, message.imageWidth, message.imageHeight) {
            val rgba = message.imageRgba ?: return@remember null
            val w = message.imageWidth ?: return@remember null
            val h = message.imageHeight ?: return@remember null
            rgbaToImageBitmap(w, h, rgba)
        }

        // First frame of a generated video as thumbnail.
        val videoThumbnail = remember(message.videoFrames, message.videoWidth, message.videoHeight) {
            val frames = message.videoFrames ?: return@remember null
            val w = message.videoWidth ?: return@remember null
            val h = message.videoHeight ?: return@remember null
            if (frames.isEmpty()) null else rgbaToImageBitmap(w, h, frames[0])
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (message.isFromMe) 48.dp else 16.dp,
                    end = if (message.isFromMe) 16.dp else 48.dp,
                    bottom = 8.dp,
                    top = 8.dp
                )
        ) {
            Box(
                modifier = Modifier
                    .align(if (message.isFromMe) Alignment.End else Alignment.Start)
                    .widthIn(max = CHAT_BUBBLE_MAX_WIDTH_DP.dp)
                    .clip(
                        RoundedCornerShape(
                            topStart = 48f,
                            topEnd = 48f,
                            bottomStart = if (message.isFromMe) 48f else 0f,
                            bottomEnd = if (message.isFromMe) 0f else 48f
                        )
                    )
                    .background(
                        if (message.isFromMe)
                            MaterialTheme.colorScheme.inversePrimary
                        else
                            MaterialTheme.colorScheme.primaryContainer
                    )
                    .padding(16.dp)
            ) {
                if (message.hasVideo) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = CHAT_BUBBLE_MAX_WIDTH_DP.dp)
                            .height(260.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onVideoClick(message)
                                navigator.push(VideoPlayerScreen())
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (videoThumbnail != null) {
                            Image(
                                bitmap = videoThumbnail,
                                contentDescription = localization.generatedVideo,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.matchParentSize()
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = LlamatikIcons.PlayCircle,
                                contentDescription = localization.videoGeneration,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    }
                } else if (message.hasImage) {
                    val bitmapToShow = rgbaImageBitmap ?: encodedImageBitmap
                    if (bitmapToShow != null) {
                        Image(
                            bitmap = bitmapToShow,
                            contentDescription = message.imageFileName ?: localization.generatedImage,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .widthIn(max = CHAT_BUBBLE_MAX_WIDTH_DP.dp)
                                .height(260.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    } else {
                        Text(localization.failedToDecodeImageError)
                    }
                } else {
                    // While streaming, the markdown library re-parses asynchronously on every
                    // token and shows an empty "loading" box in between, which makes the bubble
                    // flicker. Render plain text until generation finishes, then switch to Markdown.
                    if (message.isFromMe) {
                        // The user bubble uses the (light orange) inversePrimary background, so
                        // the default light content color is unreadable in dark mode.
                        Text(text = message.text, color = MaterialTheme.colorScheme.onPrimary)
                    } else if (showLoading) {
                        Text(text = message.text)
                    } else {
                        Markdown(
                            content = message.text,
                            modifier = Modifier.wrapContentSize(),
                            loading = { Text(text = message.text) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.align(if (message.isFromMe) Alignment.End else Alignment.Start),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    modifier = Modifier.align(Alignment.CenterVertically),
                    text = if (message.isFromMe) localization.me else AppBrand.AI_NAME,
                    style = Typography.get().titleSmall,
                    color = if (message.isFromMe) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                )

                Spacer(modifier = Modifier.size(8.dp))

                if (shouldShowAiGeneratedIndicator(message)) {
                    AiGeneratedIndicator(localization = localization)
                    Spacer(modifier = Modifier.size(8.dp))
                }

                if (!message.hasImage) {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(textForCopy(message, localization.aiGeneratedLabel))) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = LlamatikIcons.Copy,
                            contentDescription = localization.copy
                        )
                    }

                    IconButton(
                        onClick = {
                            if (isSpeaking) onStop() else onSpeak(message.text)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (isSpeaking) LlamatikIcons.Stop else LlamatikIcons.Sound,
                            contentDescription = if (isSpeaking) localization.stop else localization.speak
                        )
                    }
                }

                if (message.hasImage && !showLoading) {
                    IconButton(
                        onClick = { onSaveImage(message) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = LlamatikIcons.Save,
                            contentDescription = localization.saveImageToGallery
                        )
                    }
                }

                if (message.hasVideo) {
                    IconButton(
                        onClick = { onSaveVideo(message) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = LlamatikIcons.Save,
                            contentDescription = localization.saveVideoToGallery
                        )
                    }
                }

                if (showLoading) {
                    Spacer(modifier = Modifier.size(8.dp))
                    val fraction = progress?.fraction
                    if (fraction != null) {
                        // Determinate: generation progress reported by stable-diffusion.cpp.
                        Column(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.width(96.dp),
                            )
                            Text(
                                text = "${(fraction * 100).toInt()}%",
                                style = Typography.get().labelSmall,
                            )
                        }
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(10.dp)
                                .align(Alignment.CenterVertically)
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun LatestNewsCarousel(
        viewModel: ChatBotViewModel,
        localization: Localization,
        state: ChatBotState
    ) {
        if (state.latestNews.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = localization.homeLastestNews,
                    style = Typography.get().titleMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)
                )
                Text(
                    text = localization.viewAll,
                    style = Typography.get().titleMedium,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp)
                        .clickable {
                            viewModel.onOpenNewsClicked()
                        }
                )
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                items(state.latestNews.size) { index ->
                    val item = state.latestNews[index]
                    NewsCardSmall(
                        feedItem = item,
                        width = 240.dp,
                        height = 200.dp
                    ) {
                        viewModel.onOpenFeedItemDetail(item.link)
                    }
                    if (index == state.latestNews.size - 1) {
                        Spacer(modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun ModelLoadingEmptyState(localization: Localization) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(72.dp),
                strokeWidth = 4.dp
            )

            Spacer(Modifier.size(24.dp))

            Text(
                text = localization.loadingModel,
                style = Typography.get().titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.size(8.dp))

            Text(
                text = localization.loadingModelDescription,
                style = Typography.get().bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                textAlign = TextAlign.Center
            )
        }
    }

    @Composable
    private fun NoModelEmptyState(
        localization: Localization,
        onDownloadDefault: () -> Unit,
    ) {
        val navigator = LocalNavigator.currentOrThrow
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = LlamatikIcons.Models,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                modifier = Modifier.size(72.dp)
            )

            Spacer(Modifier.size(24.dp))

            Text(
                text = localization.noModelSelected,
                style = Typography.get().titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.size(8.dp))

            Text(
                text = localization.onboardingNoModelEmptyState,
                style = Typography.get().bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.size(32.dp))

            Button(
                onClick = onDownloadDefault,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50)
            ) {
                Text(text = localization.onboardingDownloadDefaultModel)
            }

            Spacer(Modifier.size(12.dp))

            OutlinedButton(
                onClick = { navigator.push(ModelsTabScreen()) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50)
            ) {
                Text(text = localization.onboardingBrowseCatalog)
            }
        }
    }

    @Composable
    private fun TemporaryChatIndicator(
        localization: Localization,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 1.dp
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = LlamatikIcons.TemporaryChat,
                    contentDescription = localization.temporaryChat,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )

                Spacer(modifier = Modifier.size(8.dp))

                Column {
                    Text(
                        text = localization.temporaryChatExplanation,
                        style = Typography.get().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
