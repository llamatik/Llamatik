---
title: "Llamatik 2.1: uno studio di IA privato sul tuo dispositivo"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 aggiunge la generazione di video, agenti che possono cercare sul web se lo consenti, adattatori LoRA, link di Hugging Face, chat più veloci e la possibilità di condividere il tuo dispositivo come server. In più, il nuovo Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "Il logo del lama di Llamatik su un'icona di app, con il testo «Llamatik 2.1» e icone fluttuanti per video, scintille, livelli, ricerca e un agente"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik è nato come modo per chattare con un modello che vive sul tuo telefono. Con la 2.1 è uno studio di IA privato: puoi chattare, fare domande sulle foto, dettare, generare immagini e video, eseguire agenti e condividere i tuoi modelli con gli altri dispositivi. Tutto continua a funzionare sul tuo hardware, senza account e senza cloud.

Llamatik 2.x è ora una linea unica e consolidata. Le API sono quelle documentate nel README e non c'è nulla da migrare tra le versioni 2.x.

---

## Condividi questo dispositivo o connettiti a un altro

Il tuo PC da gaming ha la potenza. Il tuo telefono ha te.

Attiva **Condividi questo dispositivo** e Llamatik mette i modelli caricati a disposizione degli altri dispositivi della tua rete locale. Gli host Llamatik vicini vengono trovati automaticamente con mDNS e ogni dispositivo deve essere approvato prima di poter usare il tuo.

- **Connettiti a un server** dall'app: rilevamento, generazione in streaming e un avviso chiaro prima di connetterti
- **Streaming riprendibile:** se perdi il Wi-Fi a metà risposta, l'app si riconnette e continua
- **Android, desktop e iOS** possono fare da host

Le connessioni tra dispositivi usano per ora HTTP non cifrato, quindi usale solo su reti di cui ti fidi.

## Generazione di video

Descrivi una scena e ottieni una breve clip. I video sono codificati in H.264 e salvati nella tua galleria, con upscaling opzionale sul dispositivo. Le immagini e i video generati hanno l'etichetta **Generato dall'IA** e i file contengono metadati di provenienza. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) descrive esattamente cosa è implementato.

## Agenti che possono cercare sul web, solo se lo consenti

Gli agenti ora possono usare `web.search` e `web.fetch`. Entrambi sono **facoltativi** e l'app chiede il tuo consenso nella chat prima di usarli. L'agente pianifica, chiama strumenti, osserva il risultato e prosegue, con permessi e registro di audit. Su desktop può anche creare eventi di calendario come file `.ics`.

La ricerca web è l'unico momento in cui l'app comunica con internet mentre chatti, quindi resta disattivata finché non decidi diversamente.

## Adattatori LoRA

Carica, impila e cambia al volo adattatori LoRA sul modello già caricato. Puoi cambiare lo stile o la specialità di un modello senza scaricarne uno nuovo.

## Apri i modelli dai link di Hugging Face

Nella pagina di un modello su Hugging Face, **Use this model → Llamatik** apre l'app con quel modello pronto. Non viene scaricato nulla finché non confermi nell'app. I link sono `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: su Android e iOS aprono l'app una volta verificato il dominio, altrimenti una pagina web con un pulsante **Apri in Llamatik** e link per il download. Consulta la [guida ai deep link](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) per il formato.

## Chat più veloci

La cache KV ora viene riutilizzata tra un turno e l'altro e, quando il contesto si riempie, vengono eliminati i turni più vecchi invece di rileggere ogni volta l'intera cronologia. Le conversazioni lunghe restano veloci.

## Un livello nativo più solido

Gran parte del lavoro di questa versione è sotto la superficie. Il codice nativo attorno a llama.cpp, whisper.cpp e stable-diffusion.cpp ora:

- libera i modelli prima che la JVM termini su macOS, invece di interrompersi
- mantiene il modello attuale se il caricamento di uno nuovo fallisce, per testo, embedding e visione
- riprova sulla CPU quando la GPU esaurisce la memoria per la cache KV
- corregge un arresto anomalo nella generazione di immagini causato da dimensioni di struct ggml non corrispondenti
- viene verificato con AddressSanitizer, UBSan e il controllo delle perdite di macOS tramite un banco di prova nativo

Si basa inoltre su **llama.cpp 1.1.1** e **whisper.cpp 1.9.6**, entrambi con versionamento semantico.

---

## Il Llamatik Coding Agent

Insieme all'app annunciamo il [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), un progetto open source separato. Non è la stessa cosa di [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), il plugin per IntelliJ IDEA e Android Studio ([codice sorgente](https://github.com/llamatik/Llamatik-Code)): il Coding Agent è un agente di programmazione local-first che puoi eseguire dove lavori.

Puoi usarlo:

- **Nel terminale** con `llamatik`, con anteprima dei diff e approvazione prima di ogni modifica o comando
- **Nel tuo editor** con `llamatik-acp`, un agente Agent Client Protocol per Zed, JetBrains, Neovim e altri client ACP
- **Nelle tue app JVM** come librerie su Maven Central: `com.llamatik:agent-core` e `com.llamatik:agent-backends`

Esegue un modello GGUF nello stesso processo oppure usa un server Llamatik. Questo include l'app Llamatik con **Condividi questo dispositivo** attivo, così il tuo telefono o desktop può fare da host dei modelli per il tuo agente di programmazione. Ha licenza MIT, come tutto il resto.

---

## Scaricalo

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone e iPad:** l'App Store
- **Mac, Windows e Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** apri l'app web nel browser, senza installare nulla
- **Sviluppatori:** l'SDK è su Maven Central. Aggiungi `com.llamatik:core`, `sdk` e `sdk-agent` secondo necessità e leggi il [README](https://github.com/llamatik/Llamatik)

Llamatik è gratuito e open source. Se trovi un bug o hai un'idea, [apri una issue](https://github.com/llamatik/Llamatik/issues) o invia una pull request.
