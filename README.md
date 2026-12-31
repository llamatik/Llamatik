<p align="center">
  <img src="https://raw.githubusercontent.com/ferranpons/llamatik/main/assets/llamatik-new-logo.png" alt="Llamatik Logo" width="150"/>
</p>

<h1 align="center">Llamatik</h1>

<p align="center">
  <b>Run AI locally on Android, iOS, Desktop and WASM — using a single Kotlin API.</b>
</p>

<p align="center">
  Offline-first · Privacy-preserving · True Kotlin Multiplatform
</p>

<p align="center">
  <a href="https://central.sonatype.com/artifact/com.llamatik/core"><img src="https://img.shields.io/maven-central/v/com.llamatik/core.svg" alt="maven central badge"/></a>
  <img src="https://img.shields.io/badge/Kotlin-Multiplatform-blueviolet" alt="kmp badge"/>
  <img src="https://img.shields.io/badge/Platforms-Android%20%7C%20iOS%20%7C%20Desktop%20%7C%20WASM-green" alt="platforms badge"/>
  <img src="https://img.shields.io/badge/LLM-llama.cpp-orange" alt="llama.cpp badge"/>
  <img src="https://img.shields.io/badge/STT-whisper.cpp-blue" alt="whisper.cpp badge"/>
  <img src="https://img.shields.io/badge/Image-stablediffusion.cpp-purple" alt="stablediffusion badge"/>
  <img src="https://img.shields.io/badge/Video-stable--diffusion.cpp-red" alt="video badge"/>
  <img src="https://img.shields.io/badge/License-MIT-lightgrey" alt="license badge"/>
  <a href="https://plugins.jetbrains.com/plugin/31304"><img src="https://img.shields.io/jetbrains/plugin/v/31304" alt="jetbrains plugin badge"/></a>
</p>

<p align="center">
  🏆 <b>Llamatik is a 2026 <a href="https://kotlinfoundation.org/news/grants-program-winners-26/">Kotlin Foundation Grant</a> winner.</b>
  <a href="https://www.llamatik.com/blog/kotlin-foundation-grant-2026/">Read the announcement →</a>
</p>

---

## 🆕 What's New in v2.1.0

Llamatik 2.x is one consolidated line: the APIs in this README are the ones to use, and there is nothing to migrate between 2.x releases.

**New in 2.1**

