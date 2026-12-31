---
title: "Llamatik 2.1：デバイス上のプライベートAIスタジオ"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1では、動画生成、許可したときだけWeb検索するエージェント、LoRAアダプター、Hugging Faceリンク、より速いチャット、デバイスをサーバーとして共有する機能が加わります。新しいLlamatik Coding Agentも登場します。"
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "アプリアイコン上のLlamatikのラマのロゴと、「Llamatik 2.1」の文字、動画・きらめき・レイヤー・検索・エージェントの浮遊アイコン"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatikは、スマホの中にあるモデルとチャットするための仕組みとして始まりました。2.1では、プライベートなAIスタジオになりました。チャット、写真についての質問、音声入力、画像と動画の生成、エージェントの実行、他のデバイスとのモデル共有ができます。すべてこれまでどおりあなたのハードウェア上で動き、アカウントもクラウドも不要です。

Llamatik 2.xは、ひとつに統合されたラインになりました。APIはREADMEに記載されているものが基準で、2.x同士の間で移行は必要ありません。

---

## このデバイスを共有する、または別のデバイスに接続する

ゲーミングPCにはパワーがあります。スマホにはあなたがいます。

**このデバイスを共有**をオンにすると、Llamatikは読み込み済みのモデルをローカルネットワーク上の他のデバイスに提供します。近くのLlamatikホストはmDNSで自動的に見つかり、各デバイスはあなたのデバイスを使う前に承認が必要です。

- アプリから**サーバーに接続**：探索、ストリーミング生成、接続前の明確な警告
- **再開できるストリーミング：**回答の途中でWi-Fiが切れても、アプリが再接続して続きから再開
- **Android、デスクトップ、iOS**がホストになれます

デバイス間の接続は現在、暗号化されていないHTTPです。信頼できるネットワークでのみ使ってください。

## 動画生成

シーンを説明すると、短いクリップが得られます。動画はH.264でエンコードされてギャラリーに保存され、デバイス上でのアップスケールも任意で使えます。生成された画像と動画には**AI生成**のラベルが付き、ファイルには出自のメタデータが含まれます。実装されている内容は[PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md)に正確にまとめています。

## 許可したときだけWebを検索できるエージェント

エージェントが`web.search`と`web.fetch`を使えるようになりました。どちらも**オプトイン**で、使う前にアプリがチャットであなたの同意を求めます。エージェントは計画し、ツールを呼び出し、結果を確認して先へ進みます。権限管理と監査ログも備えています。デスクトップでは、カレンダーの予定を`.ics`ファイルとして作成することもできます。

Web検索は、チャット中にアプリがインターネットと通信する唯一の場面なので、あなたがオンにするまでオフのままです。

## LoRAアダプター

すでに読み込んであるモデルに、LoRAアダプターを読み込み、重ね、その場で切り替えられます。新しいモデルをダウンロードしなくても、モデルのスタイルや得意分野を変えられます。

## Hugging Faceのリンクからモデルを開く

Hugging Faceのモデルページで**Use this model → Llamatik**を選ぶと、そのモデルを準備した状態でアプリが開きます。アプリで確認するまで、何もダウンロードされません。リンクは`https://www.llamatik.com/open_from_hf?model=<owner/repo>`の形式です。AndroidとiOSではドメインの検証後にアプリが開き、それ以外では**Llamatikで開く**ボタンとダウンロードリンクのあるWebページが表示されます。形式は[ディープリンクガイド](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md)をご覧ください。

## より速いチャット

KVキャッシュがターンをまたいで再利用されるようになり、コンテキストがいっぱいになると、毎回すべての履歴を読み直すのではなく、古いターンから順に破棄されます。長い会話も速いままです。

## より堅牢なネイティブ層

このリリースの作業の大半は、表からは見えない部分にあります。llama.cpp、whisper.cpp、stable-diffusion.cppまわりのネイティブコードは、次のようになりました。

- macOSでJVMが終了する前にモデルを解放し、異常終了しないようにしました
- 新しいモデルの読み込みに失敗しても現在のモデルを保持します（テキスト、埋め込み、ビジョン）
- GPUのメモリがKVキャッシュに足りないときはCPUで再試行します
- ggmlの構造体サイズの不一致による画像生成のクラッシュを修正しました
- ネイティブのテストハーネスで、AddressSanitizer、UBSan、macOSのリークチェックによる検証を行っています

また、セマンティックバージョニングを採用した**llama.cpp 1.1.1**と**whisper.cpp 1.9.6**をベースにしています。

---

## Llamatik Coding Agent

アプリと合わせて、独立したオープンソースプロジェクト[Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent)も発表します。これは、IntelliJ IDEAとAndroid Studio向けプラグインの[Llamatik Code](https://plugins.jetbrains.com/plugin/31304)（[ソースコード](https://github.com/llamatik/Llamatik-Code)）とは別のものです。Coding Agentは、作業する場所ならどこでも動かせる、ローカルファーストのコーディングエージェントです。

次のように使えます。

- **ターミナルで**`llamatik`を使う：編集やコマンドの前に差分プレビューと承認
- **エディターで**`llamatik-acp`を使う：Zed、JetBrains、Neovimなどの ACP クライアント向けのAgent Client Protocolエージェント
- **自分のJVMアプリで**ライブラリとして使う：Maven Central上の`com.llamatik:agent-core`と`com.llamatik:agent-backends`

GGUFモデルを同一プロセス内で実行するか、Llamatikサーバーを使います。**このデバイスを共有**をオンにしたLlamatikアプリも含まれるため、スマホやデスクトップをコーディングエージェントのモデルホストにできます。他のすべてと同じく、MITライセンスです。

---

## 入手する

- **Android：**[Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhoneとiPad：**App Store
- **Mac、Windows、Linux：**[llamatik.com/download](https://www.llamatik.com/download/)
- **Web：**ブラウザでWebアプリを開くだけ。インストール不要
- **開発者：**SDKはMaven Centralにあります。必要に応じて`com.llamatik:core`、`sdk`、`sdk-agent`を追加し、[README](https://github.com/llamatik/Llamatik)をご覧ください

Llamatikは無料のオープンソースです。バグを見つけたり、アイデアがあったりしたら、[issueを作成](https://github.com/llamatik/Llamatik/issues)するか、プルリクエストを送ってください。
