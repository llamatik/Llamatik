package com.llamatik.app.feature.agent.tools

import com.llamatik.app.feature.agent.AgentTool
import com.llamatik.core.provenance.GeneratedContentExporter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// Handles safe system-level interactions: copy to clipboard, open URL, share text.
// Platform implementations provide the actual capability.
expect class SystemInteractionTool() : AgentTool {
    override val id: String
    override val displayName: String
    override val description: String
    override val schema: kotlinx.serialization.json.JsonObject
    override fun isSupported(): Boolean
    override suspend fun execute(input: kotlinx.serialization.json.JsonObject): com.llamatik.app.feature.agent.AgentToolResult
}

val systemInteractionSchema: JsonObject = buildJsonObject {
    put("type", "object")
    put("description", "Perform a safe system interaction (copy, open URL, share)")
}

internal fun systemInteractionExtractAction(input: JsonObject): String? =
    input["action"]?.jsonPrimitive?.content

/** Text the agent copies or shares was written by a model: it leaves the app with a disclosure line. */
internal fun systemInteractionExtractText(input: JsonObject): String? =
    input["text"]?.jsonPrimitive?.content?.let(GeneratedContentExporter::markTextForSharing)

internal fun systemInteractionExtractUrl(input: JsonObject): String? =
    input["url"]?.jsonPrimitive?.content
