---
title: "Llamatik 2.1：你设备上的私密 AI 工作室"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 新增视频生成、经你允许才会搜索网页的智能体、LoRA 适配器、Hugging Face 链接、更快的聊天，以及把你的设备共享为服务器的能力。还有全新的 Llamatik Coding Agent。"
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "应用图标上的 Llamatik 羊驼标志，配有文字“Llamatik 2.1”，周围悬浮着视频、星光、图层、搜索和智能体图标"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik 最初只是让你与手机上的模型聊天。到了 2.1，它是一个私密的 AI 工作室：你可以聊天、就照片提问、语音听写、生成图像和视频、运行智能体，并把你的模型共享给其他设备。一切依然运行在你自己的硬件上，没有账号，也没有云端。

Llamatik 2.x 现在是一条统一的产品线。API 以 README 中的文档为准，2.x 各版本之间无需任何迁移。

---

## 共享此设备，或连接到另一台设备

你的游戏电脑有算力，你的手机有你。

开启**共享此设备**，Llamatik 就会把你已加载的模型提供给本地网络中的其他设备。附近的 Llamatik 主机会通过 mDNS 自动发现，每台设备都需要先获得批准才能使用你的设备。

- 在应用中**连接到服务器**：自动发现、流式生成，并在连接前给出清晰的警告
- **可恢复的流式传输：**如果回答到一半时 Wi-Fi 断开，应用会重新连接并继续
- **Android、桌面和 iOS** 都可以作为主机

设备之间的连接目前使用未加密的 HTTP，请只在你信任的网络中使用。

## 视频生成

描述一个场景，就能得到一段短视频。视频以 H.264 编码并保存到你的相册，还可选在设备上放大画质。生成的图像和视频带有**AI 生成**标识，文件中包含来源元数据。[PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) 准确描述了已实现的内容。

## 只有在你允许时才会搜索网页的智能体

智能体现在可以使用 `web.search` 和 `web.fetch`。两者都是**可选**的，应用会在聊天中先征求你的同意再使用。智能体会规划、调用工具、观察结果并继续，并带有权限和审计日志。在桌面端，它还可以把日历事件创建为 `.ics` 文件。

网页搜索是应用在你聊天时唯一会访问互联网的地方，所以在你明确开启之前它是关闭的。

## LoRA 适配器

在已加载的模型上加载、叠加并即时切换 LoRA 适配器。无需下载新模型，就能改变模型的风格或专长。

## 从 Hugging Face 链接打开模型

在 Hugging Face 的模型页面上，**Use this model → Llamatik** 会打开应用并准备好该模型。在你于应用中确认之前，不会下载任何内容。链接形如 `https://www.llamatik.com/open_from_hf?model=<owner/repo>`：域名验证通过后，在 Android 和 iOS 上会直接打开应用，否则会打开带有**在 Llamatik 中打开**按钮和下载链接的网页。格式请参阅[深度链接指南](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md)。

## 更快的聊天

KV 缓存现在会在多轮之间复用，上下文写满时会淘汰最早的轮次，而不是每次都重新读取整个历史。长对话依然流畅。

## 更扎实的原生层

这个版本的大部分工作都在表面之下。围绕 llama.cpp、whisper.cpp 和 stable-diffusion.cpp 的原生代码现在：

- 在 macOS 上于 JVM 退出前释放模型，而不是直接中止
- 当新模型加载失败时保留当前模型，适用于文本、嵌入和视觉
- 当 GPU 没有足够内存存放 KV 缓存时，改用 CPU 重试
- 修复了因 ggml 结构体大小不一致而导致的图像生成崩溃
- 通过原生测试工具，使用 AddressSanitizer、UBSan 和 macOS 泄漏检查进行验证

它同时基于采用语义化版本的 **llama.cpp 1.1.1** 和 **whisper.cpp 1.9.6**。

---

## Llamatik Coding Agent

除了应用之外，我们还发布了 [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent)，这是一个独立的开源项目。它与 [Llamatik Code](https://plugins.jetbrains.com/plugin/31304)（适用于 IntelliJ IDEA 和 Android Studio 的插件，[源代码](https://github.com/llamatik/Llamatik-Code)）不是同一个东西：Coding Agent 是一个本地优先的编程智能体，你可以在任何工作环境中运行它。

你可以这样使用它：

- **在终端中**使用 `llamatik`，每次编辑或执行命令前都有差异预览和确认
- **在编辑器中**使用 `llamatik-acp`，这是适用于 Zed、JetBrains、Neovim 及其他 ACP 客户端的 Agent Client Protocol 智能体
- **在你自己的 JVM 应用中**，作为 Maven Central 上的库：`com.llamatik:agent-core` 和 `com.llamatik:agent-backends`

它可以在进程内运行 GGUF 模型，也可以使用 Llamatik 服务器。这包括开启了**共享此设备**的 Llamatik 应用，因此你的手机或桌面可以成为编程智能体的模型主机。它与其他所有项目一样采用 MIT 许可证。

---

## 获取

- **Android：**[Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone 和 iPad：**App Store
- **Mac、Windows 和 Linux：**[llamatik.com/download](https://www.llamatik.com/download/)
- **网页：**在浏览器中打开网页版，无需安装
- **开发者：**SDK 位于 Maven Central。按需添加 `com.llamatik:core`、`sdk` 和 `sdk-agent`，并阅读 [README](https://github.com/llamatik/Llamatik)

Llamatik 免费且开源。如果你发现了错误或有想法，请[提交 issue](https://github.com/llamatik/Llamatik/issues)或发送 pull request。
