package com.llamatik.app.feature.deeplink

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import cafe.adriel.voyager.navigator.Navigator
import com.llamatik.app.localization.getCurrentLocalization

/**
 * Receives links from outside the app (see [IncomingLinks]) and opens what they ask for. It sits inside the
 * root navigator, so a link that arrived while the app was starting is delivered as soon as there is
 * somewhere to show it.
 */
@Composable
fun ExternalLinkHandler(navigator: Navigator) {
    val loc = getCurrentLocalization()
    var refused by remember { mutableStateOf(false) }

    LaunchedEffect(navigator) {
        IncomingLinks.events.collect { link ->
            when (link) {
                is IncomingLink.ImportFromHuggingFace -> {
                    // The same import is not stacked on itself.
                    val top = navigator.lastItemOrNull
                    if (!(top is HuggingFaceImportScreen && top.request == link.request)) {
                        navigator.push(HuggingFaceImportScreen(link.request))
                    }
                }
                is IncomingLink.Invalid -> refused = true
            }
        }
    }

    if (refused) {
        AlertDialog(
            onDismissRequest = { refused = false },
            title = { Text(loc.hfImportTitle) },
            text = { Text(loc.hfImportErrorInvalidLink) },
            confirmButton = { TextButton(onClick = { refused = false }) { Text(loc.hfImportClose) } },
        )
    }
}
