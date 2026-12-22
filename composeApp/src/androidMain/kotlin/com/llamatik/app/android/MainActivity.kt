package com.llamatik.app.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import com.llamatik.app.MainApp
import com.llamatik.app.common.model.theme.DarkThemeConfig
import com.llamatik.app.feature.deeplink.HuggingFaceLink
import com.llamatik.app.feature.deeplink.IncomingLinks
import com.llamatik.app.feature.reviews.ReviewEntryPoint
import com.llamatik.app.ui.theme.LlamatikTheme
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.init
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Provide the current Activity to the shared review system.
        ReviewEntryPoint.setContext(this)
        FileKit.init(this)

        // A link that started the app. Not on a recreation (rotation, theme change): the intent is the same
        // one again and the link was already handled.
        if (savedInstanceState == null) handleLink(intent)

        val uiState: MainActivityUiState by mutableStateOf(MainActivityUiState.Loading)

        enableEdgeToEdge()

        setContent {
            val darkTheme = shouldUseDarkTheme(uiState)

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle =
                        SystemBarStyle.auto(
                            lightScrim = android.graphics.Color.TRANSPARENT,
                            darkScrim = android.graphics.Color.TRANSPARENT,
                        ) { darkTheme },
                    navigationBarStyle =
                        SystemBarStyle.auto(
                            lightScrim = lightScrim,
                            darkScrim = darkScrim,
                        ) { darkTheme },
                )
                onDispose {}
            }

            LlamatikTheme(darkTheme = darkTheme) {
                MainApp()
            }
        }
    }

    /** A link opened while the app was already running (the activity is single-task). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLink(intent)
    }

    /**
     * Passes a `https://www.llamatik.com/open_from_hf` or `llamatik://` link to the shared code, which
     * validates it (host, path and parameters); any other kind of intent is ignored here.
     * The link is cleared from the intent afterwards so it is not handled twice, and a link replayed by
     * the system when the app is reopened from the recent apps list is not handled at all.
     */
    private fun handleLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (!isModelLinkScheme(data.scheme)) return
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!fromHistory) IncomingLinks.handle(data.toString())
        intent.data = null
    }

    private fun isModelLinkScheme(scheme: String?): Boolean =
        HuggingFaceLink.SCHEME.equals(scheme, ignoreCase = true) || HuggingFaceLink.WEB_SCHEME.equals(scheme, ignoreCase = true)

    private fun copyModelFromResources(
        context: Context,
        resourcePath: String,
        outputFileName: String,
    ): String {
        val outputFile = File(context.cacheDir, outputFileName)
        if (!outputFile.exists()) {
            context.classLoader.getResourceAsStream(resourcePath)?.use { input ->
                outputFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: throw IllegalArgumentException("Resource $resourcePath not found.")
        }
        return outputFile.absolutePath
    }

    private fun copyModelFromAssetsToCache(context: Context): String {
        val assetName = "nomic_embed_text_v1_5_q4_0.gguf"
        val file = File(context.cacheDir, assetName)
        if (!file.exists()) {
            context.assets.open(assetName).use { input ->
                file.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        return file.absolutePath
    }

    override fun onDestroy() {
        // Avoid holding a stale Activity reference in shared code.
        ReviewEntryPoint.clearContext()
        super.onDestroy()
    }
}

@Composable
fun shouldUseDarkTheme(uiState: MainActivityUiState): Boolean =
    when (uiState) {
        MainActivityUiState.Loading -> isSystemInDarkTheme()
        is MainActivityUiState.Success ->
            when (uiState.userData.darkThemeConfig) {
                DarkThemeConfig.FOLLOW_SYSTEM -> isSystemInDarkTheme()
                DarkThemeConfig.LIGHT -> false
                DarkThemeConfig.DARK -> true
            }
    }

/**
 * The default light scrim, as defined by androidx and the platform:
 * https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:activity/activity/src/main/java/androidx/activity/EdgeToEdge.kt;l=35-38;drc=27e7d52e8604a080133e8b842db10c89b4482598
 */
private val lightScrim = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)

/**
 * The default dark scrim, as defined by androidx and the platform:
 * https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:activity/activity/src/main/java/androidx/activity/EdgeToEdge.kt;l=40-44;drc=27e7d52e8604a080133e8b842db10c89b4482598
 */
private val darkScrim = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
