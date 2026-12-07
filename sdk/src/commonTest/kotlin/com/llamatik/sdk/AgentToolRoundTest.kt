package com.llamatik.sdk

import com.llamatik.core.platform.GenStream
import com.llamatik.core.platform.InferenceBackend
import com.llamatik.sdk.agent.AgentActionLogRepository
import com.llamatik.sdk.agent.AgentExecutor
import com.llamatik.sdk.agent.AgentTool
import com.llamatik.sdk.agent.AgentToolResult
import com.llamatik.sdk.agent.ToolPermission
import com.llamatik.sdk.agent.ToolPermissionRepository
import com.llamatik.sdk.agent.ToolRegistry
import com.llamatik.sdk.chat.ChatMessage
import com.llamatik.sdk.chat.Plain
import com.llamatik.sdk.entitlement.EntitlementRepository
import com.llamatik.sdk.framework.Agent
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentToolRoundTest {

    /** Answers each round with the next scripted reply and records the prompts it receives. */
    private class ScriptedBackend(private val replies: List<String>) : InferenceBackend {
        val prompts = mutableListOf<String>()

        override fun generateStream(prompt: String, stream: GenStream) {
            prompts += prompt
            // Past the script, answer plainly so an extra round fails the round-count assertion.
            stream.onDelta(replies.getOrElse(prompts.lastIndex) { "unexpected round" })
            stream.onComplete()
        }
    }

    private class NoteTool : AgentTool {
        override val id = "note"
        override val displayName = "Note"
        override val description = "Saves a note."
        override val schema = JsonObject(emptyMap())
        override fun isSupported() = true
        override suspend fun execute(input: JsonObject) = AgentToolResult.Success("saved")
    }

    private object AllowAll : EntitlementRepository {
        override val isPremium: Flow<Boolean> = flowOf(true)
        override suspend fun canUseCompanionMode() = true
        override suspend fun canImportCustomModels() = true
        override suspend fun canUseAgentTools() = true
        override suspend fun refreshEntitlements() = Unit
    }

    private val question = "Save a note that says milk."
    private val toolCall = """{"tool": "note", "input": {"text": "milk"}}"""
    private val answer = "The note is saved."

    private fun agentWith(backend: InferenceBackend): Agent {
        val tool = NoteTool()
        val registry = ToolRegistry().apply { register(tool) }
        val settings = MapSettings()
        val permissions = ToolPermissionRepository(settings).apply {
            setAgentEnabled(true)
            setPermission(ToolPermission(toolId = tool.id, granted = true, requiresConfirmation = false))
        }
        val executor = AgentExecutor(
            toolRegistry = registry,
            permissionRepository = permissions,
            logRepository = AgentActionLogRepository(settings),
            entitlementRepository = AllowAll,
            requestConfirmation = { _, _ -> true },
        )
        return Agent {
            template(Plain)
            tools(registry)
            executor(executor)
            backend(backend)
        }
    }

    @Test
    fun roundAfterAToolCallStillContainsTheUserMessage() = runTest {
        val backend = ScriptedBackend(listOf(toolCall, answer))

        agentWith(backend).run(question)

        assertEquals(2, backend.prompts.size)
        assertTrue(question in backend.prompts[1], "second prompt lost the question:\n${backend.prompts[1]}")
    }

    @Test
    fun memoryKeepsTheTurnInOrder() = runTest {
        val agent = agentWith(ScriptedBackend(listOf(toolCall, answer)))

        agent.run(question)

        assertEquals(
            listOf(
                ChatMessage.Role.User to question,
                ChatMessage.Role.Assistant to toolCall,
                ChatMessage.Role.User to "Tool 'note' result: saved",
                ChatMessage.Role.Assistant to answer,
            ),
            agent.memory.messages().map { it.role to it.content },
        )
    }
}
