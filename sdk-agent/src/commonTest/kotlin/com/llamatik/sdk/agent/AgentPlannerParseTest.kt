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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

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

    @Test
    fun `a tool this device does not have is explained, not reported as an AI failure`() {
        val result = planner.parsePlan("""{"steps": [{"tool": "add_to_calendar", "arguments": {}, "stepId": "s1", "dependsOn": []}]}""")
        val text = assertIs<PlannerResult.ConversationalResponse>(result).text
        assertTrue(text.contains("Calendar"), text)
    }

    @Test
    fun `non-string arguments are turned into text instead of breaking the plan`() {
        val result = planner.parsePlan(
            """{"steps": [{"tool": "calendar.create_event", "arguments": {"title": "Call dad", "duration_minutes": 30, "tags": ["a", "b"]}, "stepId": "s1"}]}""",
        )
        val step = assertIs<PlannerResult.Plan>(result).executionPlan.steps.single()
        assertEquals("30", step.arguments["duration_minutes"])
        assertEquals("""["a","b"]""", step.arguments["tags"])
    }

    @Test
    fun `an invented plan with list arguments is explained and never shown as JSON`() {
        val result = planner.parsePlan(
            """{"steps": [{"tool": "browser.list_items", "arguments": {"items": ["a", "b"]}}], "confidence": 0.9}""",
        )
        val text = assertIs<PlannerResult.ConversationalResponse>(result).text
        assertTrue(text.contains("Calendar"), text)
        assertFalse(text.contains("steps"), text)
    }

    @Test
    fun `an unreadable plan is not shown as JSON`() {
        val text = assertIs<PlannerResult.ConversationalResponse>(
            planner.parsePlan("""{"steps": "none"}"""),
        ).text
        assertFalse(text.contains("steps"), text)
    }

    @Test
    fun `json that is not a plan is still shown`() {
        val json = """{"name": "Llamatik", "version": 2}"""
        assertEquals(json, assertIs<PlannerResult.ConversationalResponse>(planner.parsePlan(json)).text)
    }
}
