package com.llamatik.sdk.agent.runtime

import co.touchlab.kermit.Logger
import com.llamatik.core.platform.InferenceBackend
import com.llamatik.sdk.agent.audit.AgentAuditRepository
import com.llamatik.sdk.agent.capability.PlatformCapabilityProvider
import com.llamatik.sdk.agent.companion.CompanionProfile
import com.llamatik.sdk.agent.companion.CompanionProfiles
import com.llamatik.sdk.agent.confirmation.ConfirmationHandler
import com.llamatik.sdk.agent.confirmation.ConfirmationPolicy
import com.llamatik.sdk.agent.memory.AgentMemory
import com.llamatik.sdk.agent.permissions.PermissionDecision
import com.llamatik.sdk.agent.permissions.PermissionManager
import com.llamatik.sdk.agent.planner.PlannerRequest
import com.llamatik.sdk.agent.planner.PlannerResult
import com.llamatik.sdk.agent.registry.ActionRegistry
import com.llamatik.sdk.agent.registry.CapabilityRegistry
import com.llamatik.sdk.agent.registry.ToolRegistry
import com.llamatik.sdk.agent.registry.WorkflowRegistry
import com.llamatik.sdk.agent.web.LinkGrounding
import com.llamatik.sdk.agent.web.WebIntent
import com.llamatik.sdk.agent.web.WebSource
import com.llamatik.sdk.agent.web.WebSources
import com.llamatik.sdk.agent.web.WebToolIds
import com.llamatik.sdk.chat.ChatMessage
import com.llamatik.sdk.chat.ChatRunner
import com.llamatik.sdk.chat.Gemma3
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

sealed interface AgentRuntimeEvent {
    data object Planning : AgentRuntimeEvent
    data class PlanReady(val plan: ExecutionPlan) : AgentRuntimeEvent
    /** [detail] says what the step works on: the search query, or the site being read. Empty otherwise. */
    data class Executing(
        val stepId: String,
        val toolId: String,
        val displayName: String = toolId,
        val detail: String = "",
    ) : AgentRuntimeEvent
    data class StepCompleted(val result: ExecutionResult) : AgentRuntimeEvent
    data object GeneratingResponse : AgentRuntimeEvent
    data class ResponseDelta(val chunk: String) : AgentRuntimeEvent
    data class Completed(val response: String, val results: List<ExecutionResult>) : AgentRuntimeEvent
    /** The web pages an answer is based on, sent just before the answer completes. */
    data class Sources(val sources: List<WebSource>) : AgentRuntimeEvent
    /**
     * The model did not answer in the tool format, so its request was read out of free text. The action
     * still runs; the chat should tell the user the model does not reliably support tools.
     */
    data object ModelFormatWarning : AgentRuntimeEvent

    /**
     * Every web step failed or was declined, so there is nothing to answer from. The model is not asked:
     * a small model told "the search failed" tends to invent results. [message] is the reason in English;
     * [declined] means the user said no to web access.
     */
    data class WebLookupFailed(val message: String, val declined: Boolean) : AgentRuntimeEvent

    /** The answer has links that were not in the search results, the pages read or the conversation. */
    data object UnverifiedLinks : AgentRuntimeEvent
    data class Failed(val message: String) : AgentRuntimeEvent
    data class ConversationalResponse(val text: String) : AgentRuntimeEvent
}

