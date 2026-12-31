---
title: "Llamatik 2.1: un estudi d'IA privat al teu dispositiu"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 afegeix generació de vídeo, agents que poden cercar al web quan ho permets, adaptadors LoRA, enllaços de Hugging Face, xats més ràpids i la possibilitat de compartir el teu dispositiu com a servidor. I el nou Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "El logotip de la llama de Llamatik en una icona d'app, amb el text «Llamatik 2.1» i icones flotants de vídeo, espurnes, capes, cerca i un agent"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik va néixer com una manera de xatejar amb un model que viu al teu mòbil. Amb la 2.1 és un estudi d'IA privat: pots xatejar, preguntar sobre fotos, dictar, generar imatges i vídeo, executar agents i compartir els teus models amb els teus altres dispositius. Tot continua funcionant al teu maquinari, sense compte i sense núvol.

Llamatik 2.x és ara una única línia consolidada. Les API són les documentades al README i no hi ha res a migrar entre versions 2.x.

---

## Comparteix aquest dispositiu o connecta't a un altre

El teu PC gaming té la potència. El teu mòbil et té a tu.

Activa **Comparteix aquest dispositiu** i Llamatik serveix els teus models carregats a altres dispositius de la teva xarxa local. Els hosts de Llamatik propers es troben automàticament amb mDNS, i cada dispositiu ha de ser aprovat abans de poder fer servir el teu.

- **Connecta't a un servidor** des de l'app: descobriment, generació en streaming i un avís clar abans de connectar
- **Streaming reprenible:** si perds el Wi-Fi enmig d'una resposta, l'app es reconnecta i continua
- **Android, escriptori i iOS** poden fer d'amfitrió

Les connexions entre dispositius són, de moment, HTTP sense xifrar, així que fes-les servir només en xarxes de confiança.

## Generació de vídeo

Descriu una escena i obtén un clip curt. Els vídeos es codifiquen en H.264 i es desen a la teva galeria, amb escalat opcional al dispositiu. Les imatges i els vídeos generats porten una etiqueta **Generat per IA** i els fitxers inclouen metadades de procedència. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) descriu exactament què està implementat.

## Agents que poden cercar al web, només quan ho permets

Els agents ara poden fer servir `web.search` i `web.fetch`. Tots dos són **opcionals** i l'app demana el teu consentiment al xat abans d'utilitzar-los. L'agent planifica, crida eines, observa el resultat i continua, amb permisos i registre d'auditoria. A l'escriptori també pot crear esdeveniments de calendari com a fitxers `.ics`.

La cerca web és l'únic moment en què l'app es comunica amb internet mentre xategeu, així que està desactivada fins que tu ho decideixis.

## Adaptadors LoRA

Carrega, apila i canvia en calent adaptadors LoRA sobre el model ja carregat. Pots canviar l'estil o l'especialitat d'un model sense descarregar-ne un de nou.

## Obre models des d'enllaços de Hugging Face

A la pàgina d'un model de Hugging Face, **Use this model → Llamatik** obre l'app amb aquest model a punt. No es descarrega res fins que ho confirmes a l'app. Els enllaços són `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: a Android i iOS obren l'app un cop verificat el domini i, si no, una pàgina web amb un botó **Obre a Llamatik** i enllaços de descàrrega. Consulta la [guia d'enllaços profunds](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) per al format.

## Xats més ràpids

La memòria cau KV ara es reutilitza entre torns i, quan el context s'omple, s'eliminen els torns més antics en lloc de rellegir tot l'historial cada vegada. Les converses llargues continuen sent ràpides.

## Una capa nativa més sòlida

Gran part del treball d'aquesta versió és sota la superfície. El codi natiu al voltant de llama.cpp, whisper.cpp i stable-diffusion.cpp ara:

- allibera els models abans que la JVM acabi a macOS, en lloc d'avortar
- conserva el model actual quan falla la càrrega d'un de nou, per a text, embeddings i visió
- reintenta a la CPU quan la GPU es queda sense memòria per a la memòria cau KV
- corregeix un error en la generació d'imatges causat per mides d'estructures ggml que no coincidien
- es verifica amb AddressSanitizer, UBSan i la detecció de fuites de macOS mitjançant un banc de proves natiu

A més, es basa en **llama.cpp 1.1.1** i **whisper.cpp 1.9.6**, tots dos amb versionat semàntic.

---

## El Llamatik Coding Agent

Juntament amb l'app anunciem el [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), un projecte de codi obert independent. No és el mateix que [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), el plugin per a IntelliJ IDEA i Android Studio ([codi font](https://github.com/llamatik/Llamatik-Code)): el Coding Agent és un agent de programació local-first que pots executar allà on treballes.

Pots fer-lo servir:

- **Al terminal** amb `llamatik`, amb previsualització de diffs i aprovació abans de cada edició o ordre
- **A l'editor** amb `llamatik-acp`, un agent de l'Agent Client Protocol per a Zed, JetBrains, Neovim i altres clients ACP
- **A les teves pròpies apps JVM** com a biblioteques a Maven Central: `com.llamatik:agent-core` i `com.llamatik:agent-backends`

Executa un model GGUF al mateix procés o fa servir un servidor Llamatik. Això inclou l'app de Llamatik amb **Comparteix aquest dispositiu** activat, de manera que el teu mòbil o escriptori pot ser l'amfitrió de models del teu agent de programació. Té llicència MIT, com tota la resta.

---

## Aconsegueix-lo

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone i iPad:** l'App Store
- **Mac, Windows i Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** obre l'app web al navegador, sense instal·lar res
- **Desenvolupadors:** l'SDK és a Maven Central. Afegeix `com.llamatik:core`, `sdk` i `sdk-agent` segons necessitis i llegeix el [README](https://github.com/llamatik/Llamatik)

Llamatik és gratuït i de codi obert. Si trobes un error o tens una idea, [obre una issue](https://github.com/llamatik/Llamatik/issues) o envia un pull request.
