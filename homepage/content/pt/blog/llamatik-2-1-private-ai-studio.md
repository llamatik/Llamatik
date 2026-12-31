---
title: "Llamatik 2.1: um estúdio de IA privado no seu dispositivo"
date: 2026-12-31T00:00:00-05:00
description: "O Llamatik 2.1 traz geração de vídeo, agentes que podem pesquisar na web quando você permite, adaptadores LoRA, links do Hugging Face, conversas mais rápidas e a possibilidade de compartilhar seu dispositivo como servidor. Além do novo Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "O logotipo da lhama do Llamatik em um ícone de app, com o texto “Llamatik 2.1” e ícones flutuantes de vídeo, brilhos, camadas, busca e um agente"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

O Llamatik começou como uma forma de conversar com um modelo que vive no seu celular. Com a 2.1, ele é um estúdio de IA privado: você pode conversar, perguntar sobre fotos, ditar, gerar imagens e vídeo, executar agentes e compartilhar seus modelos com seus outros dispositivos. Tudo continua rodando no seu hardware, sem conta e sem nuvem.

O Llamatik 2.x agora é uma linha única e consolidada. As APIs são as documentadas no README e não há nada a migrar entre versões 2.x.

---

## Compartilhe este dispositivo ou conecte-se a outro

O seu PC gamer tem a potência. O seu celular tem você.

Ative **Compartilhar este dispositivo** e o Llamatik disponibiliza seus modelos carregados para outros dispositivos da sua rede local. Os hosts Llamatik próximos são encontrados automaticamente com mDNS, e cada dispositivo precisa ser aprovado antes de poder usar o seu.

- **Conecte-se a um servidor** pelo app: descoberta, geração em streaming e um aviso claro antes de conectar
- **Streaming retomável:** se o Wi-Fi cair no meio de uma resposta, o app reconecta e continua
- **Android, desktop e iOS** podem atuar como host

As conexões entre dispositivos usam, por enquanto, HTTP sem criptografia, então mantenha-as em redes de confiança.

## Geração de vídeo

Descreva uma cena e receba um clipe curto. Os vídeos são codificados em H.264 e salvos na sua galeria, com ampliação opcional no dispositivo. Imagens e vídeos gerados têm o rótulo **Gerado por IA** e os arquivos levam metadados de procedência. O [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) descreve exatamente o que está implementado.

## Agentes que podem pesquisar na web, só quando você permite

Os agentes agora podem usar `web.search` e `web.fetch`. Ambos são **opcionais**, e o app pede seu consentimento no chat antes de usá-los. O agente planeja, chama ferramentas, observa o resultado e continua, com permissões e registro de auditoria. No desktop ele também pode criar eventos de calendário como arquivos `.ics`.

A pesquisa na web é o único momento em que o app fala com a internet enquanto você conversa, por isso fica desativada até você dizer o contrário.

## Adaptadores LoRA

Carregue, empilhe e troque adaptadores LoRA em tempo real no modelo que já está carregado. Você pode mudar o estilo ou a especialidade de um modelo sem baixar outro.

## Abra modelos a partir de links do Hugging Face

Na página de um modelo do Hugging Face, **Use this model → Llamatik** abre o app com esse modelo pronto. Nada é baixado até você confirmar no app. Os links são `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: no Android e no iOS eles abrem o app assim que o domínio for verificado e, caso contrário, uma página web com um botão **Abrir no Llamatik** e links de download. Veja o [guia de deep links](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) para o formato.

## Conversas mais rápidas

O cache KV agora é reutilizado entre os turnos, e os turnos mais antigos são removidos quando o contexto enche, em vez de reler todo o histórico a cada vez. Conversas longas continuam rápidas.

## Uma camada nativa mais sólida

A maior parte do trabalho desta versão está por baixo da superfície. O código nativo em torno do llama.cpp, whisper.cpp e stable-diffusion.cpp agora:

- libera os modelos antes de a JVM encerrar no macOS, em vez de abortar
- mantém o modelo atual quando o carregamento de um novo falha, para texto, embeddings e visão
- tenta novamente na CPU quando a GPU fica sem memória para o cache KV
- corrige uma falha na geração de imagens causada por tamanhos de struct do ggml incompatíveis
- é verificado com AddressSanitizer, UBSan e a detecção de vazamentos do macOS por meio de um banco de testes nativo

Ele também se baseia no **llama.cpp 1.1.1** e no **whisper.cpp 1.9.6**, ambos com versionamento semântico.

---

## O Llamatik Coding Agent

Junto com o app, anunciamos o [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), um projeto open source separado. Ele não é a mesma coisa que o [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), o plugin para IntelliJ IDEA e Android Studio ([código-fonte](https://github.com/llamatik/Llamatik-Code)): o Coding Agent é um agente de programação local-first que você pode executar onde trabalha.

Você pode usá-lo:

- **No seu terminal** com `llamatik`, com prévia de diffs e aprovação antes de cada edição ou comando
- **No seu editor** com `llamatik-acp`, um agente Agent Client Protocol para Zed, JetBrains, Neovim e outros clientes ACP
- **Nos seus próprios apps JVM** como bibliotecas no Maven Central: `com.llamatik:agent-core` e `com.llamatik:agent-backends`

Ele executa um modelo GGUF no próprio processo ou usa um servidor Llamatik. Isso inclui o app Llamatik com **Compartilhar este dispositivo** ativado, de modo que seu celular ou desktop pode ser o host de modelos do seu agente de programação. Ele usa a licença MIT, como todo o resto.

---

## Baixe

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone e iPad:** a App Store
- **Mac, Windows e Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** abra o app web no navegador, sem instalar nada
- **Desenvolvedores:** o SDK está no Maven Central. Adicione `com.llamatik:core`, `sdk` e `sdk-agent` conforme precisar e leia o [README](https://github.com/llamatik/Llamatik)

O Llamatik é gratuito e open source. Se encontrar um bug ou tiver uma ideia, [abra uma issue](https://github.com/llamatik/Llamatik/issues) ou envie um pull request.
