package com.llamatik.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.llamatik.app.feature.debugmenu.viewmodel.DebugMenuState
import com.llamatik.app.feature.debugmenu.viewmodel.DebugMenuViewModel
import com.llamatik.app.localization.Localization
import com.llamatik.app.ui.icon.LlamatikIcons
import com.llamatik.app.ui.theme.Typography

/**
 * Per-chat KV cache: a switch to keep it or not, and a button to delete what is saved. Turning the
 * switch off also deletes the saved caches.
 */
@Composable
internal fun KvCacheSettingsSection(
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
                    imageVector = LlamatikIcons.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
                Column {
                    Text(text = localization.kvCacheTitle, style = Typography.get().bodyMedium)
                    Text(
                        text = localization.kvCacheDescription,
                        style = Typography.get().labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    )
                }
            }
            Switch(
                checked = state.kvCacheEnabled,
                onCheckedChange = viewModel::onKvCacheEnabledChanged,
            )
        }

        if (state.kvCacheEnabled) {
            OutlinedButton(onClick = viewModel::onClearKvCache) {
                Icon(
                    imageVector = LlamatikIcons.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (state.kvCacheCleared) localization.kvCacheCleared else localization.kvCacheClear,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}
