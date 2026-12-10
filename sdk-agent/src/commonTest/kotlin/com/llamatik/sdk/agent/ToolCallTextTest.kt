package com.llamatik.sdk.agent

import com.llamatik.sdk.agent.registry.ToolRegistry
import com.llamatik.sdk.agent.runtime.ToolCallText
import com.llamatik.sdk.agent.tools.SupportedPlatform
import com.llamatik.sdk.agent.tools.ToolAvailability
import com.llamatik.sdk.agent.tools.ToolCapability
import com.llamatik.sdk.agent.tools.ToolCategory
import com.llamatik.sdk.agent.tools.ToolDefinition
import com.llamatik.sdk.agent.tools.ToolMetadata
import com.llamatik.sdk.agent.tools.ToolParameter
import com.llamatik.sdk.agent.tools.ToolResult
import com.llamatik.sdk.agent.tools.ToolSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ToolCallTextTest {

    private fun tool(toolId: String, vararg params: ToolParameter) = object : ToolDefinition {
        override val id = toolId
        override val displayName = toolId
        override val description = "test"
        override val schema = ToolSchema(params.toList())
        override val metadata = ToolMetadata(ToolCategory.NETWORK, setOf(ToolCapability.NETWORK_READ), setOf(SupportedPlatform.ALL))
        override val availability = ToolAvailability.Available
        override val requiredPermissions = emptySet<String>()
        override suspend fun execute(arguments: Map<String, String>): ToolResult = ToolResult.Success("ok")
    }

    private val registry = ToolRegistry().apply {
        registerTool(tool("web.search", ToolParameter("query", "string", "q")))
        registerTool(tool("web.fetch", ToolParameter("url", "string", "u")))
        registerTool(tool("calendar.create_event", ToolParameter("title", "string", "t"), ToolParameter("date", "string", "d")))
    }

    private fun plan(text: String) = ToolCallText.toPlan(text, registry)?.steps?.single()

    @Test
    fun `the call from the screenshot becomes a plan`() {
        val step = plan("""WEB.SEARCH {query: "cheapest coffee machines near me"}""")
        assertNotNull(step)
        assertEquals("web.search", step.toolId)
        assertEquals(mapOf("query" to "cheapest coffee machines near me"), step.arguments)
    }

    @Test
    fun `other ways of writing the same call`() {
        assertEquals("coffee", plan("""web.search("coffee")""")?.arguments?.get("query"))
        assertEquals("coffee machines", plan("web_search: coffee machines")?.arguments?.get("query"))
        assertEquals("coffee", plan("web.search {q: 'coffee'}")?.arguments?.get("query"))
        assertEquals("coffee", plan("`web.search(query=\"coffee\")`")?.arguments?.get("query"))
        assertEquals("https://example.com/a", plan("web.fetch url=https://example.com/a")?.arguments?.get("url"))
    }

    @Test
    fun `a call missing a required argument is not a plan`() {
        assertNull(plan("web.search"))
        assertNull(plan("calendar.create_event {title: \"Call dad\"}"))
        assertEquals("2026-12-10", plan("calendar.create_event {title: \"Call dad\", date: \"2026-12-10\"}")?.arguments?.get("date"))
    }

    @Test
    fun `ordinary text and unknown tools are not calls`() {
        assertNull(plan("Here are some coffee machines: web search results say..."))
        assertNull(plan("browser.search {query: \"x\"}"))
        assertNull(plan("Sure! web.search {query: \"x\"}"))
        assertNull(plan("web.search " + "x".repeat(600)))
    }

    @Test
    fun `the start of a reply decides whether it is streamed`() {
        fun start(s: String) = ToolCallText.classify(s, registry)
        assertEquals(ToolCallText.Start.PLAN, start("{\"steps\""))
        assertEquals(ToolCallText.Start.PLAN, start("WEB.SEARCH {query"))
        assertEquals(ToolCallText.Start.UNDECIDED, start("WEB"))
        assertEquals(ToolCallText.Start.UNDECIDED, start("web.sea"))
        assertEquals(ToolCallText.Start.UNDECIDED, start("Calendar"))
        assertEquals(ToolCallText.Start.TEXT, start("Web is a big place"))
        assertEquals(ToolCallText.Start.TEXT, start("Calendar events are useful"))
        assertEquals(ToolCallText.Start.TEXT, start("Sure, here you go"))
        assertEquals(ToolCallText.Start.TEXT, start("¿Qué buscas?"))
    }

    private val afterText = "I will perform a web.search query to find the cheapest coffee machines.\nweb.search {query: \"cheapest coffee machines near me\" }"

    @Test
    fun `a call after a narrating sentence is run for read-only tools`() {
        val web = { t: com.llamatik.sdk.agent.tools.ToolDefinition -> t.id.startsWith("web.") }
        val step = ToolCallText.toPlan(afterText, registry, web)?.steps?.single()
        assertNotNull(step)
        assertEquals("web.search", step.toolId)
        assertEquals("cheapest coffee machines near me", step.arguments["query"])
    }

    @Test
    fun `a call after other text is not run for tools that change things`() {
        val web = { t: com.llamatik.sdk.agent.tools.ToolDefinition -> t.id.startsWith("web.") }
        val calendar = "Sure, I will add it.\ncalendar.create_event {title: \"Call dad\", date: \"2026-12-10\"}"
        assertNull(ToolCallText.toPlan(calendar, registry, web))
        // Without approval even a read-only tool is just conversation.
        assertNull(ToolCallText.toPlan(afterText, registry))
        // Prose that merely mentions a tool name is not a call.
        assertNull(ToolCallText.toPlan("I will use web.search to look this up for you.", registry, web))
    }

    @Test
    fun `the streaming guard holds a call line back and lets the sentence before it through`() {
        val ids = setOf("websearch", "webfetch")
        val safe = com.llamatik.sdk.agent.runtime.PlanLeakGuard.safeEnd(afterText, 0, ids)
        assertEquals("I will perform a web.search query to find the cheapest coffee machines.\n", afterText.substring(0, safe.end))
        assertEquals(true, safe.planDetected)

        // A line that might still become a tool name waits; one that diverges is released.
        val partial = com.llamatik.sdk.agent.runtime.PlanLeakGuard.safeEnd("Here you go.\nweb.sea", 0, ids)
        assertEquals("Here you go.\n".length, partial.end)
        assertEquals(false, partial.planDetected)
        val prose = "Here you go.\nweb is a big place"
        assertEquals(prose.length, com.llamatik.sdk.agent.runtime.PlanLeakGuard.safeEnd(prose, 0, ids).end)
        val mention = "I will use web.search to look this up."
        assertEquals(mention.length, com.llamatik.sdk.agent.runtime.PlanLeakGuard.safeEnd(mention, 0, ids).end)
    }
}
