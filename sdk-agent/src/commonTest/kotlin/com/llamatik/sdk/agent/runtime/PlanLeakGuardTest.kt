package com.llamatik.sdk.agent.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlanLeakGuardTest {

    private val leaked = "Okay, here's a short story:\n\n```json\n{\n  \"steps\": [\n    {\"tool\": \"browser.open_url\", \"arguments\": {\"url\": \"x\"}}\n  ]\n}\n```"

    @Test
    fun `text before a plan is shown and the plan is held back`() {
        val safe = PlanLeakGuard.safeEnd(leaked, 0)
        assertTrue(safe.planDetected)
        assertEquals("Okay, here's a short story:\n\n", leaked.substring(0, safe.end))
    }

    @Test
    fun `a fence still being typed is not shown`() {
        val text = "Sure.\n``"
        assertEquals("Sure.\n", text.substring(0, PlanLeakGuard.safeEnd(text, 0).end))
    }

    @Test
    fun `an unclassified brace is held then released as text`() {
        val short = "Code:\n{\n  foo"
        val held = PlanLeakGuard.safeEnd(short, 0)
        assertFalse(held.planDetected)
        assertEquals("Code:\n", short.substring(0, held.end))

        val long = short + "x".repeat(300)
        assertEquals(long.length, PlanLeakGuard.safeEnd(long, 0).end)
    }

    @Test
    fun `plain text and code blocks pass through`() {
        val text = "Here is code:\n```kotlin\nfun a() { }\n```\nDone."
        assertEquals(text.length, PlanLeakGuard.safeEnd(text, 0).end)
        assertEquals(text, PlanLeakGuard.stripEmbeddedPlan(text))
    }

    @Test
    fun `stripping removes the plan and its fence`() {
        assertEquals("Okay, here's a short story:", PlanLeakGuard.stripEmbeddedPlan(leaked))
    }

    @Test
    fun `stripping handles a plan cut off by the token limit`() {
        val truncated = leaked.substringBefore("\"url\"")
        assertEquals("Okay, here's a short story:", PlanLeakGuard.stripEmbeddedPlan(truncated))
    }

    @Test
    fun `text after the plan is kept`() {
        assertEquals("Intro\n\nOutro", PlanLeakGuard.stripEmbeddedPlan("Intro\n```json\n{\"steps\": []}\n```\nOutro"))
    }
}
