package com.llamatik.app.feature.chatbot.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.llamatik.app.feature.chatbot.viewmodel.ChatUiModel
import com.llamatik.app.localization.Localization
import com.llamatik.core.provenance.GeneratedContentExporter

/**
 * Whether the "AI generated" indicator applies to [message]: assistant output only (text, image
 * or video), never user messages, and not before the assistant has produced anything.
 */
fun shouldShowAiGeneratedIndicator(message: ChatUiModel.Message): Boolean =
    !message.isFromMe && (message.text.isNotBlank() || message.hasImage || message.hasVideo)

/**
 * Text placed on the clipboard when the user copies a message. Assistant prose gets a disclosure
 * line so the AI origin travels with it. Code, commands, JSON and short values are copied as they
 * are, so they still paste intact; the user's own text is never changed.
 */
fun textForCopy(message: ChatUiModel.Message, label: String): String =
    if (message.isFromMe) message.text else GeneratedContentExporter.markTextForSharing(message.text, label)

/**
 * Small, subtle "AI generated" label. Tapping it explains where responses come from. It says
 * nothing about the accuracy of the content other than that it may be inaccurate.
 */
@Composable
fun AiGeneratedIndicator(localization: Localization, modifier: Modifier = Modifier) {
    var showInfo by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clickable(role = Role.Button, onClickLabel = localization.aiGeneratedInfoDescription) { showInfo = true }
            .semantics(mergeDescendants = true) {
                contentDescription = "${localization.aiGeneratedLabel}. ${localization.aiGeneratedInfoDescription}"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null, // described by the merged row semantics
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = localization.aiGeneratedLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(localization.aiGeneratedLabel) },
            text = {
                Text(localization.aiGeneratedInfoText + "\n\n" + localization.aiGeneratedFilesInfoText)
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) { Text(localization.gotIt) }
            },
        )
    }
}
