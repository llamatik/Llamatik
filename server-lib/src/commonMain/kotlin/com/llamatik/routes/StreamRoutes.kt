package com.llamatik.routes

import com.llamatik.API_VERSION
import com.llamatik.util.respondStreamCancel
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

// Outside every feature prefix: a stream of any kind can be cancelled, also while the host is busy.
private const val STREAM_CANCEL = "$API_VERSION/stream/cancel"

/** Endpoints shared by all resumable streams, whichever route started them. */
fun Route.streamRoutes() {
    // Stops one stream, by the id its client chose, without touching other clients' streams.
    post(STREAM_CANCEL) {
        call.respondStreamCancel()
    }
}
