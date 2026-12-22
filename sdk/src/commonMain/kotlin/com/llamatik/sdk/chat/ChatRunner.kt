package com.llamatik.sdk.chat

import co.touchlab.kermit.Logger
import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.GenerationHandle
import com.llamatik.core.platform.InferenceBackend
import com.llamatik.core.platform.LlamaBridge
import com.llamatik.core.platform.LlamaSession
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.min

@OptIn(ExperimentalAtomicApi::class)
object ChatRunner {

    fun stream(
        session: LlamaSession? = null,
        system: String? = null,
        contexts: List<String> = emptyList(),
        messages: List<ChatMessage>,
        template: PromptTemplate = Gemma3,
        maxTokens: Int = 1024,
        contextTokens: Int = 4096,
        labels: PromptRenderer.Labels = PromptRenderer.Labels(),
        backend: InferenceBackend? = null,
        managed: ManagedChatSession? = null,
        onDelta: (String) -> Unit,
        onComplete: (final: String) -> Unit,
        onError: (String) -> Unit,
    ): GenerationHandle {
        // A managed session rebuilds from a history cut to half the context, so the next rebuild is a few turns away.
        val windowBudget = if (managed != null && backend == null) contextTokens / 2 else contextTokens
        val windowedMessages = windowHistory(messages, system, windowBudget, maxTokens)
        // The native chat template belongs to the model loaded in LlamaBridge, not to a custom backend.
        val nativePrompt = if (backend == null) buildNativePrompt(system, contexts, windowedMessages) else null
        val prompt: String
        val stop: List<String>
        if (nativePrompt != null) {
            prompt = nativePrompt
            stop = emptyList()
        } else {
            prompt = PromptRenderer.render(system, contexts, windowedMessages, template, labels)
            stop = template.stopSequences
        }
        Logger.d { "ChatRunner: turns=${messages.size} promptLen=${prompt.length} usedNative=${nativePrompt != null}" }

        var acc = StringBuilder()
        // Set from the backend's thread and from the caller's handle, so it must be atomic.
        val done = AtomicBoolean(false)
        var tokenCount = 0

        // The backend's handle once startStream returns, or StopPending when a stop came first: an async
        // backend can hit a stop sequence or maxTokens on its own thread before the handle is stored.
        val backendHandle = AtomicReference<GenerationHandle?>(null)
        fun stopBackend() {
            val handle = backendHandle.compareAndExchange(null, StopPending)
            if (handle != null && handle !== StopPending) handle.cancel()
            // A session decodes on this thread and does not return until it ends: cancel it natively.
            managed?.requestStop()
        }

        val guard = object : GenStream {
            override fun onDelta(text: String) {
                if (done.load()) return
                val t = text.ifEmpty { return }
                acc.append(t)
                tokenCount++

                if (shouldStop(acc, stop)) {
                    if (done.compareAndSet(false, true)) {
                        stopBackend()
                        onComplete(trimAtStop(acc.toString(), stop))
                    }
                    return
                }

                if (tokenCount >= maxTokens) {
                    if (done.compareAndSet(false, true)) {
                        stopBackend()
                        onComplete(acc.toString())
                    }
                    return
                }

                onDelta(t)
            }

            override fun onComplete() {
                if (done.compareAndSet(false, true)) {
                    onComplete(acc.toString())
                }
            }

            override fun onError(message: String) {
                if (done.compareAndSet(false, true)) {
                    onError(message)
                }
            }
        }

        when {
            managed != null && backend == null && session == null && nativePrompt != null -> {
                val started = managed.stream(maxTokens, guard) { windowed ->
                    buildNativePrompt(system, contexts, if (windowed) windowedMessages else messages)
                }
                if (!started) LlamaBridge.generateStream(prompt, guard)
            }
            session != null -> session.stream(prompt, guard)
            backend != null -> {
                val handle = backend.startStream(prompt, guard)
                if (!backendHandle.compareAndSet(null, handle)) handle.cancel()
            }
            else -> LlamaBridge.generateStream(prompt, guard)
        }

        // Session and LlamaBridge generation return only once they finish, so there is nothing to stop.
        return GenerationHandle {
            done.store(true)
            stopBackend()
        }
    }

    private val StopPending = GenerationHandle {}

    private fun buildNativePrompt(
        system: String?,
        contexts: List<String>,
        messages: List<ChatMessage>,
    ): String? {
        val pairs = mutableListOf<Pair<String, String>>()

        if (!system.isNullOrBlank()) {
            pairs += "system" to system.trim()
        }

        val ragBlock = if (contexts.isNotEmpty()) {
            val joined = contexts.joinToString("\n\n—\n") { it.trim() }
            "Relevant context:\n$joined\n\n"
        } else ""

        messages.forEachIndexed { index, msg ->
            val role = when (msg.role) {
                ChatMessage.Role.System -> "system"
                ChatMessage.Role.User -> "user"
                ChatMessage.Role.Assistant -> "assistant"
            }
            val isLastUserMessage = msg.role == ChatMessage.Role.User && index == messages.lastIndex
            val content = if (isLastUserMessage && ragBlock.isNotBlank()) {
                "$ragBlock${msg.content.trim()}"
            } else {
                msg.content.trim()
            }
            pairs += role to content
        }

        return LlamaBridge.applyChatTemplate(pairs, addAssistantPrefix = true)
    }

    private fun windowHistory(
        messages: List<ChatMessage>,
        system: String?,
        contextTokens: Int,
        maxTokens: Int,
    ): List<ChatMessage> {
        val systemMessages = messages.filter { it.role == ChatMessage.Role.System }
        val dialogue = messages.filter { it.role != ChatMessage.Role.System }

        val systemChars = (system?.length ?: 0) + systemMessages.sumOf { it.content.length }
        val reservedTokens = maxTokens + (systemChars / 4) + 256
        val historyBudgetChars = (contextTokens - reservedTokens).coerceAtLeast(512) * 4

        if (dialogue.sumOf { it.content.length } <= historyBudgetChars) return messages

        val pinned = dialogue.take(2)
        val middle = dialogue.drop(2).dropLast(1)
        val last = dialogue.last()

        var budget = historyBudgetChars -
                pinned.sumOf { it.content.length } -
                last.content.length
        budget = budget.coerceAtLeast(0)

        val keptMiddle = mutableListOf<ChatMessage>()
        for (msg in middle.asReversed()) {
            if (budget <= 0) break
            keptMiddle.add(0, msg)
            budget -= msg.content.length
        }

        return systemMessages + pinned + keptMiddle + last
    }

    private fun shouldStop(sb: StringBuilder, stops: List<String>): Boolean {
        if (stops.isEmpty()) return false
        val s = sb.toString()
        val tail = s.takeLast(min(64, s.length))
        return stops.any { tail.endsWith(it) }
    }

    private fun trimAtStop(text: String, stops: List<String>): String {
        var out = text
        for (s in stops) {
            val idx = out.lastIndexOf(s)
            if (idx >= 0) {
                out = out.substring(0, idx)
                break
            }
        }
        return out
    }
}
