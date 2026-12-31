---
title: "Llamatik 2.1: ein privates KI-Studio auf deinem Gerät"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 bringt Videogenerierung, Agenten, die auf Wunsch im Web suchen, LoRA-Adapter, Hugging-Face-Links, schnellere Chats und die Möglichkeit, dein Gerät als Server freizugeben. Dazu der neue Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "Das Llamatik-Lama-Logo als App-Symbol mit dem Text „Llamatik 2.1“ und schwebenden Symbolen für Video, Funken, Ebenen, Suche und einen Agenten"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik hat als Möglichkeit begonnen, mit einem Modell zu chatten, das auf deinem Handy lebt. Mit 2.1 ist es ein privates KI-Studio: Du kannst chatten, Fragen zu Fotos stellen, diktieren, Bilder und Videos erzeugen, Agenten ausführen und deine Modelle mit deinen anderen Geräten teilen. Alles läuft weiterhin auf deiner Hardware, ohne Konto und ohne Cloud.

Llamatik 2.x ist jetzt eine einheitliche Linie. Die APIs sind die im README dokumentierten, und zwischen 2.x-Versionen muss nichts migriert werden.

---

## Dieses Gerät teilen oder mit einem anderen verbinden

Dein Gaming-PC hat die Leistung. Dein Handy hat dich.

Schalte **Dieses Gerät teilen** ein, und Llamatik stellt deine geladenen Modelle anderen Geräten in deinem lokalen Netzwerk bereit. Llamatik-Hosts in der Nähe werden automatisch per mDNS gefunden, und jedes Gerät muss freigegeben werden, bevor es deines nutzen kann.

- **Mit einem Server verbinden** direkt aus der App: Erkennung, gestreamte Generierung und eine klare Warnung vor dem Verbinden
- **Fortsetzbares Streaming:** Wenn das WLAN mitten in einer Antwort wegfällt, verbindet sich die App neu und macht weiter
- **Android, Desktop und iOS** können hosten

Verbindungen zwischen Geräten laufen derzeit über unverschlüsseltes HTTP, nutze sie daher nur in Netzwerken, denen du vertraust.

## Videogenerierung

Beschreibe eine Szene und erhalte einen kurzen Clip. Videos werden als H.264 kodiert und in deiner Galerie gespeichert, optional mit Upscaling auf dem Gerät. Erzeugte Bilder und Videos tragen die Kennzeichnung **KI-generiert**, und die Dateien enthalten Herkunftsmetadaten. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) beschreibt genau, was umgesetzt ist.

## Agenten, die im Web suchen können, nur wenn du es erlaubst

Agenten können jetzt `web.search` und `web.fetch` nutzen. Beides ist **optional**, und die App holt im Chat deine Zustimmung ein, bevor sie es verwendet. Der Agent plant, ruft Tools auf, beobachtet das Ergebnis und macht weiter, mit Berechtigungen und Audit-Protokoll. Auf dem Desktop kann er außerdem Kalendereinträge als `.ics`-Dateien erstellen.

Die Websuche ist die einzige Stelle, an der die App während des Chats mit dem Internet spricht, daher ist sie aus, bis du etwas anderes festlegst.

## LoRA-Adapter

Lade, stapele und wechsle LoRA-Adapter im laufenden Betrieb auf dem bereits geladenen Modell. So änderst du Stil oder Spezialgebiet eines Modells, ohne ein neues herunterzuladen.

## Modelle über Hugging-Face-Links öffnen

Auf einer Hugging-Face-Modellseite öffnet **Use this model → Llamatik** die App mit diesem Modell. Es wird nichts heruntergeladen, bevor du es in der App bestätigst. Die Links lauten `https://www.llamatik.com/open_from_hf?model=<owner/repo>`: Auf Android und iOS öffnen sie die App, sobald die Domain verifiziert ist, andernfalls eine Webseite mit einer Schaltfläche **In Llamatik öffnen** und Download-Links. Das Format findest du im [Deep-Link-Leitfaden](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md).

## Schnellere Chats

Der KV-Cache wird jetzt über mehrere Runden wiederverwendet, und die ältesten Runden werden entfernt, wenn der Kontext voll ist, statt jedes Mal den gesamten Verlauf neu zu lesen. Lange Unterhaltungen bleiben schnell.

## Eine stabilere native Schicht

Der größte Teil der Arbeit in diesem Release liegt unter der Oberfläche. Der native Code rund um llama.cpp, whisper.cpp und stable-diffusion.cpp:

- gibt Modelle unter macOS frei, bevor die JVM beendet wird, statt abzubrechen
- behält das aktuelle Modell, wenn ein neues nicht geladen werden kann, für Text, Embeddings und Vision
- versucht es auf der CPU erneut, wenn der GPU für den KV-Cache der Speicher ausgeht
- behebt einen Absturz bei der Bilderzeugung durch nicht übereinstimmende ggml-Strukturgrößen
- wird mit AddressSanitizer, UBSan und der macOS-Leckprüfung über ein natives Testgerüst geprüft

Außerdem basiert es auf **llama.cpp 1.1.1** und **whisper.cpp 1.9.6**, beide mit semantischer Versionierung.

---

## Der Llamatik Coding Agent

Neben der App kündigen wir den [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent) an, ein eigenständiges Open-Source-Projekt. Er ist nicht dasselbe wie [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), das Plugin für IntelliJ IDEA und Android Studio ([Quellcode](https://github.com/llamatik/Llamatik-Code)): Der Coding Agent ist ein Local-first-Coding-Agent, den du überall ausführen kannst, wo du arbeitest.

Du kannst ihn nutzen:

- **In deinem Terminal** mit `llamatik`, mit Diff-Vorschau und Freigabe vor jeder Änderung oder jedem Befehl
- **In deinem Editor** mit `llamatik-acp`, einem Agent-Client-Protocol-Agenten für Zed, JetBrains, Neovim und andere ACP-Clients
- **In deinen eigenen JVM-Apps** als Bibliotheken auf Maven Central: `com.llamatik:agent-core` und `com.llamatik:agent-backends`

Er führt ein GGUF-Modell im selben Prozess aus oder nutzt einen Llamatik-Server. Dazu gehört auch die Llamatik-App mit eingeschaltetem **Dieses Gerät teilen**, sodass dein Handy oder Desktop der Modell-Host für deinen Coding Agent sein kann. Er steht unter der MIT-Lizenz, wie alles andere.

---

## Jetzt holen

- **Android:** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone und iPad:** der App Store
- **Mac, Windows und Linux:** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web:** öffne die Web-App im Browser, ohne Installation
- **Entwickler:** Das SDK ist auf Maven Central. Füge `com.llamatik:core`, `sdk` und `sdk-agent` nach Bedarf hinzu und lies das [README](https://github.com/llamatik/Llamatik)

Llamatik ist kostenlos und Open Source. Wenn du einen Fehler findest oder eine Idee hast, [eröffne ein Issue](https://github.com/llamatik/Llamatik/issues) oder sende einen Pull Request.
