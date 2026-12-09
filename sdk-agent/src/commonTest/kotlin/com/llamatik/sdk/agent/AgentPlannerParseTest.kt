package com.llamatik.sdk.agent

import com.llamatik.sdk.agent.planner.PlannerResult
import com.llamatik.sdk.agent.registry.ToolRegistry
import com.llamatik.sdk.agent.runtime.AgentPlanner
import com.llamatik.sdk.agent.tools.SupportedPlatform
import com.llamatik.sdk.agent.tools.ToolAvailability
import com.llamatik.sdk.agent.tools.ToolCategory
import com.llamatik.sdk.agent.tools.ToolDefinition
import com.llamatik.sdk.agent.tools.ToolMetadata
import com.llamatik.sdk.agent.tools.ToolResult
import com.llamatik.sdk.agent.tools.ToolSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AgentPlannerParseTest {

    private val tool = object : ToolDefinition {
        override val id = "calendar.create_event"
        override val displayName = "Calendar"
        override val description = "Create an event"
        override val schema = ToolSchema(emptyList())
        override val metadata = ToolMetadata(ToolCategory.UTILITIES, emptySet(), setOf(SupportedPlatform.ALL))
        override val availability = ToolAvailability.Available
        override val requiredPermissions = emptySet<String>()
        override suspend fun execute(arguments: Map<String, String>): ToolResult = ToolResult.Success("ok")
    }

    private val planner = AgentPlanner(ToolRegistry().apply { registerTool(tool) })

    private val plan = """{"steps": [{"tool": "calendar.create_event", "arguments": {"title": "Call dad"}, "stepId": "step_1", "dependsOn": []}]}"""

    @Test
    fun `a bare plan is a plan`() {
        assertIs<PlannerResult.Plan>(planner.parsePlan(plan))
    }

    @Test
    fun `a plan wrapped in a code fence is still a plan`() {
        assertIs<PlannerResult.Plan>(planner.parsePlan("```json\n$plan\n```"))
    }

    @Test
    fun `a plan after prose is conversation without the plan`() {
        val result = planner.parsePlan("Okay, done.\n```json\n$plan\n```")
        assertEquals("Okay, done.", assertIs<PlannerResult.ConversationalResponse>(result).text)
    }

    @Test
    fun `plain text stays conversation`() {
        assertEquals("Hello!", assertIs<PlannerResult.ConversationalResponse>(planner.parsePlan("Hello!")).text)
    }
}
