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
import com.llamatik.sdk.agent.web.WebAccessDecision
import com.llamatik.sdk.agent.web.WebSearchSettings
import com.llamatik.sdk.agent.web.registerWebTools
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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

    @Test
    fun `a plan cut off by the token limit is not shown as JSON`() {
        val truncated = """{"steps": [{"tool": "search", "arguments": {"query": "coffee machines"}}, {"tool": "scrape", "arguments": {"url": "https://www.goo"""
        val text = assertIs<PlannerResult.ConversationalResponse>(planner.parsePlan(truncated)).text
        assertFalse(text.contains("steps"), text)
        assertTrue(text.contains("couldn't work out"), text)
    }

    @Test
    fun `an invented plan says where web search can be turned on when it is off`() {
        val registry = ToolRegistry().apply {
            registerTool(tool)
            registerWebTools(WebSearchSettings(MapSettings()), { WebAccessDecision.DENY }, HttpClient(MockEngine { respond("") }))
        }
        val text = assertIs<PlannerResult.ConversationalResponse>(
            AgentPlanner(registry).parsePlan("""{"steps": [{"tool": "search", "arguments": {"query": "x"}}]}"""),
        ).text
        assertTrue(text.contains("Settings"), text)
        // The same hint on a plan that could not be read at all.
        val cut = AgentPlanner(registry).parsePlan("""{"steps": [{"tool": "sea""")
        assertTrue(assertIs<PlannerResult.ConversationalResponse>(cut).text.contains("Settings"))
    }

    @Test
    fun `a plan read out of text is marked as recovered, a JSON plan is not`() {
        val registry = ToolRegistry().apply {
            registerWebTools(WebSearchSettings(MapSettings()).also { it.enabled = true }, { WebAccessDecision.DENY }, HttpClient(MockEngine { respond("") }))
        }
        val planner = AgentPlanner(registry)
        val fromText = assertIs<PlannerResult.Plan>(planner.parsePlan("""web.search {query: "coffee"}"""))
        assertTrue(fromText.recoveredFromText)
        val fromJson = assertIs<PlannerResult.Plan>(
            planner.parsePlan("""{"steps": [{"tool": "web.search", "arguments": {"query": "coffee"}}]}"""),
        )
        assertFalse(fromJson.recoveredFromText)
    }

    @Test
    fun `an unreadable plan suggests a larger model`() {
        val text = assertIs<PlannerResult.ConversationalResponse>(planner.parsePlan("""{"steps": "none"}""")).text
        assertTrue(text.contains("larger model"), text)
    }

    private val webPlanner = AgentPlanner(
        ToolRegistry().apply {
            registerWebTools(
                WebSearchSettings(MapSettings()).also { it.enabled = true },
                { WebAccessDecision.DENY },
                HttpClient(MockEngine { respond("") }),
            )
        },
    )

    // Exactly what Gemma 3 1B returned: a good plan, then a broken copy of it as a badly quoted string.
    private val plusBrokenCopy = """{
  "steps": [
    {
      "tool": "web.search",
      "arguments": {
        "query": "cheapest coffee machines"
      },
      "stepId": "step_1",
      "dependsOn": [],
      "confidence": 0.9,
      "requiresConfirmation": false,
      "reasoningSummary": "Search for coffee machines to find the cheapest options.",
      "estimatedRisk": "LOW"
    }
  ],
  "json": "{"steps": [{"tool": "web.search", "arguments": {"query": "cheapest coffee machines"}}, {"stepId": "step_1", "dependsOn": []}]}
]
}"""

    @Test
    fun `a good plan followed by broken extra text is still run`() {
        val plan = assertIs<PlannerResult.Plan>(webPlanner.parsePlan(plusBrokenCopy))
        val step = plan.executionPlan.steps.single()
        assertEquals("web.search", step.toolId)
        assertEquals("cheapest coffee machines", step.arguments["query"])
        // The model did not produce valid JSON, so the user is warned about it.
        assertTrue(plan.recoveredFromText)
    }

    @Test
    fun `brackets inside strings do not end the steps array early`() {
        val raw = """{"steps": [{"tool": "web.search", "arguments": {"query": "a ] b [ c"}}], "extra": }"""
        val plan = assertIs<PlannerResult.Plan>(webPlanner.parsePlan(raw))
        assertEquals("a ] b [ c", plan.executionPlan.steps.single().arguments["query"])
    }

    @Test
    fun `a steps array that never closes is not run half way`() {
        val raw = """{"steps": [{"tool": "web.search", "arguments": {"query": "coffee"}}, {"tool": "web.fetch", "arguments": {"url": "https://exa"""
        val text = assertIs<PlannerResult.ConversationalResponse>(webPlanner.parsePlan(raw)).text
        assertFalse(text.contains("steps"), text)
        assertTrue(text.contains("couldn't work out"), text)
    }

    @Test
    fun `a salvaged plan for a tool that does not exist is explained`() {
        val raw = """{"steps": [{"tool": "scrape", "arguments": {"url": "x"}}], "json": "{"oops"}"""
        val text = assertIs<PlannerResult.ConversationalResponse>(webPlanner.parsePlan(raw)).text
        assertTrue(text.contains("can't do that on this device"), text)
    }
}
