<p align="center">
  <img src="assets/llamatik-new-logo.png" alt="Llamatik Logo" width="150"/>
</p>

<h1 align="center">Llamatik: on-device AI SDK for Kotlin Multiplatform</h1>

<p align="center">
  <b>Run LLMs (llama.cpp), speech-to-text (Whisper) and image generation (Stable Diffusion) locally on Android, iOS, Desktop and WASM — with a single Kotlin API.</b>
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

Llamatik 2.x is built around a clean, UI-agnostic, publishable SDK and an Agent Framework for building agentic AI applications in Kotlin. See **[docs/sdk-and-agents.md](docs/sdk-and-agents.md)** for the SDK module, `Assistant` facade, `Agent { }` DSL and Agent Platform runtime.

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

<img src="assets/androidScreenshots/phoneScreenshot3.png" alt="Llamatik app running a local LLM chat on Android" height="368px" align="right" />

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

<a href="https://play.google.com/store/apps/details?id=com.llamatik.app.android"><img src="assets/google-play-button.png" alt="Get Llamatik on Google Play" width="200px"/></a>
<a href="https://apple.co/3Md7EIh"><img src="assets/app-store-button.png" alt="Download Llamatik on the App Store" width="200px"/></a>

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

Llamatik is a set of layered Gradle modules: `:core` (native engines) ← `:sdk` (chat, RAG, agents) ← `:sdk-agent` (agent runtime), plus `:server-lib` and `:host` for serving models over the network. Each module only depends on the ones below it. See **[docs/architecture.md](docs/architecture.md)** for the diagram and the module table.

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

> The low-level `LlamaBridge` API lives in `com.llamatik:core`. For higher-level chat, agents, and RAG, use `com.llamatik:sdk` (see [docs/sdk-and-agents.md](docs/sdk-and-agents.md)).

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

## 📚 Documentation & API reference

Full guides live on **[docs.llamatik.com](https://docs.llamatik.com)**. The Kotlin API references for each bridge are in this repository:

| Topic | What it covers |
|---|---|
| [LlamaBridge — LLM inference](docs/llama-bridge.md) | Generation and streaming, generation parameters, KV cache sessions, concurrent sessions, context window management, MTP, LoRA adapters, model metadata, chat templates |
| [WhisperBridge — speech-to-text](docs/whisper.md) | Offline transcription, segments and timestamps, translation, speaker turns |
| [StableDiffusionBridge — image & video generation](docs/image-generation.md) | txt2img, img2img, txt2video, ControlNet, progress, video upscaling |
| [MultimodalBridge — vision (VLM)](docs/multimodal.md) | Image analysis with SmolVLM, LLaVA and other vision-language models |
| [SDK, Assistant & Agent Framework](docs/sdk-and-agents.md) | `Agent { }` DSL, memory, tools, workflows, `AgentRuntime` |
| [Server, remote inference & Share this device](docs/server.md) | Llamatik Server, connecting the app to a server, sharing your models with other devices |
| [Architecture](docs/architecture.md) | Module layout and dependencies |
| [Hugging Face deep links](docs/HUGGING_FACE_DEEP_LINKS.md) · [Unsloth → Llamatik](docs/UNSLOTH_TO_LLAMATIK.md) | Open models from Hugging Face; use LoRA adapters trained with Unsloth |

### Speech-to-text in a few lines

```kotlin
val modelPath = WhisperBridge.getModelPath("ggml-tiny-q8_0.bin")
WhisperBridge.initModel(modelPath)
val text = WhisperBridge.transcribeWav("/path/to/recording.wav") // 16 kHz mono WAV
```

Image generation and vision follow the same pattern: `initModel(...)`, then call the bridge. See the references above.

## ❓ FAQ

**Does Llamatik work offline?** Yes. Inference runs on the device and no network is needed once a model is downloaded. Connecting to a Llamatik Server is optional.

**Which platforms are supported?** Android (API 26+), iOS (16.6+), Desktop (JVM 21+) and WASM, from one Kotlin Multiplatform API.

**Which models can I run?** Any GGUF model supported by llama.cpp (Llama, Qwen, Gemma, Phi, SmolVLM and more), Whisper ggml models for speech-to-text, and Stable Diffusion models for images and video.

**Do I need Python or a server?** No. Everything runs natively; no Python runtime or backend is required.

**Is it free?** The source code is MIT licensed. See [License](#-license).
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

Native builds are CPU-only except on macOS (Metal). GPU backends (Vulkan, CUDA), leaving out Whisper or Stable Diffusion for a smaller binary, and the Linux/Android CPU variants are covered in **[docs/building-from-source.md](docs/building-from-source.md)** and `CONTRIBUTING.md`.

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
