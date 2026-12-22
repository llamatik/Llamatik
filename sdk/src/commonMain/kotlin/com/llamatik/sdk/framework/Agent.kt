package com.llamatik.sdk.framework

import co.touchlab.kermit.Logger
import com.llamatik.core.platform.LlamaBridge
import com.llamatik.sdk.agent.AgentToolResult
import com.llamatik.sdk.agent.ToolCallParser
import com.llamatik.sdk.chat.ChatMessage
import com.llamatik.sdk.chat.ChatRunner
import com.llamatik.sdk.chat.ManagedChatSession
import com.llamatik.sdk.chat.asPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

class Agent internal constructor(val config: AgentConfig) {

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    val memory: Memory get() = config.memory

    private var managedChat: ManagedChatSession? = null

    private fun chatSession(): ManagedChatSession? {
        if (!config.reuseKvCache || config.backend != null) return null
        managedChat?.let { return it }
        val session = LlamaBridge.createSession(config.name) ?: return null
        return ManagedChatSession(session.asPort(), config.contextLength).also { managedChat = it }
    }

    /**
     * Releases the session that holds this agent's KV cache. Call it when you are done with an agent built with
     * `reuseKvCache()`, and before loading a different model. The agent can still be used afterwards.
     */
    fun close() {
        managedChat?.close()
        managedChat = null
    }

    fun stream(
        userMessage: String,
        ragContexts: List<String> = emptyList(),
        languageHint: String? = null,
    ): Flow<AgentStreamChunk> = callbackFlow {
        _events.tryEmit(AgentEvent.TurnStarted(userMessage))

        var workingMessage = userMessage
        val systemPrompt = buildSystemPrompt(languageHint)
        var roundsLeft = config.maxToolRounds
        var finalOutput = ""

        // Moves the user message from the pipeline into memory, once, so that it stays in the
        // prompt of every later round and precedes the replies in the history.
        fun storeUserMessage() {
            if (workingMessage.isNotBlank()) {
                config.memory.add(ChatMessage(ChatMessage.Role.User, workingMessage))
            }
            workingMessage = ""
        }

        fun currentMessages(): List<ChatMessage> {
            val msgs = config.pipeline.build(
                userMessage = workingMessage,
                memory = config.memory,
                ragContexts = ragContexts,
            )
            return if (msgs.firstOrNull()?.role == ChatMessage.Role.System) {
                msgs
            } else {
                listOf(ChatMessage(ChatMessage.Role.System, systemPrompt)) + msgs
            }
        }

        var keepGoing = true
        while (keepGoing && roundsLeft-- > 0) {
            val messages = currentMessages()
            _events.tryEmit(AgentEvent.Thinking)
            _events.tryEmit(AgentEvent.StreamStarted)

            // Completed with the error message, or null on success. Backends may return before they
            // finish (RemoteInferenceBackend streams from another coroutine), so wait for the callback.
            val finished = CompletableDeferred<String?>()
            // Pinged on every delta so the idle timeout below only fires when the backend goes silent.
            val activity = Channel<Unit>(Channel.CONFLATED)

            val generation = ChatRunner.stream(
                system = systemPrompt,
                messages = messages,
                template = config.template,
                maxTokens = config.maxTokens,
                contextTokens = config.contextLength,
                backend = config.backend,
                managed = chatSession(),
                onDelta = { chunk ->
                    activity.trySend(Unit)
                    if (chunk.isEmpty()) return@stream
                    trySend(AgentStreamChunk.Delta(chunk))
                    _events.tryEmit(AgentEvent.StreamDelta(chunk))
                },
                onComplete = { final ->
                    finalOutput = final
                    _events.tryEmit(AgentEvent.StreamCompleted(final))
                    finished.complete(null)
                },
                onError = { err ->
                    _events.tryEmit(AgentEvent.StreamError(err))
                    finished.complete(err)
                }
            )

            // A backend that returns without ever calling onComplete/onError would hang the turn
            // forever; give up once it has been silent for streamIdleTimeoutMs.
            val idleMs = config.streamIdleTimeoutMs
            val err = try {
                if (idleMs > 0) {
                    while (!finished.isCompleted) {
                        val signalled = withTimeoutOrNull(idleMs.milliseconds) {
                            select {
                                finished.onAwait { }
                                activity.onReceive { }
                            }
                        }
                        if (signalled == null) {
                            generation.cancel()
                            finished.complete("Inference backend stopped responding (no output for ${idleMs / 1000}s)")
                        }
                    }
                }
                finished.await()
            } catch (e: CancellationException) {
                // The collector went away mid-generation: stop the backend instead of letting it run on.
                generation.cancel()
                throw e
            }
            if (err != null) {
                trySend(AgentStreamChunk.Failure(err))
                _events.tryEmit(AgentEvent.TurnCompleted(finalOutput))
                keepGoing = false
                break
            }

            // Tool call detection
            val executor = config.executor
            val rawJson = ToolCallParser.extractFirstJsonBlock(finalOutput)
            val call = rawJson?.let { ToolCallParser.parse(it) }

            if (call != null && executor != null) {
                val inputSummary = call.input.toString().take(200)
                Logger.d("Agent [${config.name}] — tool call: ${call.toolId}")

                trySend(AgentStreamChunk.ToolCallStarted(call.toolId, inputSummary))
                _events.tryEmit(AgentEvent.ToolCallStarted(call.toolId, inputSummary))

                val result = runCatching { executor.execute(call) }.getOrElse {
                    AgentToolResult.Failure(it.message ?: "Unknown error")
                }

                _events.tryEmit(AgentEvent.ToolCallCompleted(call.toolId, result))

                val (summary, success) = when (result) {
                    is AgentToolResult.Success -> result.outputSummary to true
                    is AgentToolResult.Failure -> result.errorMessage to false
                    AgentToolResult.PermissionDenied -> "Permission denied" to false
                    AgentToolResult.Unsupported -> "Tool not supported" to false
                }

                trySend(AgentStreamChunk.ToolResult(call.toolId, summary, success))

                storeUserMessage()
                // Inject tool result back into memory and continue inference
                config.memory.add(ChatMessage(ChatMessage.Role.Assistant, finalOutput))
                config.memory.add(ChatMessage(ChatMessage.Role.User, "Tool '${call.toolId}' result: $summary"))
                _events.tryEmit(AgentEvent.MemoryUpdated(config.memory.size()))
            } else {
                // No tool call → final response
                storeUserMessage()
                config.memory.add(ChatMessage(ChatMessage.Role.Assistant, finalOutput))
                (config.memory as? SummaryMemory)?.maybeCompress()
                _events.tryEmit(AgentEvent.MemoryUpdated(config.memory.size()))
                keepGoing = false
            }
        }

        trySend(AgentStreamChunk.Done(finalOutput))
        _events.tryEmit(AgentEvent.TurnCompleted(finalOutput))
        close()

        awaitClose()
    }
        // Generation blocks this producer and the callbacks can only trySend, so the collector
        // cannot drain the channel until the turn ends. A bounded buffer would drop chunks.
        .buffer(Channel.UNLIMITED)

