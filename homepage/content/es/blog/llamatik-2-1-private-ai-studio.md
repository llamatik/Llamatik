---
title: "Llamatik 2.1: un estudio de IA privado en tu dispositivo"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 añade generación de vídeo, agentes que pueden buscar en la web cuando lo permites, adaptadores LoRA, enlaces de Hugging Face, chats más rápidos y la posibilidad de compartir tu dispositivo como servidor. Y el nuevo Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "El logo de la llama de Llamatik en un icono de app, con el texto «Llamatik 2.1» e iconos flotantes de vídeo, destellos, capas, búsqueda y un agente"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik empezó como una forma de chatear con un modelo que vive en tu móvil. Con la 2.1 es un estudio de IA privado: puedes chatear, preguntar sobre fotos, dictar, generar imágenes y vídeo, ejecutar agentes y compartir tus modelos con tus otros dispositivos. Todo sigue ejecutándose en tu hardware, sin cuenta y sin nube.

Llamatik 2.x es ahora una única línea consolidada. Las API son las documentadas en el README y no hay nada que migrar entre versiones 2.x.

---

## Comparte este dispositivo o conéctate a otro

Tu PC gaming tiene la potencia. Tu móvil te tiene a ti.

Activa **Compartir este dispositivo** y Llamatik sirve tus modelos cargados a otros dispositivos de tu red local. Los hosts de Llamatik cercanos se encuentran automáticamente con mDNS y cada dispositivo debe ser aprobado antes de poder usar el tuyo.

- **Conéctate a un servidor** desde la app: descubrimiento, generación en streaming y una advertencia clara antes de conectar
- **Streaming reanudable:** si pierdes el Wi-Fi a mitad de una respuesta, la app se reconecta y continúa
- **Android, escritorio e iOS** pueden actuar como host

Las conexiones entre dispositivos son por ahora HTTP sin cifrar, así que úsalas solo en redes de confianza.

## Generación de vídeo

Describe una escena y obtén un clip corto. Los vídeos se codifican en H.264 y se guardan en tu galería, con escalado opcional en el dispositivo. Las imágenes y los vídeos generados llevan una etiqueta **Generado por IA** y los archivos incluyen metadatos de procedencia. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) describe exactamente qué está implementado.

## Agentes que pueden buscar en la web, solo cuando lo permites

Los agentes ahora pueden usar `web.search` y `web.fetch`. Ambas son **opcionales** y la app pide tu consentimiento en el chat antes de usarlas. El agente planifica, llama a herramientas, observa el resultado y continúa, con permisos y registro de auditoría. En escritorio también puede crear eventos de calendario como archivos `.ics`.

La búsqueda web es el único momento en que la app se comunica con internet mientras chateas, así que está desactivada hasta que tú lo decidas.

## Adaptadores LoRA

Carga, apila y cambia en caliente adaptadores LoRA sobre el modelo ya cargado. Puedes cambiar el estilo o la especialidad de un modelo sin descargar uno nuevo.

## Abre modelos desde enlaces de Hugging Face

En la página de un modelo de Hugging Face, **Use this model → Llamatik** abre la app con ese modelo listo. No se descarga nada hasta que lo confirmes en la app. Los enlaces son `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: en Android e iOS abren la app una vez verificado el dominio y, si no, una página web con un botón **Abrir en Llamatik** y enlaces de descarga. Consulta la [guía de enlaces profundos](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) para ver el formato.

## Chats más rápidos

La caché KV ahora se reutiliza entre turnos y, cuando el contexto se llena, se eliminan los turnos más antiguos en lugar de releer todo el historial cada vez. Las conversaciones largas siguen siendo rápidas.

## Una capa nativa más sólida

Gran parte del trabajo de esta versión está bajo la superficie. El código nativo que rodea llama.cpp, whisper.cpp y stable-diffusion.cpp ahora:

- libera los modelos antes de que la JVM termine en macOS, en lugar de abortar
- conserva el modelo actual si falla la carga de uno nuevo, para texto, embeddings y visión
- reintenta en la CPU cuando la GPU se queda sin memoria para la caché KV
- corrige un fallo en la generación de imágenes causado por tamaños de estructura ggml incompatibles
- se comprueba con AddressSanitizer, UBSan y la detección de fugas de macOS mediante un banco de pruebas nativo

Además se basa en **llama.cpp 1.1.1** y **whisper.cpp 1.9.6**, ambos con versionado semántico.

---

## El Llamatik Coding Agent

Junto con la app anunciamos el [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), un proyecto de código abierto independiente. No es lo mismo que [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), el plugin para IntelliJ IDEA y Android Studio ([código fuente](https://github.com/llamatik/Llamatik-Code)): el Coding Agent es un agente de programación local-first que puedes ejecutar donde trabajes.

Puedes usarlo:

- **En tu terminal** con `llamatik`, con vistas previas de diffs y aprobación antes de cada edición o comando
- **En tu editor** con `llamatik-acp`, un agente del Agent Client Protocol para Zed, JetBrains, Neovim y otros clientes ACP
- **En tus propias apps JVM** como librerías en Maven Central: `com.llamatik:agent-core` y `com.llamatik:agent-backends`

Ejecuta un modelo GGUF en el propio proceso o usa un servidor Llamatik. Eso incluye la app de Llamatik con **Compartir este dispositivo** activado, de modo que tu móvil o tu escritorio puede ser el host de modelos de tu agente de programación. Tiene licencia MIT, como todo lo demás.

---

## Consíguelo

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone e iPad:** la App Store
- **Mac, Windows y Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** abre la app web en tu navegador, sin instalar nada
- **Desarrolladores:** el SDK está en Maven Central. Añade `com.llamatik:core`, `sdk` y `sdk-agent` según lo necesites y lee el [README](https://github.com/llamatik/Llamatik)

Llamatik es gratuito y de código abierto. Si encuentras un error o tienes una idea, [abre una issue](https://github.com/llamatik/Llamatik/issues) o envía un pull request.