- **Share this device and connect to servers** — serve your loaded models to other devices on your network, discover Llamatik hosts, and resume a stream after a dropped connection
- **Video generation** — text-to-video with H.264 export, saved to the gallery
- **Agent web search** — optional `web.search` and `web.fetch` tools that always ask for consent first
- **LoRA adapters** — load, stack and hot-swap adapters on the loaded model
- **Faster chats** — the KV cache is reused across turns, and the oldest turns are evicted when the context fills up
- **Open models from Hugging Face links** — `https://www.llamatik.com/open_from_hf` links open the app (on Android and iOS once the domain is verified), with a web page as fallback
- **AI-generated content labels** — generated images and video carry provenance metadata (see [PROVENANCE.md](PROVENANCE.md))
- **Llamatik Coding Agent** — a local-first coding agent for your terminal, for ACP editors such as Zed, JetBrains and Neovim, and for your own JVM apps, in its own repository: [Llamatik-Coding-Agent](https://github.com/llamatik/Llamatik-Coding-Agent)
- **Updated engines** — llama.cpp 1.1.1 and whisper.cpp 1.9.6, with many stability fixes in the native layer

Llamatik 2.x is built around a clean, UI-agnostic, publishable SDK, and a full Agent Framework for building agentic AI applications in Kotlin.

### SDK Module (`com.llamatik:sdk`)

All business logic has been extracted from the application layer into a new `:sdk` module with zero UI or Compose dependencies — making it directly publishable and usable in any Kotlin Multiplatform project.

- **Chat & Prompts** — `ChatMessage`, `PromptTemplate` (Plain/Gemma3/Llama3Instruct/QwenChat), `PromptRenderer`, `ChatRunner`, `ChatHistoryRepository`
- **Model Management** — `LlamaModel`, `ModelSource`, `GenerateSettings`, `ModelsRepository`, `GetModelsUseCase`, `ImportModelUseCase`
- **Download Orchestration** — `ModelDownloadOrchestrator`, `DownloadEvent`
- **RAG / Vector Store** — `VectorStoreItem`, `PersistedRagStore`, `retrieveContext()`, `cosineD()`, `mmr()`
- **HTTP Client** — `LlamatikHttpClient`
- **Entitlement** — `EntitlementRepository` interface

### Assistant Facade

A new `Assistant` class (`com.llamatik.sdk.assistant`) owns all inference orchestration — chat, RAG, image generation, VLM, STT, model download, and session persistence — in a single, injectable facade.

### Agent Framework (`com.llamatik.sdk.framework`)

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

### Agent Platform Module (`com.llamatik:sdk-agent`)

A production-ready agentic runtime for host-app integration:

- **`AgentRuntime`** — LLM-backed planner + execution engine with permission → confirmation → action → audit pipeline
- **Permission Management** — `PermissionManager`, `KnownPermissions`, grant/deny/ask-every-time policies
- **Tool & Action Registries** — dynamic registration, no hardcoded switch statements
- **9 Built-in Platform Tools** — Calendar, Reminder, OpenApp, OpenUrl, Clipboard, Share, Notification, SearchContacts, OpenSettings
- **Companion Profiles** — Assistant, Professional, Friendly, Companion, Pet personas with configurable style and planning aggression
- **Persistent Memory** — `AgentMemory` (Settings-backed, tag + type search, 200 entries)
- **Audit Log** — `AgentAuditRepository` (Settings-backed, 1000 entries cap)
- **Workflow Engine** — `AgentWorkflowEngine` (Flow-based, conditional/retry, `WorkflowRepository`)

---

## ✨ What is Llamatik?

**Llamatik** is a Kotlin Multiplatform AI SDK that covers the full stack — from low-level on-device inference to high-level agent orchestration:

- 🧩 **AI SDK** (`com.llamatik:sdk`) — chat, model management, RAG, Agent Framework DSL, and an `Assistant` facade that wires everything together
- 🤖 **Agent Platform** (`com.llamatik:sdk-agent`) — a production-ready `AgentRuntime` with permissions, companion profiles, 9 built-in tools, audit, and a workflow engine
- 🔬 **Inference Library** (`com.llamatik:core`) — direct Kotlin bindings to the best open-source native inference engines:
  - 🧠 **LLMs** via `llama.cpp`
  - 🎙 **Speech-to-Text** via `whisper.cpp`
  - 🎨 **Image & Video Generation** via `stable-diffusion.cpp`

Fully **on-device**, optionally remote — all behind a **unified Kotlin API**.

No Python.  
No required servers (a self-hosted server is optional, and the app can itself share its models with your other devices).  
Your models, your data, your device.

Designed for **privacy-first**, **offline-capable**, and **cross-platform** AI applications on Android, iOS, Desktop, and WASM.

---

## 🚀 Features

<img align="right" width="0" height="368px" hspace="20"/>
<img src="assets/androidScreenshots/phoneScreenshot3.png" height="368px" align="right" />

### 🧩 AI SDK (`com.llamatik:sdk`)
- ✅ **Agent Framework DSL** — `Agent { }` builder with streaming, memory, tools, and workflows
- ✅ **5 memory types** — `ConversationMemory`, `SlidingWindowMemory`, `PersistentMemory`, `SummaryMemory`, `NoMemory`
- ✅ **Built-in tools** — Calculator, DateTime, UUID, Random + custom tool registration
- ✅ **Workflows** — sequential steps, `WorkflowContext`, approval gates, `continueOnError()`
- ✅ **Assistant facade** — single injectable class for chat, RAG, image gen, VLM, STT, and model downloads
- ✅ **Chat & prompts** — `ChatMessage`, `PromptTemplate`, `PromptRenderer`, `ChatRunner`
- ✅ **RAG / Vector Store** — `PersistedRagStore`, cosine similarity, MMR, `retrieveContext()`
- ✅ **Model management** — `LlamaModel`, `ModelSource`, `GenerateSettings`, download orchestration
- ✅ **Observable events** — `agent.events: SharedFlow<AgentEvent>` for turn lifecycle hooks

### 🤖 Agent Platform (`com.llamatik:sdk-agent`)
- ✅ **`AgentRuntime`** — LLM-backed planner + execution engine with a permission → confirmation → action → audit pipeline
- ✅ **Permission management** — grant / deny / ask-every-time policies per tool
- ✅ **9 built-in platform tools** — Calendar, Reminder, OpenApp, OpenUrl, Clipboard, Share, Notification, SearchContacts, OpenSettings
- ✅ **Companion profiles** — Assistant, Professional, Friendly, Companion, Pet personas with configurable style
- ✅ **Persistent memory** — `AgentMemory` (Settings-backed, tag + type search, 200 entries)
- ✅ **Audit log** — `AgentAuditRepository` (Settings-backed, 1 000 entries cap)
- ✅ **Workflow engine** — `AgentWorkflowEngine` (Flow-based, conditional, retry, `WorkflowRepository`)

### 🧠 LLM Inference (`com.llamatik:core` · llama.cpp)
- ✅ Text generation — non-streaming & streaming
- ✅ Context-aware generation (system prompt + history)
- ✅ **Schema-constrained JSON generation**
- ✅ Embeddings for vector search & RAG
- ✅ Configurable context length, threads, mmap, Flash Attention, batch size
- ✅ KV cache session save / load / continue (on WASM too, stored in IndexedDB)
- ✅ **Per-chat KV cache in the app** — each chat keeps its own saved cache, with a Settings switch and a clear button
- ✅ **Concurrent sessions** — multiple independent inference contexts via `LlamaSession`
- ✅ **Context window management** — `LlamaSession.discard` plus `SessionContextWindow` and `ManagedChatSession` evict old turns instead of re-reading the whole history
- ✅ Model metadata introspection (`getModelFinetuneType` — base vs instruction-tuned)
- ✅ Chat template introspection & rendering (`getModelChatTemplate` / `applyChatTemplate`)
- ✅ Fine-grained sampling controls (temperature, top-k, top-p, repeat penalty, max tokens)
- ✅ **Multi-Token Prediction (MTP)** — speculative drafting (Qwen3.5, GLM-4)
- ✅ **LoRA adapters** — load, stack, rescale and hot-swap fine-tuned adapters (e.g. trained with Unsloth) on top of one base model; see [docs/UNSLOTH_TO_LLAMATIK.md](docs/UNSLOTH_TO_LLAMATIK.md)
- ✅ **Vision / Multimodal (VLM)** — on-device image analysis via `MultimodalBridge` (SmolVLM, LLaVA, and more)

### 🎙 Speech-to-Text (`com.llamatik:core` · whisper.cpp)
- ✅ On-device transcription, fully offline
- ✅ 16 kHz mono WAV support
- ✅ **Segment-aware transcription** — per-segment text, timestamps, and detected language (`transcribeWavSegments`)
- ✅ Optional **translation to English** (whisper's built-in translate task)
- ✅ Optional **tinydiarize speaker-turn detection** (`…-tdrz` models)

### 🎨 Image Generation (`com.llamatik:core` · stable-diffusion.cpp)
- ✅ Text-to-image (`txt2img`) and image-to-image (`img2img`)
- ✅ On-device, fully offline
- ✅ Configurable steps, CFG scale, seed, and `img2img` strength
- ✅ **Text-to-video** (`txt2video`) — generate short video clips from text prompts; runtime capability check via `supportsVideoGeneration()`
- ✅ **Generation progress** — `setProgressListener` reports live progress (stage, step, percentage) for images and video
- ✅ **ControlNet** — guide images with pose, depth, canny edges and more via `loadControlNet` + `generateWithControl`
- ✅ **Video upscaling** (`VideoUpscalerBridge`) — on-device video super-resolution (RelayVSR / SeedVR2 style models)

### 🔐 On-device & Private
- ✅ Fully offline by default — no network required
- ✅ No data exfiltration by default — models and data never leave the device
- ⚠️ If you choose to connect the app to a Llamatik Server, your prompts are sent to that server. Connections are currently **unencrypted (plain HTTP)** and not 100% secure — avoid sending sensitive data over untrusted networks. Encrypted connections are planned.
- ✅ Optional remote inference via the built-in HTTP client for hybrid deployments
- ✅ **Share this device** — serve your loaded models to other Llamatik devices on your network, with per-device approval (Android, Desktop, iOS)
- 🏷️ Generated images and videos saved by the app carry machine-readable AI-generated metadata (XMP, not C2PA, not tamper-evident). See [PROVENANCE.md](PROVENANCE.md).

### 🧩 Kotlin Multiplatform
- ✅ Shared API across **Android, iOS, Desktop (JVM), and WASM**
- ✅ Native C++ via Kotlin/Native (iOS) and JNI (Desktop)
- ✅ Static frameworks for iOS; dynamic library for Desktop

---

## 📱 Try it now (No setup required)

Want to see Llamatik in action before integrating it?

The **Llamatik App** showcases:
- On-device inference
- Streaming generation
- Speech-to-text (Whisper)
- Privacy-first AI (no cloud required)
- Downloadable models

<a href="https://play.google.com/store/apps/details?id=com.llamatik.app.android"><img src="assets/google-play-button.png" width="200px"/></a>
<a href="https://apple.co/3Md7EIh"><img src="assets/app-store-button.png" width="200px"/></a>

### 🤗 Open models from Hugging Face

"Use this model → Llamatik" on a Hugging Face model page opens `https://www.llamatik.com/open_from_hf?model=<owner/repo>[&file=<path>]`: the app on Android and iOS once the domain is verified, otherwise a web page with an **Open in Llamatik** button (`llamatik://`) and download links. Nothing is downloaded until you confirm in the app. See [docs/HUGGING_FACE_DEEP_LINKS.md](docs/HUGGING_FACE_DEEP_LINKS.md) for the format, platform status, what is still missing (signing fingerprints, deployment) and how to test it.

---

## 🔧 Use Cases

- 🧠 On-device chatbots & assistants
- 📚 Local RAG systems
- 🛰️ Hybrid AI apps (offline-first, online fallback)
- 🎮 Game AI & procedural dialogue

---

## 🧱 Architecture

```
:composeApp                         (App entry point — Android / iOS / Desktop / WASM)
│
└── :shared                         (Compose UI, ViewModels, Navigation, DI)
     ├── api  ──────────────────► :sdk-agent        → com.llamatik:sdk-agent
     │                                 │               AgentRuntime, AgentPlanner,
     │                                 │               AgentExecutionEngine,
     │                                 │               PermissionManager, ToolRegistry,
     │                                 │               CompanionProfiles, AgentMemory,
     │                                 │               AgentAuditRepository,
     │                                 │               AgentWorkflowEngine,
     │                                 │               9 built-in platform tools
     │                                 │
     │                                 └── api ──► :sdk              → com.llamatik:sdk
     │                                                 │               chat/, model/,
     │                                                 │               download/, rag/,
     │                                                 │               agent/, framework/,
     │                                                 │               assistant/, http/
     │                                                 │
     ├── impl ──► :host        (EmbeddedServer: "Share this device" — Android service, Desktop, iOS)
     │              └──► :server-lib   → com.llamatik:server (engine-agnostic Ktor inference API + pairing)
     │
     └── api  ──────────────────────────────────────── └── api ──► :core     → com.llamatik:core
                                                                        LlamaBridge     (llama.cpp)
                                                                        WhisperBridge   (whisper.cpp)
                                                                        StableDiffusionBridge
                                                                        MultimodalBridge
```

The dependency chain is strictly layered — each module only depends on modules below it:

| Module | Depends on | Published as |
|---|---|---|
| `:composeApp` | `:shared` | — (app) |
| `:shared` | `:core` (api), `:sdk` (api), `:sdk-agent` (impl) | — (app) |
| `:host` | `:server-lib`, `:core` (api) | — (app) |
| `:server-lib` | `:core` (api) | `com.llamatik:server` |
| `:sdk-agent` | `:sdk` (api), `:core` (api) | `com.llamatik:sdk-agent` |
| `:sdk` | `:core` (api) | `com.llamatik:sdk` |
| `:core` | — | `com.llamatik:core` |

---

## 🔧 Requirements

- iOS Deployment Target: **16.6+**
- Android MinSDK API: **26**
- Desktop: JVM 21+
- WASM: Modern browser with WebAssembly support

## 📦 Current Versions

| Library | Version | Versioning |
|---|---|---|
| llama.cpp | [v1.1.1](https://github.com/ggml-org/llama.cpp/releases/tag/v1.1.1) | Semantic versioning (`vMAJOR.MINOR.PATCH`) |
| whisper.cpp | [v1.9.6](https://github.com/ggml-org/whisper.cpp/releases/tag/v1.9.6) | Semantic versioning (`vMAJOR.MINOR.PATCH`) |
| stable-diffusion.cpp | [master-1088-32d516c](https://github.com/leejet/stable-diffusion.cpp/releases/tag/master-1088-32d516c) | Git tag (no semver) |

> **Note:** Both llama.cpp and whisper.cpp now follow **semantic versioning**. Previously llama.cpp used build-number tags (e.g. `b4812`). Llamatik tracks these semver releases directly, so you can rely on stable API guarantees across patch and minor upgrades of the underlying libraries.

---

## 📦 Installation

Llamatik is published on **Maven Central** and follows **semantic versioning**.

- No custom Gradle plugins
- No manual native toolchain setup
- Works with standard Kotlin Multiplatform projects

### Repository setup

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

### Module selection

Llamatik 2.x is split into focused modules — add only what you need:

```kotlin
commonMain.dependencies {
    // Core inference layer
    // LlamaBridge, WhisperBridge, StableDiffusionBridge, MultimodalBridge
    implementation("com.llamatik:core:<version>")

    // Business logic SDK — chat, models, RAG, agent framework, Assistant facade
    implementation("com.llamatik:sdk:<version>")

    // Agent Platform runtime — AgentRuntime, permissions, companion profiles, audit, workflows
    implementation("com.llamatik:sdk-agent:<version>")
}
```

---

## ⚡ Quick Start

> The low-level `LlamaBridge` API lives in `com.llamatik:core`. For higher-level chat, agents, and RAG, use `com.llamatik:sdk` (see the Agent Framework section above).

```kotlin
import com.llamatik.core.platform.GPU_LAYERS_PLATFORM_DEFAULT
import com.llamatik.core.platform.LlamaBridge

// Resolve model path (place GGUF in assets / bundle)
val modelPath = LlamaBridge.getModelPath("phi-2.Q4_0.gguf")

// (Optional) tune parameters before loading — contextLength/useMmap/flashAttention/gpuLayers
// take effect at model init time; the others can be changed at any time
LlamaBridge.updateGenerateParams(
    temperature    = 0.7f,
    maxTokens      = 512,
    topP           = 0.95f,
    topK           = 40,
    repeatPenalty  = 1.1f,
    contextLength  = 4096,
    numThreads     = 4,
    useMmap        = true,
    flashAttention = false,
    batchSize      = 512,
    gpuLayers      = GPU_LAYERS_PLATFORM_DEFAULT, // all layers on Apple (Metal), CPU elsewhere
)

// Load model
LlamaBridge.initGenerateModel(modelPath)

// Generate text
val output = LlamaBridge.generate(
    "Explain Kotlin Multiplatform in one sentence."
)
```

---

## 🧑‍💻 Library Usage

The public Kotlin API is defined in `LlamaBridge` (an `expect object` with platform-specific `actual` implementations).

### API surface (LlamaBridge)

```kotlin
@Suppress("EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING")
expect object LlamaBridge {
    // Utilities
    fun getModelPath(modelFileName: String): String   // copy asset/bundle model to app files dir and return absolute path
    fun shutdown()                                    // free native resources

    // Embeddings
    fun initEmbedModel(modelPath: String): Boolean    // load embeddings model
    fun embed(input: String): FloatArray              // return embedding vector

    // Text generation (non-streaming)
    fun initGenerateModel(modelPath: String): Boolean // load generation model
    fun generate(prompt: String): String
    fun generateWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String
    ): String

    // Text generation (streaming)
    fun generateStream(prompt: String, callback: GenStream)
    fun generateStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        callback: GenStream
    )

    // Convenience streaming overload (lambda callbacks)
    fun generateWithContextStream(
        system: String,
        context: String,
        user: String,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit
    )

    // Text generation with JSON schema (non-streaming)
    fun generateJson(prompt: String, jsonSchema: String? = null): String
    fun generateJsonWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null
    ): String

    // Text generation with JSON schema (streaming)
    fun generateJsonStream(prompt: String, jsonSchema: String? = null, callback: GenStream)
    fun generateJsonStreamWithContext(
        systemPrompt: String,
        contextBlock: String,
        userPrompt: String,
        jsonSchema: String? = null,
        callback: GenStream
    )

    // Model metadata
    fun getModelFinetuneType(): String?               // "general.finetune" GGUF key — e.g. "instruct", "chat"; null means base model

    // Chat template support
    fun getModelChatTemplate(): String?               // returns the chat template embedded in the loaded GGUF, or null
    fun applyChatTemplate(
        messages: List<Pair<String, String>>,         // list of (role, content) pairs
        addAssistantPrefix: Boolean                   // true to append the assistant turn prefix
    ): String?                                        // rendered prompt string, or null if model/template unavailable

    // KV cache session support
    fun sessionReset(): Boolean                       // clear KV state, keep model loaded
    fun sessionSave(path: String): Boolean            // persist KV state to file
    fun sessionLoad(path: String): Boolean            // restore KV state from file
    fun generateContinue(prompt: String): String      // generate using existing KV cache (blocking)
    fun generateContinueStream(prompt: String, callback: GenStream) // streaming equivalent of generateContinue

    // Concurrent sessions — each session owns an isolated KV cache; model weights are shared
    fun createSession(name: String = ""): LlamaSession? // on WASM sessions are serialized on one worker

    // Generation parameters (applied on next generate call)
    fun updateGenerateParams(
        temperature: Float,       // randomness (0.0–2.0)
        maxTokens: Int,           // max output tokens
        topP: Float,              // nucleus sampling threshold
        topK: Int,                // top-k sampling
        repeatPenalty: Float,     // penalty for repeated tokens
        contextLength: Int,       // KV context window size (requires model reload)
        numThreads: Int,          // CPU threads for inference
        useMmap: Boolean,         // memory-map model weights (requires model reload)
        flashAttention: Boolean,  // enable Flash Attention (requires model reload)
        batchSize: Int,           // token batch size for prompt processing (requires model reload)
        gpuLayers: Int = GPU_LAYERS_PLATFORM_DEFAULT, // layers to offload to GPU: GPU_LAYERS_PLATFORM_DEFAULT = all on Apple, CPU elsewhere; 0 = CPU only, -1 = all layers, N = exactly N layers (requires model reload)
    )

    fun nativeCancelGenerate()                        // cancel ongoing generation

    // Multi-Token Prediction (MTP) — speculative drafting
    fun initMtp(modelPath: String, draftLen: Int = 3): Boolean  // enable MTP; same GGUF as generation model
    fun shutdownMtp()                                 // disable MTP; generation continues without it

    // LoRA adapters (call after initGenerateModel)
    fun loadLoraAdapter(path: String, scale: Float = 1.0f): Int  // adapter handle (>= 1), or -1 on failure
    fun setLoraAdapterScale(handle: Int, scale: Float): Boolean  // 0f disables without unloading
    fun unloadLoraAdapter(handle: Int): Boolean
    fun clearLoraAdapters()                           // back to the plain base model
}

interface GenStream {
    fun onDelta(text: String)
    fun onComplete()
    fun onError(message: String)
}

// Concurrent session handle — created via LlamaBridge.createSession()
expect class LlamaSession {
    val name: String                                  // human-readable label assigned at creation
    val tokenCount: Int                               // tokens in this session's KV cache, -1 if invalid
    fun stream(prompt: String, callback: GenStream)  // run inference in this session's context
    fun reset()                                      // clear the KV cache
    fun discard(keep: Int, count: Int): Boolean      // evict [keep, keep+count) and shift the rest down
    fun cancel()                                     // cancel the in-progress stream
    fun close()                                      // release native KV cache resources
}
```

### Generation Parameters

All sampling and hardware parameters are set via `updateGenerateParams`. Parameters that affect model loading (`contextLength`, `useMmap`, `flashAttention`, `numThreads`) must be set **before** calling `initGenerateModel` to take effect — the others can be updated at any time.

| Parameter | Default | Description |
|---|---|---|
| `temperature` | `0.7` | Randomness of outputs (0 = deterministic, 2 = very random) |
| `maxTokens` | `256` | Maximum number of tokens to generate |
| `topP` | `0.95` | Nucleus sampling: keep tokens covering this probability mass |
| `topK` | `40` | Only sample from the top-K most likely tokens |
| `repeatPenalty` | `1.1` | Penalty multiplier for recently generated tokens |
| `contextLength` | `4096` | KV cache window size in tokens *(reload required; on WASM it reloads the model on the next request)* |
| `numThreads` | `4` | CPU threads used for inference *(reload required)* |
| `useMmap` | `true` | Memory-map model weights instead of loading into RAM *(reload required)* |
| `flashAttention` | `false` | Enable Flash Attention for faster, more memory-efficient attention *(reload required)* |
| `batchSize` | `512` | Token batch size for prompt processing — larger = faster prefill, more RAM *(reload required)* |
| `gpuLayers` | `GPU_LAYERS_PLATFORM_DEFAULT` | Transformer layers to offload to GPU. `GPU_LAYERS_PLATFORM_DEFAULT` = every layer on Apple (Metal), CPU only elsewhere; `0` = CPU only, `-1` = all layers (Metal / CUDA), `N` = exactly N layers. Also applies to `MultimodalBridge.initModel`, whose default is every layer *(reload required, ignored on WASM)* |

On WASM the sampling parameters (`temperature`, `maxTokens`, `topP`, `topK`, `repeatPenalty`) apply to every request; `numThreads`, `useMmap`, `flashAttention` and `gpuLayers` have no effect in the browser.

### KV Cache Sessions

Use the session API to persist and resume conversation state across calls without re-feeding the full prompt:

```kotlin
// Generate and keep the KV state in memory
LlamaBridge.generate("Tell me about Kotlin.")

// Save the KV state to disk
LlamaBridge.sessionSave("/path/to/session.bin")

// ... later or in a new process ...

// Restore state and continue from where you left off
LlamaBridge.sessionLoad("/path/to/session.bin")
val continuation = LlamaBridge.generateContinue("What about multiplatform support?")

// Reset state without unloading the model
LlamaBridge.sessionReset()
```

**Streaming with KV cache continuity** — use `generateContinueStream` to get token-by-token output while reusing the existing KV cache. The C++ layer tokenizes the full prompt, finds the longest common token prefix with the cached context, discards only the diverging suffix from the KV cache, and decodes just the new tokens — no re-encoding of shared history:

```kotlin
LlamaBridge.sessionLoad("/path/to/session.bin")
LlamaBridge.generateContinueStream("What about multiplatform support?", object : GenStream {
    override fun onDelta(text: String) { print(text) }
    override fun onComplete() { LlamaBridge.sessionSave("/path/to/session.bin") }
    override fun onError(message: String) { println("Error: $message") }
})
```

Falls back to a fresh `generateStream` when no session is active, so it is safe to use for every turn regardless of whether a session has been loaded. This works the same on WASM, where `sessionSave`/`sessionLoad` take a key instead of a path (the state is kept in IndexedDB) and only queue the request in the worker.

**One cache per chat** — a chat app can save the cache after each reply under a file named after the chat and `sessionLoad` it when the chat is reopened. A saved state only loads into the same model and context settings, and editing earlier messages just means the shared prefix is reused and the rest re-decoded. The Llamatik app does this, with a **Remember chats** switch and a **Clear saved chat memory** button in Settings.

### Concurrent Sessions

`LlamaBridge.createSession()` returns a `LlamaSession` handle that owns an **isolated KV cache context**. The model weights (`gen_model`) are shared across all sessions, so loading the model once is sufficient regardless of how many sessions you create. Each session can run inference independently and concurrently on any thread.

```kotlin
// Load the model once
LlamaBridge.initGenerateModel(modelPath)

// Create two independent sessions with human-readable names
val sessionA = LlamaBridge.createSession(name = "Agent A") ?: error("Session creation failed")
val sessionB = LlamaBridge.createSession(name = "Agent B") ?: error("Session creation failed")

// Run them concurrently (e.g. launch in separate coroutines)
launch { sessionA.stream("Tell me about Kotlin.", callback = agentACallback) }
launch { sessionB.stream("Explain coroutines.", callback = agentBCallback) }

// Cancel an in-progress session
sessionA.cancel()

// Always close sessions when done to free native KV cache memory
sessionA.close()
sessionB.close()
```

On WASM, sessions have isolated KV caches but share one worker thread, so their requests run one at a time and `stream` does not block (`cancel()` stops the running reply). See the docs for [`LlamaSession` on WASM](https://docs.llamatik.com).

### Keeping a chat inside the context window

`LlamaSession.stream` is append-only, so a long chat eventually fills the context. `discard(keep, count)` evicts a range of tokens and shifts the rest down without re-decoding anything, and the SDK (`com.llamatik.sdk.chat`) does the token bookkeeping for you:

```kotlin
val session = LlamaBridge.createSession("chat") ?: error("sessions not supported")

// Your own prompts: evict whole old turns when the context fills up
val window = SessionContextWindow(session.asKvCache(), contextSize = 4096)
when (window.makeRoom(neededTokens)) {
    SessionContextWindow.Room.Fits, SessionContextWindow.Room.Trimmed -> { /* send only the new message */ }
    SessionContextWindow.Room.Reset -> { /* cache cleared: send the system prompt and kept history */ }
}

// A whole chat: send only new text, evict old turns, rebuild when the cache cannot be reused
val chat = ManagedChatSession(session.asPort(), contextSize = 4096)
ChatRunner.stream(managed = chat, messages = history, contextTokens = 4096, /* callbacks */)
```

`Assistant` does this by default (`assistant.reuseKvCache = false` turns it off). `Agent` is opt-in with `reuseKvCache()` because each agent then holds its own context in memory; call `agent.close()` when you are done. A mismatch between the prompt and the cache costs speed, never correctness. Models whose KV cache cannot shift fall back to rebuilding from a shorter prompt. See the docs guide *Keeping a chat inside the context window*.

### Multi-Token Prediction (MTP)

MTP is a speculative decoding technique where a lightweight **draft head** — embedded directly in the same GGUF file — predicts several tokens ahead. The trunk model then verifies all drafts in a single batched forward pass and accepts the ones that match, with **no change in output quality**.

Whether it is faster depends on the model and the device: drafting takes time, and it pays off only when enough drafts are accepted. Measure before you turn it on. On an M1 Max, Qwen3.5-0.8B generated 200 tokens more slowly with MTP than without it, both on the CPU (3.3 s vs 2.2 s) and on Metal (1.4 s vs 1.2 s).

Supported model families: **Qwen3.5**, **Qwen3.5-MoE**, **GLM-4** (and others with `nextn_predict_layers` in their GGUF metadata). The GGUF must also keep the MTP layers (`blk.N.nextn.*` tensors). Some conversions drop them, and some publishers ship them only in separate MTP builds.

```kotlin
val modelPath = LlamaBridge.getModelPath("Qwen3.5-2B-Q4_K_M.gguf")

// 1. Load the trunk model as usual
LlamaBridge.initGenerateModel(modelPath)

// 2. Enable MTP — pass the same GGUF; it is loaded a second time for the draft context
//    draftLen: max speculative tokens per step (1–8 recommended, default 3)
val mtpReady = LlamaBridge.initMtp(modelPath, draftLen = 3)
if (!mtpReady) {
    println("MTP could not be enabled — running without speculative drafting.")
}

// 3. Use the API exactly as before — MTP is transparent
LlamaBridge.generateStream(
    prompt = prompt,
    callback = object : GenStream {
        override fun onDelta(text: String) { print(text) }
        override fun onComplete()          { println("\n[done]") }
        override fun onError(msg: String)  { println("Error: $msg") }
    }
)

// 4. Optionally disable MTP at runtime (trunk model stays loaded)
LlamaBridge.shutdownMtp()
```

**Notes:**
- `initMtp` must be called **after** `initGenerateModel` because the trunk context must already exist.
- `initMtp` loads the whole GGUF again, not only the MTP layers, so the model's memory use grows while MTP is on.
- `initMtp` returns `false` when the model has no MTP layers or its draft context cannot be created, for example when there is not enough memory. Generation then runs without MTP.
- MTP is active for streaming generation only (`generateStream` / `generateStreamWithContext` / `generateWithContextStream`). Non-streaming and JSON-constrained paths run the standard decode loop.
- `shutdown()` also releases MTP resources automatically.
- On WASM, `initMtp` always returns `false` (not supported).

### LoRA Adapters

A LoRA adapter is a small file (typically tens of MB) that changes the behaviour of a base model without shipping a second full copy of it. Train one with [Unsloth](https://github.com/unslothai/unsloth) or similar, convert it to GGUF, and apply it at runtime. Several adapters can share one base model, and you can switch between them without reloading.

```kotlin
// 1. Load the base model the adapter was trained on
LlamaBridge.initGenerateModel(LlamaBridge.getModelPath("base-model-Q8_0.gguf"))

// 2. Attach the adapter (handle >= 1, or -1 on failure)
val handle = LlamaBridge.loadLoraAdapter(LlamaBridge.getModelPath("my-adapter.gguf"), scale = 1.0f)
check(handle >= 0) { "Adapter did not load: wrong base model or not a LoRA GGUF?" }

// 3. Use the API as before; the adapter is active everywhere, including LlamaSession
val reply = LlamaBridge.generate("Hello!")

// 4. Blend or switch off without reloading from disk
LlamaBridge.setLoraAdapterScale(handle, 0.5f)
LlamaBridge.setLoraAdapterScale(handle, 0f)       // plain base model

// 5. Remove
LlamaBridge.unloadLoraAdapter(handle)             // or LlamaBridge.clearLoraAdapters()
```

**Notes:**
- Call after `initGenerateModel`. Loading a new model, or `shutdown()`, drops all adapters.
- The adapter must have been trained for the same base model that is loaded.
- Every change (load, rescale, unload) clears cached KV state, including every `LlamaSession`, because it was computed with the previous weights. The next turn re-reads the history. Changes also wait for running generations to stop.
- Adapters apply to the main model, not to the MTP draft head. Output is still verified by the adapted model, so it stays correct.
- **In the app:** open **Models → LoRA adapters**. Add an adapter with the **+** button (download from a URL) or the folder button (pick a `.gguf` file; not on web), then tap it to switch it on for the loaded text model. Switched-on adapters are remembered and applied again after the model reloads.
- **On WASM** the work runs in the worker, so `loadLoraAdapter` returns a handle at once and a failed load shows up later (the handle stops working). `path` is an IndexedDB key: download the adapter first, like a model. It needs a `llamatik_wasm` build that exports the LoRA functions; rebuild the engine if the worker reports otherwise. Not run in a browser yet.
- Full workflow, including exporting from Unsloth: [docs/UNSLOTH_TO_LLAMATIK.md](docs/UNSLOTH_TO_LLAMATIK.md).

### Model Metadata

`getModelFinetuneType()` reads the `general.finetune` key from the loaded GGUF's metadata. Use it after `initGenerateModel` to check whether the model is instruction-tuned before sending it chat-style prompts or tool-call XML.

| Return value | Meaning |
|---|---|
| `"instruct"` / `"chat"` | Instruction-tuned — suitable for chat, tool calls, structured output |
| `"base"` | Base model — will complete text but does not reliably follow instructions |
| `null` | Key absent in the GGUF — treat as base model |

```kotlin
LlamaBridge.initGenerateModel(modelPath)

when (LlamaBridge.getModelFinetuneType()?.lowercase()) {
    "instruct", "chat" -> { /* proceed normally */ }
    else -> showWarning("This appears to be a base model. For best results, use an instruction-tuned model.")
}
```

### Chat Templates

Most modern GGUF models ship with an embedded chat template (a Jinja-style string that describes how to format conversation turns for that model family). The two template helpers give you direct access to it:

| Method | Description |
|---|---|
| `getModelChatTemplate()` | Returns the raw template string from the loaded model, or `null` if the model is not loaded or has no embedded template. |
| `applyChatTemplate(messages, addAssistantPrefix)` | Renders a list of `(role, content)` pairs into a single prompt string using the model's own template. Pass `addAssistantPrefix = true` when you want the model to begin generating the next assistant turn. Returns `null` when the model is not loaded. |

```kotlin
// Build a multi-turn conversation prompt using the model's own template
val prompt = LlamaBridge.applyChatTemplate(
    messages = listOf(
        "system" to "You are a helpful assistant.",
        "user"   to "What is Kotlin Multiplatform?",
    ),
    addAssistantPrefix = true          // appends the assistant-turn prefix so the model starts generating
)

if (prompt != null) {
    val response = LlamaBridge.generate(prompt)
    println(response)
}

// Inspect the raw template if needed (e.g. for debugging or custom rendering)
val templateString = LlamaBridge.getModelChatTemplate()
println(templateString)
```

**Note**: `applyChatTemplate` relies on the template embedded in the GGUF file, which is model-specific. If the model has no embedded template (older GGUF files), both helpers return `null` and you should format the prompt manually.

### Speech-to-Text (WhisperBridge)

WhisperBridge exposes a small, platform-friendly wrapper around whisper.cpp for on-device speech-to-text.

The workflow is:
1.	Download a Whisper ggml model (e.g. ggml-tiny-q8_0.bin) to local storage (the app does this for you).
2.	Initialize Whisper once with the local model path.
3.	Record audio to a WAV file and transcribe it.

### Whisper API surface

```kotlin
object WhisperBridge {
    /** Returns a platform-specific absolute path for the model filename. */
    fun getModelPath(modelFileName: String): String

    /** Loads the model at [modelPath]. Returns true if loaded. */
    fun initModel(modelPath: String): Boolean

    /**
     * Transcribes a WAV file and returns text.
     * Tip: record WAV as 16 kHz, mono, 16-bit PCM for best compatibility.
     *
     * @param initialPrompt Optional text prepended to the decoder input (up to 224 tokens).
     *   Use it to bias transcription toward domain-specific vocabulary (e.g. medical terms).
     */
    fun transcribeWav(wavPath: String, language: String? = null, initialPrompt: String? = null): String

    /**
     * Segment-aware transcription. Returns a JSON document with per-segment text,
     * start/end timestamps (milliseconds), speaker-turn flag, and the detected
     * language code. Shape:
     *
     * ```json
     * {"language":"de","segments":[
     *     {"text":"Guten Morgen.","t0":0,"t1":1200,"speaker_turn_next":false}
     * ]}
     * ```
     *
     * @param translate  `true` = translate audio to English (whisper's built-in
     *                   translate task). Default `false` = language-preserving.
     * @param diarize    `true` = enable tinydiarize speaker-turn detection. Only
     *                   meaningful with a `…-tdrz` model; leave `false` otherwise.
     */
    fun transcribeWavSegments(
        wavPath: String,
        language: String? = null,
        initialPrompt: String? = null,
        translate: Boolean = false,
        diarize: Boolean = false,
    ): String

    /** Frees native resources. */
    fun release()
}
```

#### Example

```kotlin
import com.llamatik.core.platform.WhisperBridge

val modelPath = WhisperBridge.getModelPath("ggml-tiny-q8_0.bin")

// 1) Init once (e.g. app start)
WhisperBridge.initModel(modelPath)

// 2) Record to a WAV file (16kHz mono PCM16) using your own recorder
val wavPath: String = "/path/to/recording.wav"

// 3) Transcribe
val text = WhisperBridge.transcribeWav(wavPath, language = null).trim()
println(text)

// 4) Optional: release on app shutdown
WhisperBridge.release()
```

**Note**: WhisperBridge expects a WAV file path. Llamatik’s app uses AudioRecorder + AudioPaths.tempWavPath() to generate the WAV before calling transcribeWav(...).

#### Segment-aware transcription

`transcribeWavSegments` returns a JSON document that exposes everything `transcribeWav` discards — per-segment timestamps, the auto-detected language, and (with a `-tdrz` model) speaker-turn boundaries.

```kotlin
import com.llamatik.core.platform.WhisperBridge
import kotlinx.serialization.json.*

WhisperBridge.initModel(modelPath)

val json = WhisperBridge.transcribeWavSegments(
    wavPath  = "/path/to/recording.wav",
    language = null,           // auto-detect
)
// {"language":"de","segments":[{"text":"Guten Morgen.","t0":0,"t1":1200,"speaker_turn_next":false},...]}

// Parse with kotlinx.serialization or any JSON library
val root     = Json.parseToJsonElement(json).jsonObject
val language = root["language"]?.jsonPrimitive?.content
val segments = root["segments"]!!.jsonArray
for (seg in segments) {
    val obj   = seg.jsonObject
    val text  = obj["text"]?.jsonPrimitive?.content
    val t0Ms  = obj["t0"]?.jsonPrimitive?.long   // start in milliseconds
    val t1Ms  = obj["t1"]?.jsonPrimitive?.long   // end in milliseconds
    val turn  = obj["speaker_turn_next"]?.jsonPrimitive?.boolean
    println("[$t0Ms–$t1Ms ms] $text  (speaker_turn=$turn)")
}
```

**Translate to English** — pass `translate = true` to get the English translation of the audio regardless of the spoken language:

```kotlin
val json = WhisperBridge.transcribeWavSegments(wavPath, translate = true)
```

**Speaker diarization** — pass `diarize = true` **only** with a tinydiarize (`…-tdrz`) model to get real `speaker_turn_next` boundaries:

```kotlin
val json = WhisperBridge.transcribeWavSegments(
    wavPath = wavPath,
    diarize = true,   // requires a …-tdrz model (e.g. small.en-tdrz)
)
```


### 🎨 Image Generation (StableDiffusionBridge)

Llamatik exposes Stable Diffusion through StableDiffusionBridge.

Workflow
1.	Download or bundle a Stable Diffusion model.
2.	Initialize once.
3.	Generate images from text prompts.

### Stable-Diffusion API surface

```kotlin
object StableDiffusionBridge {

    /** Returns absolute model path (copied from assets/bundle if needed). */
    fun getModelPath(modelFileName: String): String

    /**
     * Loads the Stable Diffusion model.
     * @param threads CPU threads to use; -1 lets the backend decide.
     */
    fun initModel(
        modelPath: String,
        threads: Int = -1,
        vaePath: String? = null,
        t5xxlPath: String? = null,
        clipVisionPath: String? = null,
    ): Boolean

    /**
     * Text-to-image generation. Returns raw RGBA pixels (width * height * 4 bytes).
     * Returns an empty array on failure.
     */
    fun txt2img(
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        seed: Long = -1L,
    ): ByteArray

    /**
     * Image-to-image generation. Starts from [initImageRgba] and steers it with [prompt].
     * [strength] controls how much the source image is preserved (0.0 = unchanged, 1.0 = ignored).
     * Returns raw RGBA pixels (width * height * 4 bytes). Returns an empty array on failure.
     */
    fun img2img(
        initImageRgba: ByteArray,
        initImageW: Int,
        initImageH: Int,
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        strength: Float = 0.75f,
        seed: Long = -1L,
    ): ByteArray

    /** Releases native resources. */
    fun release()

    /** Returns true if the loaded model supports video generation. */
    fun supportsVideoGeneration(): Boolean

    /**
     * Generates video frames. Returns a packed byte array:
     * 16-byte LE header [frameCount, width, height, fps] + frameCount*(width*height*4) RGBA bytes.
     * Empty array on failure.
     */
    fun txt2video(
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        videoFrames: Int = 16,
        fps: Int = 8,
        cfgScale: Float = 7.0f,
        seed: Long = -1L,
    ): ByteArray

    /**
     * Receives progress during txt2img / img2img / generateWithControl / txt2video.
     * Called synchronously on the generation thread. Pass null to clear. No-op on WASM.
     */
    fun setProgressListener(listener: SdProgressListener?)

    /** ControlNet hot-swap. Requires initModel first; never call during a generation. */
    fun loadControlNet(path: String): Boolean
    fun unloadControlNet(): Boolean
    fun hasControlNet(): Boolean

    /**
     * Image generation guided by a control image (RGBA, controlImageW * controlImageH * 4 bytes).
     * Requires a loaded ControlNet. Returns raw RGBA pixels, or an empty array on failure.
     */
    fun generateWithControl(
        controlImageRgba: ByteArray,
        controlImageW: Int,
        controlImageH: Int,
        controlType: SdControlType,
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        controlStrength: Float = 0.9f,
        seed: Long = -1L,
    ): ByteArray
}
```

#### txt2img example

```kotlin
import com.llamatik.core.platform.StableDiffusionBridge

val modelPath = StableDiffusionBridge.getModelPath("dreamshaper.safetensors")
StableDiffusionBridge.initModel(modelPath, threads = 4)

val rgba = StableDiffusionBridge.txt2img(
    prompt = "A cyberpunk llama in neon Tokyo",
    negativePrompt = "blurry, low quality",
    width = 512,
    height = 512,
    steps = 20,
    cfgScale = 7.0f,
    seed = 42L,
)
// Convert rgba (ByteArray, width*height*4) to a platform Bitmap / UIImage / BufferedImage
```

#### img2img example

```kotlin
val sourceRgba: ByteArray = /* existing RGBA image bytes */

val rgba = StableDiffusionBridge.img2img(
    initImageRgba = sourceRgba,
    initImageW = 512,
    initImageH = 512,
    prompt = "The same scene as a watercolor painting",
    negativePrompt = "low quality",
    strength = 0.75f,
    seed = 42L,
)
```

#### txt2video example

```kotlin
// Check if video generation is supported by the loaded model
if (StableDiffusionBridge.supportsVideoGeneration()) {
    val raw = StableDiffusionBridge.txt2video(
        prompt = "A llama walking through a futuristic city",
        negativePrompt = "blurry, low quality",
        width = 512,
        height = 512,
        videoFrames = 16,
        fps = 8,
        cfgScale = 7.0f,
        seed = 42L,
    )
    // raw starts with a 16-byte LE header: frameCount, width, height, fps
    // followed by frameCount * width * height * 4 RGBA bytes
}
```

#### Progress example

```kotlin
StableDiffusionBridge.setProgressListener { p ->
    p.fraction?.let { updateProgressBar(it) }   // 0f..1f, null when the total is unknown
}
try {
    val rgba = StableDiffusionBridge.txt2img(prompt = "a lighthouse at dusk")
} finally {
    StableDiffusionBridge.setProgressListener(null)
}
```

#### ControlNet example

```kotlin
StableDiffusionBridge.initModel(modelPath)
StableDiffusionBridge.loadControlNet(controlNetPath)   // reload after every initModel

val rgba = StableDiffusionBridge.generateWithControl(
    controlImageRgba = edgesRgba,       // already preprocessed, e.g. an edge map for CANNY
    controlImageW = 512,
    controlImageH = 512,
    controlType = SdControlType.CANNY,
    prompt = "a modern glass house, golden hour",
)
```

#### Video upscaling (VideoUpscalerBridge)

`VideoUpscalerBridge` upscales a packed clip (the layout `txt2video` returns) and keeps its own native context. Not available on WASM.

```kotlin
VideoUpscalerBridge.initModel(upscalerModelPath, upscalerVaePath, upscaleFactor = 2)
val upscaled = VideoUpscalerBridge.upscale(packedBytes)   // background thread; empty array on failure
VideoUpscalerBridge.release()
```

### 👁️ Vision / Multimodal (MultimodalBridge)

MultimodalBridge wraps llama.cpp's multimodal (VLM) support for on-device image analysis using vision-language models such as SmolVLM.

The workflow is:
1. Download a VLM GGUF model and its matching mmproj GGUF file to local storage.
2. Initialize the bridge once with both file paths.
3. Pass image bytes (JPEG/PNG/BMP) and a text prompt to receive a streamed response.

### MultimodalBridge API surface

```kotlin
object MultimodalBridge {
    /**
     * Load the vision model and its multimodal projector (mmproj) side-by-side.
     * Both files must be available on disk before calling this.
     *
     * @param modelPath  Absolute path to the GGUF vision model.
     * @param mmprojPath Absolute path to the GGUF mmproj file.
     * @return true on success.
     */
    fun initModel(modelPath: String, mmprojPath: String): Boolean

    /**
     * Analyze an image given as raw bytes (JPEG/PNG/BMP), streaming the response
     * token by token via [callback].
     *
     * Must be called from a background thread/coroutine; blocks until generation completes.
     */
    fun analyzeImageBytesStream(imageBytes: ByteArray, prompt: String, callback: GenStream)

    /**
     * What the loaded model can do (vision, audio, video, ...); MultimodalCapabilities.NONE if
     * nothing is loaded. Use canAnalyzeImages before calling analyzeImageBytesStream.
     */
    fun getCapabilities(): MultimodalCapabilities

    /** Cancel an in-progress analyzeImageBytesStream call. */
    fun cancelAnalysis()

    /** Free all native resources (model, mmproj context, llama context). */
    fun release()
}
```

#### Example

```kotlin
import com.llamatik.core.platform.MultimodalBridge

// 1) Init once — both model and mmproj must be downloaded first
val loaded = MultimodalBridge.initModel(
    modelPath  = "/path/to/SmolVLM-256M-Instruct-Q8_0.gguf",
    mmprojPath = "/path/to/mmproj-SmolVLM-256M-Instruct-f16.gguf"
)

// 2) Analyze an image (e.g. loaded from disk or camera)
val imageBytes: ByteArray = File("/path/to/photo.jpg").readBytes()

MultimodalBridge.analyzeImageBytesStream(
    imageBytes = imageBytes,
    prompt     = "Describe what you see in this image.",
    callback   = object : GenStream {
        override fun onDelta(text: String)   { print(text) }
        override fun onComplete()            { println("\n[done]") }
        override fun onError(message: String){ println("Error: $message") }
    }
)

// 3) Optional: cancel mid-stream
MultimodalBridge.cancelAnalysis()

// 4) Optional: release on app shutdown
MultimodalBridge.release()
```

**Note**: MultimodalBridge requires both a vision model GGUF **and** a matching mmproj GGUF. Llamatik's app downloads both automatically when you select a VLM model.

---

## 🧑‍💻 Backend Usage

The Llamatik backend server is now maintained in a dedicated repository.

👉 Llamatik Server Repository
[https://github.com/ferranpons/Llamatik-Server](https://github.com/ferranpons/Llamatik-Server)

Visit the repository for full setup instructions, configuration options, and usage details.

### Connecting the app to a server

The Llamatik app can use a Llamatik Server for generation, with or without a local model:

- **Settings → Connect to Server**: add a server manually by IP and port, or scan the local network (Llamatik Server advertises itself via mDNS as `_llamatik._tcp`); saved servers can be reconnected in one tap.
- Capability chips show what the server has loaded (text, image, vision, video, audio).
- Chat works with only a server connected; responses are streamed, and a dropped connection mid-response is resumed automatically (the server replays what you missed) instead of switching to the local model.
- A status dot in the chat toolbar shows the server state: green (online), yellow (reachable but no text model), red (unreachable).
- If the server stays unreachable after several reconnect attempts or has no text model, the app falls back to local generation.

> **Security note:** server connections are currently **not encrypted**. The app warns you before connecting. Be careful about what you send and avoid sharing passwords or sensitive information. Encrypted and unencrypted modes will both be supported in the future.

Details: https://docs.llamatik.com/guides/connecting-to-a-server/

### Share this device

The app can also act as a server for your other Llamatik devices. Turn on **Settings → Share this device** to let other devices on the network send prompts to this one and use the models you have loaded.

- Supported on **Android** (foreground service), **Desktop** and **iOS** (foreground only). Web (Wasm) cannot host.
- Shares text generation and embeddings. Admin endpoints are disabled for remote clients, and a busy host answers `503 Retry-After`.
- **Each device must be approved by you** before it can connect; approvals persist and can be revoked.
- Settings shows how many devices are connected under the row (and whether the host is generating for them), and the chat toolbar shows a share icon: grey (nobody connected), green with a count (connected), pulsing orange (generating for another device).

> **Security note:** traffic between devices is **not encrypted**. Only approve devices you trust on a network you trust.

Details: https://docs.llamatik.com/guides/share-this-device/

---

## 🔍 Why Llamatik?

- ✅ Built directly on llama.cpp, whisper.cpp and stable-diffusion.cpp
- ✅ Offline-first & privacy-preserving
- ✅ No runtime dependencies
- ✅ Open-source (MIT)
- ✅ Used by real Android & iOS apps
- ✅ Designed for long-term Kotlin Multiplatform support

---

## 📦 Apps using Llamatik

Llamatik is already used in production apps.

<table>
  <tr>
    <td width="80" align="center">
      <a href="https://plugins.jetbrains.com/plugin/31304">
        <img src="https://plugins.jetbrains.com/files/31304/1043300/icon/default.svg" width="64" alt="Llamatik Code icon"/>
      </a>
    </td>
    <td>
      <b><a href="https://plugins.jetbrains.com/plugin/31304">Llamatik Code</a></b> · <a href="https://github.com/llamatik/Llamatik-Code">source</a><br/>
      Local-first AI coding assistant for IntelliJ-based IDEs. Project-aware chat, on-device inference, AI agent with diff previews, and MCP server support — your code never leaves your machine.
    </td>
  </tr>
  <tr>
    <td width="80" align="center">
      <a href="https://github.com/llamatik/Llamatik-Coding-Agent">
        <img src="https://raw.githubusercontent.com/llamatik/Llamatik-Coding-Agent/main/assets/llamatik-new-logo.png" width="64" alt="Llamatik Coding Agent logo"/>
      </a>
    </td>
    <td>
      <b><a href="https://github.com/llamatik/Llamatik-Coding-Agent">Llamatik Coding Agent</a></b><br/>
      A local-first coding agent for the terminal (<code>llamatik</code>), for editors that speak the Agent Client Protocol such as Zed, JetBrains and Neovim (<code>llamatik-acp</code>), and for your own JVM apps as libraries. Runs a GGUF model in-process or on a Llamatik server, with diff previews and approval before every edit or command.
    </td>
  </tr>
  <tr>
    <td width="80" align="center">
      <a href="https://play.google.com/store/apps/details?id=com.dcshub.app.android">
        <img src="assets/dcs-companion-icon.png" width="64" alt="Unofficial DCS Companion icon"/>
      </a>
    </td>
    <td>
      <b><a href="https://play.google.com/store/apps/details?id=com.dcshub.app.android">Unofficial DCS Companion</a></b><br/>
      Kotlin Multiplatform companion app for DCS World pilots. On-device AI assistant powered by Llamatik — mission briefings, aircraft references, tactical data, and flight planning, all available offline.<br/>
      <a href="https://play.google.com/store/apps/details?id=com.dcshub.app.android">Google Play</a> · <a href="https://apps.apple.com/es/app/unofficial-dcs-companion/id6741212386">App Store</a>
    </td>
  </tr>
</table>

Want to showcase your app here?
Open a PR and add it to the list 🚀

---

## 🤝 Contributing

Llamatik is 100% open-source and actively developed.
- Bug reports
- Feature requests
- Documentation improvements
- Platform extensions

All contributions are welcome!

### Building from source

By default, native builds produce CPU-only binaries everywhere except macOS (where Metal is on by default). To enable a GPU backend such as Vulkan or CUDA, pass extra CMake flags via the `llamatik.cmake.args` Gradle property or the `LLAMATIK_CMAKE_ARGS` environment variable:

```bash
# Vulkan (Android / Desktop Linux)
./gradlew :core:build -Pllamatik.cmake.args="-DGGML_VULKAN=ON"

# CUDA (Desktop Linux / Windows)
LLAMATIK_CMAKE_ARGS="-DGGML_CUDA=ON" ./gradlew :core:build
```

These flags are appended to the CMake configure step for Apple (macOS/iOS wrapper), desktop JNI, and Android targets. The WASM build is intentionally excluded. See `CONTRIBUTING.md` for full details.

Whisper (speech-to-text) and Stable Diffusion (image/video generation) are built by default but can be left out to get a smaller binary, for example when you only need text generation:

```bash
./gradlew :core:assembleRelease -Pllamatik.whisper=false -Pllamatik.stableDiffusion=false
```

The environment variables `LLAMATIK_WHISPER` and `LLAMATIK_STABLE_DIFFUSION` work as fallbacks. The Kotlin API stays the same; calling an excluded feature throws `UnsatisfiedLinkError` on Android/desktop, and returns a failure result on iOS. Run `./gradlew :core:clean` after changing them.

On Linux x86_64 the desktop JAR ships several builds of the JNI library and `DesktopNativeLoader` picks the one that fits the machine at load time: `llama_jni` (AVX2 + FMA + F16C, every CPU since Haswell), `llama_jni_compat` (older CPUs such as Sandy Bridge, which would otherwise die with `SIGILL` in `ggml_cpu_init`), and, when built with `-Pllamatik.linux.vulkan=true` (needs `libvulkan-dev` and `glslc`), `llama_jni_vulkan` / `llama_jni_vulkan_compat` so `gpuLayers` actually offloads to the GPU. A Vulkan build is tried first and the loader falls back to the CPU build if `libvulkan.so.1` is missing; set `-Dllamatik.native.vulkan=false` (or `LLAMATIK_NATIVE_VULKAN=false`) to skip it. On a CPU that needs the compat build when none is bundled, loading fails with an `UnsatisfiedLinkError` instead of crashing the JVM.

On Android `arm64-v8a`, the CPU backend is built for several ARM feature levels and the best one the device supports is selected at load time; pass `-Pllamatik.android.cpuVariants=false` for a single baseline build. See `CONTRIBUTING.md` for details.

---

## 📜 License

This project uses a dual-license model:

| Component | License |
|---|---|
| Source code (Kotlin, Swift, C++, CMake, Gradle scripts) | [MIT License](./LICENSE) |
| Visual assets — logos, icons, illustrations, screenshots | [Proprietary](./LICENSE-assets) |

The source code is freely usable under the MIT License. The **Llamatik name and
logo are proprietary marks** owned by Ferran Pons and are not covered by the MIT
License. See [LICENSE-assets](./LICENSE-assets) for the full terms that apply to
all graphic files under `assets/`, `composeApp/src/commonMain/composeResources/drawable/`,
and `homepage/public/`.

Third-party native libraries bundled in the compiled artifact (llama.cpp,
whisper.cpp, stable-diffusion.cpp, ggml) are all MIT-licensed. See
[NOTICE](./NOTICE) for their copyright attributions.

---

Built with ❤️ for the Kotlin community.
