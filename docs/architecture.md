# Llamatik architecture and modules

How the Llamatik Gradle modules depend on each other and what each one publishes.

[← Back to the README](../README.md)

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
