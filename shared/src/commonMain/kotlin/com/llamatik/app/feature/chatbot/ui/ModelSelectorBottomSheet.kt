package com.llamatik.app.feature.chatbot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.progressSemantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llamatik.app.feature.chatbot.model.AgentSupport
import com.llamatik.app.feature.chatbot.model.LlamaModel
import com.llamatik.app.feature.chatbot.model.SdCapability
import com.llamatik.app.feature.chatbot.model.formatModelSize
import com.llamatik.app.feature.chatbot.model.totalSizeMb
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.ui.theme.Typography
import com.llamatik.core.platform.MultimodalCapabilities

@Composable
fun ModelCategoryRow(
    title: String,
    selectedName: String?,
    onClick: () -> Unit,
    isLoading: Boolean = false,
) {
    val localization = getCurrentLocalization()
    val subtitle = selectedName?.takeIf { it.isNotBlank() } ?: localization.noModelSelected

    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = Typography.get().titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                if (isLoading && selectedName == null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(
                        text = subtitle,
                        style = Typography.get().labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
fun ModelRow(
    model: LlamaModel,
    isCurrent: Boolean,
    capabilities: MultimodalCapabilities? = null,
    isDownloading: Boolean,
    progress: Float,
    isSelecting: Boolean,
    companionsReady: Boolean = true,
    isAnyCompanionDownloading: Boolean = false,
    companionProgress: Float = 0f,
    onModelSelectedClicked: (LlamaModel) -> Unit,
    onDownloadModelClicked: (LlamaModel) -> Unit,
    onDownloadCompanionsClicked: (LlamaModel) -> Unit = {},
    onUnloadModelClicked: (LlamaModel) -> Unit = {},
    onDeleteModelClicked: (LlamaModel) -> Unit,
    onCancelDownloadClicked: (LlamaModel) -> Unit,
) {
    val localization = getCurrentLocalization()
    val hasLocalFile = !model.localPath.isNullOrEmpty() || !model.fileName.isNullOrEmpty()
    var localDownloading by remember(model.url, isDownloading) { mutableStateOf(isDownloading) }
    val effectiveDownloading = localDownloading || isDownloading

    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Memory,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(model.name, style = Typography.get().labelLarge)
                val totalMb = model.totalSizeMb
                val sizeText = if (totalMb > model.sizeMb) {
                    "${formatModelSize(totalMb)} ${localization.modelSizeTotal} (${formatModelSize(model.sizeMb)} ${localization.modelSizeModel})"
                } else {
                    formatModelSize(totalMb)
                }
                Text(sizeText, style = Typography.get().labelSmall)
                if (isCurrent && capabilities != null && (capabilities.vision || capabilities.audio)) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (capabilities.vision) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.serverCapabilityVision, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    labelColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (capabilities.audio) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.serverCapabilityAudio, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    labelColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                    }
                }
                if (model.sdCapability != null || model.mobileSuitability != null || model.multilingual != null || model.agentSupport != null ||
                    model.recommendedForDevice || model.restrictedLicense) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (model.sdCapability == SdCapability.Image || model.sdCapability == SdCapability.ImageAndVideo) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.modelImage, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (model.sdCapability == SdCapability.Video || model.sdCapability == SdCapability.ImageAndVideo) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.modelVideo, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    labelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (model.multilingual != null) {
                            val isMultilingual = model.multilingual
                            SuggestionChip(
                                onClick = {},
                                label = {
                                    Text(
                                        if (isMultilingual) localization.modelMultilingual else localization.modelEnglishOnly,
                                        style = Typography.get().labelSmall
                                    )
                                },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = if (isMultilingual)
                                        MaterialTheme.colorScheme.secondaryContainer
                                    else
                                        MaterialTheme.colorScheme.surfaceVariant,
                                    labelColor = if (isMultilingual)
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    else
                                        MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (model.recommendedForDevice) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.modelRecommendedForDevice, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    labelColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (model.restrictedLicense) {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(localization.modelLicenseRestricted, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    labelColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        model.agentSupport?.let { support ->
                            val (label, container, content) = when (support) {
                                AgentSupport.Recommended -> Triple(
                                    localization.modelAgentRecommended,
                                    MaterialTheme.colorScheme.tertiaryContainer,
                                    MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                AgentSupport.Basic -> Triple(
                                    localization.modelAgentBasic,
                                    MaterialTheme.colorScheme.secondaryContainer,
                                    MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                AgentSupport.NotSuitable -> Triple(
                                    localization.modelAgentNotSuitable,
                                    MaterialTheme.colorScheme.surfaceVariant,
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            SuggestionChip(
                                onClick = {},
                                label = { Text(label, style = Typography.get().labelSmall) },
                                colors = SuggestionChipDefaults.suggestionChipColors(containerColor = container, labelColor = content),
                                modifier = Modifier.height(24.dp)
                            )
                        }
                        if (model.mobileSuitability != null) {
                            Spacer(Modifier.width(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                repeat(4) { index ->
                                    Icon(
                                        imageVector = if (index < model.mobileSuitability) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                        contentDescription = null,
                                        tint = if (index < model.mobileSuitability)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (hasLocalFile) {
                if (isCurrent) {
                    FilledTonalButton(onClick = { onUnloadModelClicked(model) }) {
                        Text(localization.modelUnload)
                    }
                } else if (isAnyCompanionDownloading) {
                    Column(horizontalAlignment = Alignment.End) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(localization.modelDownloadingCompanions, style = Typography.get().labelSmall)
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { companionProgress },
                            modifier = Modifier
                                .width(140.dp)
                                .progressSemantics()
                        )
                    }
                } else if (!companionsReady) {
                    Button(onClick = { onDownloadCompanionsClicked(model) }) {
                        Text(localization.modelDownloadCompanions, style = Typography.get().labelSmall)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { if (!isSelecting) onModelSelectedClicked(model) },
                            enabled = !isSelecting
                        ) {
                            if (isSelecting) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(localization.loading)
                                }
                            } else {
                                Text(localization.select)
                            }
                        }
                        FilledTonalButton(
                            onClick = { onDeleteModelClicked(model) },
                            enabled = !isSelecting
                        ) {
                            Text(localization.delete)
                        }
                    }
                }
            } else {
                if (effectiveDownloading) {
                    Column(horizontalAlignment = Alignment.End) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(localization.downloading, style = Typography.get().labelSmall)
                            TextButton(onClick = { onCancelDownloadClicked(model) }) {
                                Text(localization.stop)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .width(140.dp)
                                .progressSemantics()
                        )
                    }
                } else {
                    Button(onClick = { localDownloading = true; onDownloadModelClicked(model) }) {
                        Text(localization.download)
                    }
                }
            }
        }

        if (effectiveDownloading || !hasLocalFile) {
            Spacer(Modifier.height(8.dp))
        }
    }
}
