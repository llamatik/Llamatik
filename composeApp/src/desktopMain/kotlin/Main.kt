import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.llamatik.app.MainApp
import com.llamatik.app.di.appModule
import com.llamatik.app.feature.deeplink.DesktopLinkRelay
import com.llamatik.app.feature.deeplink.DesktopProtocolRegistration
import com.llamatik.app.feature.deeplink.IncomingLinks
import com.llamatik.app.localization.getCurrentLocalization
import com.llamatik.app.resources.Res
import com.llamatik.app.resources.llamatik_icon_logo
import com.llamatik.app.ui.theme.LlamatikTheme
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.startKoin

@OptIn(ExperimentalMaterial3Api::class, InternalResourceApi::class)
fun main(args: Array<String>) {
    // "Use this model, Llamatik" on Hugging Face opens llamatik://open_from_hf?... On Windows and Linux the
    // link arrives as an argument of a new process; macOS sends it to the running app as an event.
    val relay = DesktopLinkRelay()
    val link = DesktopLinkRelay.linkFrom(args)
    val primary = relay.acquirePrimary()
    if (link != null && !primary) {
        // Another Llamatik is running: hand the link to it instead of opening a second app.
        relay.forward(link)
        return
    }
    if (primary) relay.listen { IncomingLinks.handle(it) }
    // The .deb and .msi cannot register the scheme themselves, so an installed app does it for this user.
    DesktopProtocolRegistration().registerInBackground()
    relay.installOpenUriHandler { IncomingLinks.handle(it) }
    link?.let { IncomingLinks.handle(it) }

    application {
        startKoin {
            modules(appModule())
        }
        val windowState = rememberWindowState(placement = WindowPlacement.Maximized)
        val localization = getCurrentLocalization()

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = localization.appName,
            icon = painterResource(Res.drawable.llamatik_icon_logo),
        ) {
            // A link arrived while the window was hidden or minimized: bring it forward.
            LaunchedEffect(Unit) {
                relay.arrived.collect {
                    windowState.isMinimized = false
                    window.toFront()
                }
            }
            LlamatikTheme {
                MainApp()
            }
        }
    }
}