    suspend fun run(
        userMessage: String,
        ragContexts: List<String> = emptyList(),
        languageHint: String? = null,
    ): String {
        val sb = StringBuilder()
        stream(userMessage, ragContexts, languageHint).collect { chunk ->
            when (chunk) {
                is AgentStreamChunk.Delta -> sb.append(chunk.text)
                is AgentStreamChunk.Done -> return@collect
                else -> Unit
            }
        }
        return sb.toString().trim().ifEmpty { "No response generated." }
    }

    fun reset() {
        config.memory.clear()
        managedChat?.reset()
    }

    private fun buildSystemPrompt(languageHint: String?): String {
        val base = config.systemPrompt.trim()
        val toolBlock = buildToolBlock()
        val langSuffix = if (languageHint != null) "\nYou MUST reply exclusively in $languageHint." else ""
        return buildString {
            append(base)
            if (toolBlock.isNotBlank()) {
                append("\n\n")
                append(toolBlock)
            }
            append(langSuffix)
        }
    }

    private fun buildToolBlock(): String {
        val tools = config.toolRegistry.supported()
        if (tools.isEmpty()) return ""
        return buildString {
            appendLine("You have access to the following tools. When you want to use a tool, output a JSON object in this exact format and nothing else:")
            appendLine("""{"tool": "<tool_id>", "input": {<parameters>}}""")
            appendLine()
            appendLine("Available tools:")
            for (tool in tools) {
                appendLine("- ${tool.id}: ${tool.description}")
            }
        }.trim()
    }
}
