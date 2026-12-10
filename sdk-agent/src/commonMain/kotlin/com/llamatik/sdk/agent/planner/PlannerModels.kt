package com.llamatik.sdk.agent.planner

import com.llamatik.sdk.agent.capability.Capability
import com.llamatik.sdk.agent.runtime.ExecutionPlan
import com.llamatik.sdk.chat.ChatMessage

data class PlannerRequest(
    val userMessage: String,
    val conversationHistory: List<ChatMessage>,
    val availableCapabilities: Set<Capability>,
    val memoryContext: String,
    val companionSystemPrompt: String,
    val currentDateTime: String = "",
    /**
     * Output of web tools already run for this message. It is untrusted text from the internet: the
     * planner presents it to the model as data and asks for an answer based on it.
     */
    val observations: String = "",
    /** False on the last round: the model must answer in plain text and cannot plan more steps. */
    val allowTools: Boolean = true,
)

sealed interface PlannerResult {
    /**
     * [recoveredFromText] is true when the model did not answer in the JSON plan format and the plan was
     * read out of its text instead. The plan is still run, but the user is told the model is unreliable.
     */
    data class Plan(val executionPlan: ExecutionPlan, val recoveredFromText: Boolean = false) : PlannerResult
    data class ConversationalResponse(val text: String) : PlannerResult
    data class Failure(val message: String) : PlannerResult
}
