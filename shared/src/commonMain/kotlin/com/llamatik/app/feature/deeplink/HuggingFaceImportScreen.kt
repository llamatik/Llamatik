package com.llamatik.app.feature.deeplink

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.koin.koinScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.llamatik.app.feature.chatbot.model.formatModelSize
import com.llamatik.app.feature.models.ModelsTabScreen
import com.llamatik.app.localization.Localization
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.ui.icon.LlamatikIcons
import com.llamatik.app.ui.theme.LlamatikTheme
import com.llamatik.app.ui.theme.Typography
import org.koin.core.parameter.parametersOf

/**
 * Shown when a link from Hugging Face ("Use this model, Llamatik") opens the app: what the model is, which
 * file will be downloaded, and a button to start it. Nothing is downloaded before the user presses it.
 */
class HuggingFaceImportScreen(val request: HuggingFaceModelImportRequest) : Screen {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val viewModel = koinScreenModel<HuggingFaceImportViewModel>(parameters = { parametersOf(request) })
        val state by viewModel.state.collectAsState()
        val loc = getCurrentLocalization()

        LlamatikTheme {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(loc.hfImportTitle, style = Typography.get().titleLarge) },
                        navigationIcon = {
                            IconButton(onClick = {
                                // Leaving during a download cancels it (see the view model).
                                navigator.pop()
                            }) { Icon(LlamatikIcons.Close, contentDescription = loc.hfImportClose) }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    )
                },
            ) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.TopCenter,
                ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(request.repositoryId, style = Typography.get().titleMedium)

                    when (val s = state) {
                        ImportUiState.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(modifier = Modifier.padding(4.dp))
                            Text(loc.hfImportLoading)
                        }

                        is ImportUiState.Problem -> {
                            Text(problemText(loc, s), color = MaterialTheme.colorScheme.error)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (s.problem == ImportProblem.Unavailable) {
                                    Button(onClick = viewModel::load) { Text(loc.hfImportRetry) }
                                }
                                OutlinedButton(onClick = { navigator.pop() }) { Text(loc.hfImportClose) }
                            }
                        }

                        is ImportUiState.Review -> ReviewContent(
                            loc = loc,
                            state = s,
                            onSelect = viewModel::select,
                            onDownload = viewModel::download,
                            onCancel = { navigator.pop() },
                            onOpenModels = {
                                navigator.pop()
                                navigator.push(ModelsTabScreen())
                            },
                        )

                        is ImportUiState.Downloading -> {
                            Text(s.modelName, style = Typography.get().bodyLarge)
                            LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                            Text("${s.percent}%  ·  ${loc.hfImportDownloading}", style = Typography.get().bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = viewModel::cancelDownload) { Text(loc.hfImportCancel) }
                                // The download goes on in the app; this only closes the screen.
                                Button(onClick = { navigator.pop() }) { Text(loc.hfImportClose) }
                            }
                        }

                        is ImportUiState.Done -> {
                            Text(loc.hfImportDone)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    viewModel.loadModel()
                                    navigator.pop()
                                }) { Text(loc.hfImportLoadModel) }
                                OutlinedButton(onClick = { navigator.pop() }) { Text(loc.hfImportClose) }
                            }
                        }

                        is ImportUiState.DownloadFailed -> {
                            Text(s.message ?: loc.hfImportErrorUnavailable, color = MaterialTheme.colorScheme.error)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = viewModel::load) { Text(loc.hfImportRetry) }
                                OutlinedButton(onClick = { navigator.pop() }) { Text(loc.hfImportClose) }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun ReviewContent(
    loc: Localization,
    state: ImportUiState.Review,
    onSelect: (String) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onOpenModels: () -> Unit,
) {
    val repository = state.plan.repository
    val selected = state.plan.options.first { it.path == state.selectedPath }

    repository.description?.let { Text(it, style = Typography.get().bodyMedium) }

    // License, architecture, size and context are shown as they come, without labels, so they read the same in every language.
    val facts = listOfNotNull(
        repository.license,
        repository.architecture,
        repository.parameterCount?.let { "${it / 100_000_000L / 10.0}B" },
        repository.contextLength?.let { "${it / 1024}k" },
    )
    if (facts.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            facts.forEach { SuggestionChip(onClick = {}, label = { Text(it, style = Typography.get().labelSmall) }) }
        }
    }

    // One file asked for in the link is just confirmed; otherwise the user picks among the quantizations.
    if (state.plan.fileWasRequested || state.plan.options.size == 1) {
        OptionRow(loc, selected, selectedState = null, onClick = {})
    } else {
        Text(loc.hfImportChooseFile, style = Typography.get().titleSmall)
        state.plan.options.forEach { option ->
            OptionRow(loc, option, selectedState = option.path == state.selectedPath, onClick = { onSelect(option.path) })
        }
    }

    Text("${loc.hfImportSize}: ${formatModelSize(selected.sizeMb)}", style = Typography.get().bodyMedium)

    when (val existing = state.existing) {
        ExistingModel.None -> Unit
        is ExistingModel.Installed -> Text(loc.hfImportInstalled, color = MaterialTheme.colorScheme.primary)
        is ExistingModel.Listed -> Text(loc.hfImportInList)
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.existing is ExistingModel.Installed) {
            Button(onClick = onOpenModels) { Text(loc.hfImportOpenExisting) }
        } else {
            Button(onClick = onDownload) { Text(loc.hfImportDownload) }
        }
        OutlinedButton(onClick = onCancel) { Text(loc.hfImportCancel) }
    }
}

/** One file: its name, quantization, size, and whether it should fit this device. [selectedState] null = no radio button. */
@Composable
private fun OptionRow(loc: Localization, option: GgufOption, selectedState: Boolean?, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().let { if (selectedState != null) it.clickable(onClick = onClick) else it },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selectedState != null) RadioButton(selected = selectedState, onClick = onClick)
            Column(modifier = Modifier.weight(1f)) {
                Text(option.fileName, style = Typography.get().bodyMedium)
                val parts = listOfNotNull(
                    option.quantization,
                    formatModelSize(option.sizeMb),
                    if (option.isSplit) loc.hfImportFiles(option.files.size) else null,
                )
                Text(parts.joinToString("  ·  "), style = Typography.get().labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (option.fits) {
                    true -> Text(loc.hfImportFits, style = Typography.get().labelSmall, color = MaterialTheme.colorScheme.primary)
                    false -> Text(loc.hfImportTooBig, style = Typography.get().labelSmall, color = MaterialTheme.colorScheme.error)
                    null -> Unit
                }
            }
        }
    }
}

private fun problemText(loc: Localization, problem: ImportUiState.Problem): String = when (problem.problem) {
    ImportProblem.InvalidLink -> loc.hfImportErrorInvalidLink
    ImportProblem.NotFound -> loc.hfImportErrorNotFound
    ImportProblem.Gated -> loc.hfImportErrorGated
    ImportProblem.Private -> loc.hfImportErrorPrivate
    ImportProblem.Unavailable -> loc.hfImportErrorUnavailable
    ImportProblem.NoGgufFiles -> loc.hfImportErrorNoGguf
    ImportProblem.FileNotFound -> loc.hfImportErrorFileNotFound(problem.detail.orEmpty())
    ImportProblem.FileNotSupported -> loc.hfImportErrorFileNotSupported
    ImportProblem.UnsupportedKind -> loc.hfImportErrorUnsupportedKind
}
