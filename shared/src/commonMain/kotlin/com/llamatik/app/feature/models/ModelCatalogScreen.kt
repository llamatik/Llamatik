package com.llamatik.app.feature.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.koin.koinNavigatorScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.llamatik.app.feature.chatbot.model.ModelCategory
import com.llamatik.app.feature.chatbot.ui.ModelRow
import com.llamatik.app.feature.chatbot.viewmodel.ChatBotSideEffects
import com.llamatik.app.feature.chatbot.viewmodel.ChatBotViewModel
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.permissions.rememberNotificationPermissionRequester
import com.llamatik.app.platform.PlatformInfo
import org.koin.core.parameter.ParametersHolder

enum class ModelCatalogType {
    Generate, Embed, Stt, StableDiffusion, Vlm, Lora
}

class ModelCatalogScreen(private val type: ModelCatalogType) : Screen {
    @Composable
    override fun Content() {
        val localization = getCurrentLocalization()
        val navigator = LocalNavigator.currentOrThrow
        val notificationPermissionRequester = rememberNotificationPermissionRequester()

        val viewModel = navigator.koinNavigatorScreenModel<ChatBotViewModel>(
            parameters = { ParametersHolder(listOf(navigator).toMutableList(), false) }
        )

        val state by viewModel.state.collectAsState()
        val downloadStates by viewModel.downloadStates.collectAsState()
        val downloadingMap = downloadStates.mapValues { it.value.inProgress }
        val progressMap = downloadStates.mapValues { it.value.progress.coerceIn(0, 100) / 100f }

        val loadingModelName = remember { mutableStateOf<String?>(null) }
        var showDownloadFromUrl by remember { mutableStateOf(false) }
        val snackbarHostState = remember { SnackbarHostState() }

        // Clear loading spinner when the model finishes loading (success or error)
        LaunchedEffect(Unit) {
            viewModel.sideEffects.collect { effect ->
                when (effect) {
                    is ChatBotSideEffects.OnStableDiffusionModelLoaded,
                    is ChatBotSideEffects.OnStableDiffusionModelLoadError,
                    is ChatBotSideEffects.OnGenerateModelLoaded,
                    is ChatBotSideEffects.OnGenerateModelLoadError,
                    is ChatBotSideEffects.OnSttModelLoaded,
                    is ChatBotSideEffects.OnSttModelLoadError,
                    is ChatBotSideEffects.OnVlmModelLoaded,
                    is ChatBotSideEffects.OnVlmModelLoadError,
                    is ChatBotSideEffects.OnEmbedModelLoaded,
                    is ChatBotSideEffects.OnEmbedModelLoadError -> loadingModelName.value = null
                    is ChatBotSideEffects.OnImportFailed -> snackbarHostState.showSnackbar(effect.message)
                    else -> Unit
                }
            }
        }

        val catalogCategory = when (type) {
            ModelCatalogType.Generate -> ModelCategory.Generate
            ModelCatalogType.Embed -> ModelCategory.Embed
            ModelCatalogType.Stt -> ModelCategory.Stt
            ModelCatalogType.StableDiffusion -> ModelCategory.StableDiffusion
            ModelCatalogType.Vlm -> ModelCategory.Vlm
            ModelCatalogType.Lora -> ModelCategory.Lora
        }

        if (showDownloadFromUrl) {
            DownloadFromUrlDialog(
                initialCategory = catalogCategory,
                onDismiss = { showDownloadFromUrl = false },
                onConfirm = { url, name, category ->
                    viewModel.onDownloadFromUrl(url, name, category)
                    showDownloadFromUrl = false
                },
            )
        }

        val (models, selectedName) = when (type) {
            ModelCatalogType.Generate -> state.generateModels to state.selectedGenerateModelName
            ModelCatalogType.Embed -> state.embedModels to state.selectedEmbedModelName
            ModelCatalogType.Stt -> state.sttModels to state.selectedSttModelName
            ModelCatalogType.StableDiffusion -> state.stableDiffusionModels to state.selectedStableDiffusionModelName
            ModelCatalogType.Vlm -> state.vlmModels to state.selectedVlmModelName
            // Several adapters can be on at once, so "current" comes from activeLoraAdapterNames below
            ModelCatalogType.Lora -> state.loraModels to null
        }

        val screenTitle = when (type) {
            ModelCatalogType.Generate -> "Generate Models"
            ModelCatalogType.Embed -> "Embed Models"
            ModelCatalogType.Stt -> "Speech to Text Models"
            ModelCatalogType.StableDiffusion -> "Image Generation Models"
            ModelCatalogType.Vlm -> "Vision Models"
            ModelCatalogType.Lora -> localization.loraAdapterModels
        }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(screenTitle) },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = localization.backLabel
                            )
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!PlatformInfo.isWasm) {
                        SmallFloatingActionButton(onClick = { viewModel.onImportLocalModel(catalogCategory) }) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = localization.importFromFile,
                            )
                        }
                    }
                    FloatingActionButton(onClick = { showDownloadFromUrl = true }) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = localization.downloadFromUrl,
                        )
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                if (type == ModelCatalogType.Lora) {
                    Text(
                        text = localization.loraAdaptersHint,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                models.forEach { model ->
                    val companionUrls = listOfNotNull(model.vaeUrl, model.t5xxlUrl, model.clipVisionUrl)
                    val isAnyCompanionDownloading = companionUrls.any { downloadingMap[it] == true }
                    val companionProgress = if (companionUrls.isEmpty()) 1f else
                        companionUrls.map { progressMap[it] ?: 0f }.average().toFloat()
                    val companionsReady = companionUrls.isEmpty() || model.name in state.sdCompanionsReady
                    ModelRow(
                        model = model,
                        isCurrent = if (type == ModelCatalogType.Lora) model.name in state.activeLoraAdapterNames else model.name == selectedName,
                        capabilities = if (type == ModelCatalogType.Vlm) state.vlmCapabilities else null,
                        isDownloading = downloadingMap[model.url] == true,
                        progress = progressMap[model.url] ?: 0f,
                        isSelecting = (model.name == loadingModelName.value),
                        companionsReady = companionsReady,
                        isAnyCompanionDownloading = isAnyCompanionDownloading,
                        companionProgress = companionProgress,
                        onDownloadCompanionsClicked = { m -> viewModel.onDownloadCompanions(m) },
                        onModelSelectedClicked = { m ->
                            // Adapters apply at once and show their state in the row, so they need no spinner
                            if (type != ModelCatalogType.Lora) loadingModelName.value = m.name
                            when (type) {
                                ModelCatalogType.Generate -> viewModel.onGenerateModelSelected(m)
                                ModelCatalogType.Embed -> viewModel.onEmbedModelSelected(m)
                                ModelCatalogType.Stt -> viewModel.onSttModelSelected(m)
                                ModelCatalogType.StableDiffusion -> viewModel.onStableDiffusionModelSelected(m)
                                ModelCatalogType.Vlm -> viewModel.onVlmModelSelected(m)
                                ModelCatalogType.Lora -> viewModel.onLoraAdapterSelected(m)
                            }
                        },
                        onUnloadModelClicked = { m -> viewModel.onUnloadModel(m, catalogCategory) },
                        onDownloadModelClicked = { m ->
                            notificationPermissionRequester.requestAndRun(
                                onGranted = { viewModel.onDownloadModel(m) }
                            )
                        },
                        onDeleteModelClicked = { viewModel.onDeleteModel(it) },
                        onCancelDownloadClicked = { viewModel.onCancelDownload(it) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
