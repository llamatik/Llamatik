package com.llamatik.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.llamatik.app.feature.debugmenu.viewmodel.DebugMenuState
import com.llamatik.app.feature.debugmenu.viewmodel.DebugMenuViewModel
import com.llamatik.app.localization.Localization
import com.llamatik.app.ui.icon.LlamatikIcons
import com.llamatik.app.ui.theme.Typography
import com.llamatik.sdk.agent.web.WebSearchProviderId

/**
 * Opt-in for the agent's web search: a switch, the search engine, and the Brave key. The first use is
 * still confirmed in the chat, where the privacy implications are spelled out.
 */
@Composable
internal fun WebSearchSettingsSection(
    state: DebugMenuState,
    viewModel: DebugMenuViewModel,
    localization: Localization,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = LlamatikIcons.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
                Column {
                    Text(text = localization.webSearchTitle, style = Typography.get().bodyMedium)
                    Text(
                        text = localization.webSearchDescription,
                        style = Typography.get().labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
            }
            Switch(
                checked = state.webSearchEnabled,
                onCheckedChange = viewModel::onWebSearchEnabledChanged,
            )
        }

        if (state.webSearchEnabled) {
            Text(
                text = localization.webSearchEngine,
                style = Typography.get().labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.webSearchProvider == WebSearchProviderId.DUCKDUCKGO,
                    onClick = { viewModel.onWebSearchProviderChanged(WebSearchProviderId.DUCKDUCKGO) },
                    label = { Text(localization.webSearchDuckDuckGo) },
                )
                FilterChip(
                    selected = state.webSearchProvider == WebSearchProviderId.BRAVE,
                    onClick = { viewModel.onWebSearchProviderChanged(WebSearchProviderId.BRAVE) },
                    label = { Text(localization.webSearchBrave) },
                )
                FilterChip(
                    selected = state.webSearchProvider == WebSearchProviderId.SEARXNG,
                    onClick = { viewModel.onWebSearchProviderChanged(WebSearchProviderId.SEARXNG) },
                    label = { Text(localization.webSearchSearxng) },
                )
            }
            if (state.webSearchProvider == WebSearchProviderId.SEARXNG) {
                OutlinedTextField(
                    value = state.searxngUrl,
                    onValueChange = viewModel::onSearxngUrlChanged,
                    label = { Text(localization.webSearchSearxngUrlLabel) },
                    supportingText = { Text(localization.webSearchSearxngHelp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.webSearchProvider == WebSearchProviderId.BRAVE) {
                OutlinedTextField(
                    value = state.braveApiKey,
                    onValueChange = viewModel::onBraveApiKeyChanged,
                    label = { Text(localization.webSearchBraveKeyLabel) },
                    supportingText = { Text(localization.webSearchBraveKeyHelp) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = localization.webSearchReadPages, style = Typography.get().bodyMedium)
                    Text(
                        text = localization.webSearchReadPagesHelp,
                        style = Typography.get().labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
                Switch(
                    checked = state.readResultPages,
                    onCheckedChange = viewModel::onReadResultPagesChanged,
                )
            }
        }
    }
}
