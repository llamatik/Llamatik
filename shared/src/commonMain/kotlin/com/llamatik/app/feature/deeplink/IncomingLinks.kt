package com.llamatik.app.feature.deeplink

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What the app is asked to do by a link from outside. */
sealed interface IncomingLink {
    data class ImportFromHuggingFace(val request: HuggingFaceModelImportRequest) : IncomingLink

    /** A link that was refused; the app says so instead of ignoring it. */
    data class Invalid(val reason: LinkRejection) : IncomingLink
}

/**
 * Where links from outside the app arrive, whatever the platform did to receive them.
 *
 * Links are kept until the screen that shows them is ready, so one that arrives while the app starts is not
 * lost. The same link twice in a row within a few seconds counts once, because the platforms can report one
 * opening more than once (a recreated Android activity, a SwiftUI scene that is shown again).
 */
class IncomingLinkRouter(
    private val duplicateWindow: Duration = 3.seconds,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val channel = Channel<IncomingLink>(Channel.UNLIMITED)
    private var lastRequest: HuggingFaceModelImportRequest? = null
    private var lastAt = clock.markNow()

    /** Collected by one consumer: the root of the UI. */
    val events: Flow<IncomingLink> = channel.receiveAsFlow()

    /** Accepts a link as the platform received it. Returns false when it was dropped as a repeat. */
    fun handle(rawLink: String): Boolean {
        return when (val parsed = HuggingFaceLink.parse(rawLink)) {
            is LinkParseResult.Rejected -> channel.trySend(IncomingLink.Invalid(parsed.reason)).isSuccess
            is LinkParseResult.Accepted -> {
                val repeat = parsed.request == lastRequest && lastAt.elapsedNow() < duplicateWindow
                if (repeat) return false
                lastRequest = parsed.request
                lastAt = clock.markNow()
                channel.trySend(IncomingLink.ImportFromHuggingFace(parsed.request)).isSuccess
            }
        }
    }
}

/** The app's one router. Platform code calls [handle]; the UI collects [events]. */
object IncomingLinks {
    private val router = IncomingLinkRouter()

    val events: Flow<IncomingLink> get() = router.events

    /** Called by the platform with the link it was opened with. Safe to call from any thread, and with any text. */
    fun handle(rawLink: String): Boolean = router.handle(rawLink)
}
