package com.llamatik.sdk.agent.runtime

import com.llamatik.sdk.agent.registry.ToolRegistry
import com.llamatik.sdk.agent.tools.ToolDefinition

/**
 * Small models often skip the JSON plan and write the call as text, e.g. `WEB.SEARCH {query: "coffee"}`,
 * `web.search("coffee")` or `web_search: coffee`. When the whole reply is such a call to a tool that
 * exists, it is run as a one-step plan instead of being shown as the answer.
 */
internal object ToolCallText {

    /** What the start of a reply says about the reply. */
    enum class Start {
        /** Starts like a plan or a tool call: do not stream it to the user. */
        PLAN,

        /** Ordinary text: stream it. */
        TEXT,

        /** Could still become a tool name; wait for more characters. */
        UNDECIDED,
    }

    private const val MAX_CALL_LENGTH = 500
    private val namePart = Regex("""^([A-Za-z][A-Za-z0-9._]*)""")
    private val pair = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*[:=]\s*(?:"([^"]*)"|'([^']*)'|“([^”]*)”|([^\s,}\)]+))""")

    fun classify(replyStart: String, registry: ToolRegistry): Start {
        val trimmed = replyStart.trimStart()
        if (trimmed.startsWith("{")) return Start.PLAN
        val name = namePart.find(trimmed)?.groupValues?.get(1) ?: return Start.TEXT
        val wanted = normalise(name)
        val ids = registry.allTools().map { normalise(it.id) }
        val terminated = trimmed.length > name.length
        return when {
            terminated && wanted in ids -> Start.PLAN
            terminated -> Start.TEXT
            ids.any { it.startsWith(wanted) } -> Start.UNDECIDED
            else -> Start.TEXT
        }
    }

    /**
     * The plan for a reply that contains a call to a known tool, or null when it does not.
     *
     * A call as the very first thing is accepted for any tool, in several spellings. A call after other
     * text (the model narrating "I will search…") is accepted only for tools [allowAfterText] approves,
     * and only in the explicit forms `tool {…}`, `tool(…)` and `tool: …`; for anything else the text
     * before it makes the reply a conversation.
     */
    fun toPlan(
        reply: String,
        registry: ToolRegistry,
        allowAfterText: (ToolDefinition) -> Boolean = { false },
    ): ExecutionPlan? {
        val text = reply.trim()
        if (text.isEmpty()) return null
        var offset = 0
        var first = true
        for (line in text.lines()) {
            val candidate = line.trim().trim('`').trim()
            if (candidate.isNotEmpty()) {
                val name = namePart.find(candidate)?.groupValues?.get(1)
                val tool = name?.let { n -> registry.allTools().firstOrNull { normalise(it.id) == normalise(n) } }
                if (tool != null && name != null) {
                    val explicit = candidate.removePrefix(name).trimStart().firstOrNull()?.let { it in "({:" } == true
                    if ((first || explicit && allowAfterText(tool))) {
                        val call = text.substring(offset).trim().trim('`').trim()
                        return parseCall(call, name, tool)
                    }
                }
                first = false
            }
            offset += line.length + 1
        }
        return null
    }

    private fun parseCall(body: String, name: String, tool: ToolDefinition): ExecutionPlan? {
        if (body.length > MAX_CALL_LENGTH) return null
        val rest = body.removePrefix(name).trim().trimStart('(', '{', ':', '=').trim().trimEnd(')', '}', ';').trim()
        val parameters = tool.schema.parameters
        val known = parameters.map { it.name }.toSet()

        val arguments = linkedMapOf<String, String>()
        pair.findAll(rest).forEach { match ->
            val key = match.groupValues[1]
            val value = match.groupValues.drop(2).first { it.isNotEmpty() }
            // A model may write q: or text: for the one parameter the tool has.
            val target = if (key in known) key else parameters.singleOrNull()?.name
            if (target != null && target !in arguments) arguments[target] = value
        }
        if (arguments.isEmpty() && rest.isNotEmpty() && parameters.size == 1) {
            // web.search coffee machines
            arguments[parameters.single().name] = rest.trim('"', '\'', '“', '”')
        }
        val missing = parameters.filter { it.required && arguments[it.name].isNullOrBlank() }
        if (missing.isNotEmpty()) return null
        return ExecutionPlan(listOf(ExecutionStep(toolId = tool.id, arguments = arguments, stepId = "step_1")))
    }

    internal fun normalise(id: String) = id.lowercase().filter { it.isLetterOrDigit() }
}