class AgentRuntime private constructor(
    val toolRegistry: ToolRegistry,
    val actionRegistry: ActionRegistry,
    val capabilityRegistry: CapabilityRegistry,
    val workflowRegistry: WorkflowRegistry,
    val permissionManager: PermissionManager,
    val agentMemory: AgentMemory,
    val auditRepository: AgentAuditRepository,
    private val planner: AgentPlanner,
    private val executionEngine: AgentExecutionEngine,
    private val activeProfile: CompanionProfile,
    private val platformId: String,
    private val backend: InferenceBackend? = null,
) {
    @OptIn(ExperimentalTime::class)
    fun processMessage(
        userMessage: String,
        conversationHistory: List<ChatMessage>,
        sessionId: String,
    ): Flow<AgentRuntimeEvent> = channelFlow {
        val capabilities = capabilityRegistry.available()
        val permissionDecisions = mutableMapOf<String, PermissionDecision>()
        val memoryContext = agentMemory.buildContextBlock()

        val ctx = AgentContext(
            conversationHistory = conversationHistory,
            availableCapabilities = capabilities,
            permissionDecisions = permissionDecisions,
            companionProfile = activeProfile,
            persistentMemory = agentMemory,
            sessionId = sessionId,
            platformId = platformId,
        )

        Logger.d("AgentRuntime: processing message for session $sessionId")
        send(AgentRuntimeEvent.Planning)

        val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val currentDateTime = "${now.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}, ${now.date}"

        val plannerRequest = PlannerRequest(
            userMessage = userMessage,
            conversationHistory = ctx.conversationHistory,
            availableCapabilities = ctx.availableCapabilities,
            memoryContext = memoryContext,
            companionSystemPrompt = activeProfile.systemPrompt,
            currentDateTime = currentDateTime,
        )

        // A plain request to look something up on the internet is searched directly: small models otherwise
        // answer from memory, with product links they made up. The model only writes the query.
        val webSearchOn = toolRegistry.get(WebToolIds.SEARCH)?.availability?.isAvailable() == true
        val plannerResult = if (webSearchOn && WebIntent.isWebRequest(userMessage, conversationHistory)) {
            val query = planner.writeSearchQuery(userMessage, ctx.conversationHistory)
            Logger.d("AgentRuntime: web request, searching for \"$query\"")
            PlannerResult.Plan(
                ExecutionPlan(listOf(ExecutionStep(toolId = WebToolIds.SEARCH, arguments = mapOf("query" to query), stepId = "step_1"))),
            )
        } else {
            // Pass a non-suspending callback so conversational tokens stream in real-time.
            // trySend is non-suspending and safe to call from ChatRunner's sync onDelta callback.
            planner.plan(plannerRequest) { delta ->
                trySend(AgentRuntimeEvent.ResponseDelta(delta))
            }
        }

        var result: PlannerResult = plannerResult
        // Results of web tools, fed back so the model can answer from them.
        val observations = mutableListOf<String>()
        var rounds = 0
        var warnedAboutFormat = false
        var anyWebSuccess = false
        val searchResults = mutableListOf<WebSource>()
        val readPages = mutableListOf<WebSource>()

        while (true) {
            when (val current = result) {
                is PlannerResult.ConversationalResponse -> {
                    // Tokens were already delivered via ResponseDelta; signal completion.
                    WebSources.toShow(searchResults, readPages).takeIf { it.isNotEmpty() }
                        ?.let { send(AgentRuntimeEvent.Sources(it)) }
                    // Links the model wrote that nothing in front of it contained were made up.
                    val known = buildString {
                        append(userMessage)
                        conversationHistory.forEach { append(' ').append(it.content) }
                        observations.forEach { append(' ').append(it) }
                        (searchResults + readPages).forEach { append(' ').append(it.url) }
                    }
                    if (LinkGrounding.ungrounded(current.text, known).isNotEmpty()) {
                        send(AgentRuntimeEvent.UnverifiedLinks)
                    }
                    send(AgentRuntimeEvent.ConversationalResponse(current.text))
                    return@channelFlow
                }
                is PlannerResult.Failure -> {
                    send(AgentRuntimeEvent.Failed(current.message))
                    return@channelFlow
                }
                is PlannerResult.Plan -> {
                    if (rounds >= MAX_OBSERVATION_ROUNDS) {
                        // The model kept planning when it had to answer.
                        send(AgentRuntimeEvent.ConversationalResponse(NO_ANSWER_MESSAGE))
                        return@channelFlow
                    }
                    val plan = current.executionPlan
                    if (current.recoveredFromText && !warnedAboutFormat) {
                        warnedAboutFormat = true
                        send(AgentRuntimeEvent.ModelFormatWarning)
                    }
                    send(AgentRuntimeEvent.PlanReady(plan))
                    val executionResults = executePlan(plan, sessionId)

                    val observed = executionResults.filter { it.toolId in WebToolIds.all }
                    if (observed.isEmpty()) {
                        // Ask LLM to generate natural-language response
                        send(AgentRuntimeEvent.GeneratingResponse)
                        val finalResponse = generateFinalResponse(
                            userMessage = userMessage,
                            conversationHistory = ctx.conversationHistory,
                            executionResults = executionResults,
                            companionProfile = activeProfile,
                        )
                        send(AgentRuntimeEvent.Completed(finalResponse, executionResults))
                        return@channelFlow
                    }

                    if (observed.any { it.status == ExecutionStatus.SUCCEEDED }) anyWebSuccess = true
                    // A page that could not be read (a search engine, a local address) may be fixed by the model
                    // searching instead, so that gets another round. A search that failed, a refusal, or
                    // nothing found by the last round ends here.
                    val searchFailed = observed.any { it.toolId == WebToolIds.SEARCH && it.status != ExecutionStatus.SUCCEEDED }
                    val declined = observed.isNotEmpty() && observed.all { it.status == ExecutionStatus.DENIED }
                    val lastRound = rounds + 1 >= MAX_OBSERVATION_ROUNDS
                    if (!anyWebSuccess && (declined || searchFailed || lastRound)) {
                        // Nothing was found at all: say why instead of letting the model make something up.
                        val reason = observed.firstNotNullOfOrNull { it.errorMessage?.takeIf { m -> m.isNotBlank() } }
                            ?: "The web request did not work."
                        send(AgentRuntimeEvent.WebLookupFailed(reason, declined))
                        return@channelFlow
                    }

                    rounds++
                    observed.filter { it.status == ExecutionStatus.SUCCEEDED }.forEach { result ->
                        when (result.toolId) {
                            WebToolIds.SEARCH -> {
                                searchResults += WebSources.fromSearch(result.outputSummary)
                                // Pages opened by the search itself are the sources the answer rests on.
                                readPages += WebSources.fromPages(result.outputSummary)
                            }
                            WebToolIds.FETCH -> readPages += WebSources.fromFetch(result.outputSummary)
                        }
                    }
                    observations += observationText(plan, executionResults)
                    send(AgentRuntimeEvent.GeneratingResponse)
                    result = planner.plan(
                        plannerRequest.copy(
                            observations = observations.takeLast(MAX_OBSERVATIONS_KEPT).joinToString("\n\n---\n\n"),
                            // The last round must answer; earlier ones may still read one page.
                            allowTools = rounds < MAX_OBSERVATION_ROUNDS,
                        ),
                    ) { delta -> trySend(AgentRuntimeEvent.ResponseDelta(delta)) }
                }
            }
        }
    }

    private suspend fun ProducerScope<AgentRuntimeEvent>.executePlan(
        plan: ExecutionPlan,
        sessionId: String,
    ): List<ExecutionResult> {
        val executionResults = mutableListOf<ExecutionResult>()
        val stepOutputs = mutableMapOf<String, String>()

        for (step in plan.steps) {
            // Check dependency outputs
            val depsReady = step.dependsOn.all { dep -> stepOutputs[dep] != null }
            if (!depsReady) {
                Logger.w("AgentRuntime: step '${step.stepId}' skipped — missing dependency outputs")
                continue
            }

            val toolDisplayName = toolRegistry.get(step.toolId)?.displayName ?: step.toolId
            send(
                AgentRuntimeEvent.Executing(
                    stepId = step.stepId,
                    toolId = step.toolId,
                    displayName = toolDisplayName,
                    detail = WebSources.detail(step.toolId, step.arguments),
                ),
            )
            val result = executionEngine.execute(step, sessionId)
            executionResults += result
            if (result.status == ExecutionStatus.SUCCEEDED) {
                stepOutputs[step.stepId] = result.outputSummary
            }
            send(AgentRuntimeEvent.StepCompleted(result))
        }
        return executionResults
    }

    /** What the model is told about one round of tool results. Web text is capped to fit small contexts. */
    private fun observationText(plan: ExecutionPlan, results: List<ExecutionResult>): String {
        val stepsById = plan.steps.associateBy { it.stepId }
        return results.joinToString("\n\n") { result ->
            val args = stepsById[result.stepId]?.arguments.orEmpty()
                .entries.joinToString(", ") { (k, v) -> "$k=$v" }
            val header = "${result.toolId}($args)"
            when (result.status) {
                ExecutionStatus.SUCCEEDED -> "$header:\n${result.outputSummary.take(MAX_OBSERVATION_CHARS)}"
                ExecutionStatus.DENIED -> "$header: the user declined web access, so nothing was looked up."
                else -> "$header failed: ${result.errorMessage ?: result.status.name}"
            }
        }
    }

    private suspend fun generateFinalResponse(
        userMessage: String,
        conversationHistory: List<ChatMessage>,
        executionResults: List<ExecutionResult>,
        companionProfile: CompanionProfile,
    ): String {
        val succeeded = executionResults.filter { it.status == ExecutionStatus.SUCCEEDED }
        val failed = executionResults.filter { it.status != ExecutionStatus.SUCCEEDED }

        if (succeeded.isEmpty()) {
            val reason = failed.firstNotNullOfOrNull { it.errorMessage } ?: "unknown error"
            return "I wasn't able to complete that: $reason"
        }

        val resultLines = executionResults.joinToString("\n") { result ->
            val status = if (result.status == ExecutionStatus.SUCCEEDED) "OK" else "FAILED"
            "$status — ${result.toolId}: ${result.outputSummary.ifBlank { result.errorMessage ?: result.status.name }}"
        }

        val systemPrompt = """Reply in ONE short sentence confirming what was just done. No bullet points, no headers, no markdown.
Example: "Done! I've created a reminder for your medical appointment on Thursday."
Results:
$resultLines
User asked: "$userMessage"
One sentence:"""

        val acc = StringBuilder()
        ChatRunner.stream(
            system = systemPrompt,
            messages = conversationHistory.takeLast(2),
            template = Gemma3,
            maxTokens = 80,
            backend = backend,
            onDelta = { acc.append(it) },
            onComplete = {},
            onError = {},
        )

        return acc.toString().trim().ifBlank { "Done!" }
    }

    class Builder {
        private var toolRegistry = ToolRegistry()
        private var actionRegistry = ActionRegistry()
        private var capabilityRegistry = CapabilityRegistry()
        private var workflowRegistry = WorkflowRegistry()
        private var permissionManager: PermissionManager? = null
        private var agentMemory: AgentMemory? = null
        private var auditRepository: AgentAuditRepository? = null
        private var confirmationHandler: ConfirmationHandler = ConfirmationHandler { _ -> false }
        private var confirmationPolicy = ConfirmationPolicy()
        private var companionProfile: CompanionProfile = CompanionProfiles.Assistant
        private var platformId: String = "unknown"
        private var capabilityProvider: PlatformCapabilityProvider? = null
        private var backend: InferenceBackend? = null

        fun toolRegistry(registry: ToolRegistry) = apply { toolRegistry = registry }
        fun actionRegistry(registry: ActionRegistry) = apply { actionRegistry = registry }
        fun capabilityRegistry(registry: CapabilityRegistry) = apply { capabilityRegistry = registry }
        fun workflowRegistry(registry: WorkflowRegistry) = apply { workflowRegistry = registry }
        fun permissionManager(manager: PermissionManager) = apply { permissionManager = manager }
        fun agentMemory(memory: AgentMemory) = apply { agentMemory = memory }
        fun auditRepository(repo: AgentAuditRepository) = apply { auditRepository = repo }
        fun confirmationHandler(handler: ConfirmationHandler) = apply { confirmationHandler = handler }
        fun confirmationPolicy(policy: ConfirmationPolicy) = apply { confirmationPolicy = policy }
        fun companionProfile(profile: CompanionProfile) = apply { companionProfile = profile }
        fun platformId(id: String) = apply { platformId = id }
        fun capabilityProvider(provider: PlatformCapabilityProvider) = apply { capabilityProvider = provider }

        /** Test hook: generate with this backend instead of the loaded model. */
        internal fun backend(value: InferenceBackend?) = apply { backend = value }

        fun build(): AgentRuntime {
            val pm = permissionManager ?: throw IllegalStateException("PermissionManager is required")
            val memory = agentMemory ?: throw IllegalStateException("AgentMemory is required")
            val audit = auditRepository ?: throw IllegalStateException("AgentAuditRepository is required")

            capabilityProvider?.discoverCapabilities()?.forEach { capabilityRegistry.registerCapability(it) }

            val engine = AgentExecutionEngine(
                toolRegistry = toolRegistry,
                actionRegistry = actionRegistry,
                permissionManager = pm,
                confirmationPolicy = confirmationPolicy,
                confirmationHandler = confirmationHandler,
                auditRepository = audit,
                platformId = platformId,
            )
            val planner = AgentPlanner(toolRegistry, backend)

            return AgentRuntime(
                toolRegistry = toolRegistry,
                actionRegistry = actionRegistry,
                capabilityRegistry = capabilityRegistry,
                workflowRegistry = workflowRegistry,
                permissionManager = pm,
                agentMemory = memory,
                auditRepository = audit,
                planner = planner,
                executionEngine = engine,
                activeProfile = companionProfile,
                platformId = platformId,
                backend = backend,
            )
        }
    }

    private companion object {
        /** Rounds of "run web tools, read the results" before the model must answer. */
        const val MAX_OBSERVATION_ROUNDS = 2
        const val MAX_OBSERVATIONS_KEPT = 2
        const val MAX_OBSERVATION_CHARS = 6_000
        const val NO_ANSWER_MESSAGE = "I couldn't put together an answer from the results."
    }
}
