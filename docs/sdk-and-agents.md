# Llamatik SDK, Assistant facade and Agent Framework

Reference for `com.llamatik:sdk` and `com.llamatik:sdk-agent`: chat, model management, RAG, the `Agent { }` DSL and the agent runtime.

[← Back to the README](../README.md)

## SDK Module (`com.llamatik:sdk`)

All business logic has been extracted from the application layer into a new `:sdk` module with zero UI or Compose dependencies — making it directly publishable and usable in any Kotlin Multiplatform project.

- **Chat & Prompts** — `ChatMessage`, `PromptTemplate` (Plain/Gemma3/Llama3Instruct/QwenChat), `PromptRenderer`, `ChatRunner`, `ChatHistoryRepository`
- **Model Management** — `LlamaModel`, `ModelSource`, `GenerateSettings`, `ModelsRepository`, `GetModelsUseCase`, `ImportModelUseCase`
- **Download Orchestration** — `ModelDownloadOrchestrator`, `DownloadEvent`
- **RAG / Vector Store** — `VectorStoreItem`, `PersistedRagStore`, `retrieveContext()`, `cosineD()`, `mmr()`
- **HTTP Client** — `LlamatikHttpClient`
- **Entitlement** — `EntitlementRepository` interface

## Assistant Facade

A new `Assistant` class (`com.llamatik.sdk.assistant`) owns all inference orchestration — chat, RAG, image generation, VLM, STT, model download, and session persistence — in a single, injectable facade.

## Agent Framework (`com.llamatik.sdk.framework`)

A complete Kotlin DSL for building agentic AI applications:

- **`Agent { }` DSL** — declarative agent creation with name, system prompt, temperature, memory, and tools
- **Memory** — `ConversationMemory`, `SlidingWindowMemory(windowSize)`, `PersistentMemory`, `SummaryMemory`
- **KV cache reuse** — `reuseKvCache()` keeps the cache between rounds and turns and evicts the oldest turns when the context fills up (opt in; `Assistant` has it on by default)
- **Tool Support** — built-in tools (Calculator, DateTime, UUID, Random) + custom tool registration
- **Streaming** — `agent.stream()` returns a `Flow<AgentStreamChunk>` for token-by-token output
- **Workflows** — sequential `Step` execution with `WorkflowContext`, approval gates, and `continueOnError()`
- **Observable Events** — `agent.events: SharedFlow<AgentEvent>` for turn lifecycle hooks

```kotlin
val agent = Agent {
    name("Kotlin Assistant")
    systemPrompt("You are an expert Kotlin developer.")
    temperature(0.7f)
    memory(SlidingWindowMemory(windowSize = 20))
    tools { builtIns() }
}

agent.stream("Explain coroutines.").collect { chunk ->
    when (chunk) {
        is AgentStreamChunk.Delta -> print(chunk.text)
        is AgentStreamChunk.Done  -> println("\nDone.")
        else -> Unit
    }
}
```

By default the agent runs on the model loaded in `LlamaBridge`. To run it on another `InferenceBackend` (for example `RemoteInferenceBackend`, or a fake in tests), pass `backend(...)`. The prompt is then rendered with `template(...)`, so set the template that matches the backend's model.

If a backend returns without ever completing, the turn fails with `AgentStreamChunk.Failure` after 120 s of silence; adjust with `streamIdleTimeoutMs(millis)` (`0` disables).

## Agent Platform Module (`com.llamatik:sdk-agent`)

A production-ready agentic runtime for host-app integration:

- **`AgentRuntime`** — LLM-backed planner + execution engine with permission → confirmation → action → audit pipeline
- **Permission Management** — `PermissionManager`, `KnownPermissions`, grant/deny/ask-every-time policies
- **Tool & Action Registries** — dynamic registration, no hardcoded switch statements
- **9 Built-in Platform Tools** — Calendar, Reminder, OpenApp, OpenUrl, Clipboard, Share, Notification, SearchContacts, OpenSettings
- **Companion Profiles** — Assistant, Professional, Friendly, Companion, Pet personas with configurable style and planning aggression
- **Persistent Memory** — `AgentMemory` (Settings-backed, tag + type search, 200 entries)
- **Audit Log** — `AgentAuditRepository` (Settings-backed, 1000 entries cap)
- **Workflow Engine** — `AgentWorkflowEngine` (Flow-based, conditional/retry, `WorkflowRepository`)
