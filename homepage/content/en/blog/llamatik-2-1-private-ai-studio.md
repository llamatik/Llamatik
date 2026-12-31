---
title: "Llamatik 2.1: A Private AI Studio on Your Device"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 adds video generation, agents that can search the web when you allow it, LoRA adapters, Hugging Face links, faster chats and the ability to share your device as a server. Plus the new Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "The Llamatik llama logo on an app icon, with the text “Llamatik 2.1” and floating icons for video, sparkles, layers, search and an agent"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik started as a way to chat with a model that lives on your phone. With 2.1 it is a private AI studio: you can chat, ask about photos, dictate, generate images and video, run agents, and share your models with your other devices. Everything still runs on your hardware, with no account and no cloud.

Llamatik 2.x is now one consolidated line. The APIs are the ones documented in the README, and there is nothing to migrate between 2.x releases.

---

## Share this device, or connect to another one

Your gaming PC has the horsepower. Your phone has you.

Turn on **Share this device** and Llamatik serves your loaded models to other devices on your local network. Nearby Llamatik hosts are found automatically with mDNS, and each device has to be approved before it can use yours.

- **Connect to a server** from the app: discovery, streamed generation, and a clear warning before you connect
- **Resumable streaming:** if you drop off Wi-Fi in the middle of an answer, the app reconnects and continues
- **Android, desktop and iOS** can host

Connections between devices are currently plain HTTP, so keep them on networks you trust.

## Video generation

Describe a scene and get a short clip. Videos are encoded to H.264 and saved to your gallery, with optional on-device upscaling. Generated images and video carry an **AI generated** label, and the files carry provenance metadata. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) describes exactly what is implemented.

## Agents that can search the web, only when you allow it

Agents can now use `web.search` and `web.fetch`. Both are **opt-in**, and the app asks for your consent in the chat before it uses them. The agent plans, calls tools, observes the result and keeps going, with permissions and an audit log. On desktop it can also create calendar entries as `.ics` files.

Web search is the one place where the app talks to the internet while you chat, so it is off until you say otherwise.

## LoRA adapters

Load, stack and hot-swap LoRA adapters on the model that is already loaded. You can change the style or the specialty of a model without downloading a new one.

## Open models from Hugging Face links

On a Hugging Face model page, **Use this model → Llamatik** opens the app with that model ready. Nothing is downloaded until you confirm in the app. The links are `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: on Android and iOS they open the app once the domain is verified, and otherwise a web page with an **Open in Llamatik** button and download links. See the [deep link guide](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) for the format.

## Faster chats

The KV cache is now reused across turns, and the oldest turns are evicted when the context fills up, instead of re-reading the whole history every time. Long conversations stay quick.

## A more solid native layer

Most of the work in this release is below the surface. The native glue around llama.cpp, whisper.cpp and stable-diffusion.cpp now:

- frees models before the JVM exits on macOS, instead of aborting
- keeps the current model when a new one fails to load, for text, embeddings and vision
- retries on the CPU when the GPU runs out of memory for the KV cache
- fixes an image generation crash caused by mismatched ggml struct sizes
- is checked under AddressSanitizer, UBSan and macOS leak checks with a native test harness

It also builds on **llama.cpp 1.1.1** and **whisper.cpp 1.9.6**, both with semantic versioning.

---

## The Llamatik Coding Agent

Alongside the app we are announcing the [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), a separate open-source project. It is not the same thing as [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), the plugin for IntelliJ IDEA and Android Studio ([source](https://github.com/llamatik/Llamatik-Code)): the Coding Agent is a local-first coding agent that you can run wherever you work.

You can use it:

- **In your terminal** with `llamatik`, with diff previews and approval before every edit or command
- **In your editor** with `llamatik-acp`, an Agent Client Protocol agent for Zed, JetBrains, Neovim and other ACP clients
- **In your own JVM apps** as libraries on Maven Central: `com.llamatik:agent-core` and `com.llamatik:agent-backends`

It runs a GGUF model in-process, or uses a Llamatik server. That includes the Llamatik app with **Share this device** turned on, so your phone or desktop can be the model host for your coding agent. It is MIT licensed, like everything else.

---

## Get it

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone and iPad:** the App Store
- **Mac, Windows and Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** open the web app in your browser, no install
- **Developers:** the SDK is on Maven Central. Add `com.llamatik:core`, `sdk` and `sdk-agent` as you need them, and read the [README](https://github.com/llamatik/Llamatik)

Llamatik is free and open source. If you find a bug or have an idea, [open an issue](https://github.com/llamatik/Llamatik/issues) or send a pull request.
