package com.llamatik.app.feature.agent

import com.llamatik.sdk.agent.web.WebAccessConsent
import com.llamatik.sdk.agent.web.WebAccessDecision
import com.llamatik.sdk.agent.web.WebAccessRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Connects the agent, which must ask before using the network, to the chat screen, which shows the
 * question. The agent suspends in [request] until the user answers in the dialog that observes [pending].
 *
 * One question is shown at a time. If nobody answers (the screen is gone), the answer is "don't allow".
 */
class WebAccessBroker : WebAccessConsent {

    private val _pending = MutableStateFlow<WebAccessRequest?>(null)

    /** The question to show, or null when there is none. */
    val pending: StateFlow<WebAccessRequest?> = _pending.asStateFlow()

    private val mutex = Mutex()
    private var answer: CompletableDeferred<WebAccessDecision>? = null

    override suspend fun request(request: WebAccessRequest): WebAccessDecision = mutex.withLock {
        val deferred = CompletableDeferred<WebAccessDecision>()
        answer = deferred
        _pending.value = request
        try {
            withTimeoutOrNull(ANSWER_TIMEOUT_MS) { deferred.await() } ?: WebAccessDecision.DENY
        } finally {
            _pending.value = null
            answer = null
        }
    }

    /** Called by the dialog. */
    fun resolve(decision: WebAccessDecision) {
        answer?.complete(decision)
    }

    private companion object {
        const val ANSWER_TIMEOUT_MS = 5 * 60 * 1000L
    }
}
