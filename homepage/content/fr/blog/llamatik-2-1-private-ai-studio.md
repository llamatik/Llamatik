---
title: "Llamatik 2.1 : un studio d'IA privé sur votre appareil"
date: 2026-12-31T00:00:00-05:00
description: "Llamatik 2.1 ajoute la génération de vidéo, des agents qui peuvent chercher sur le web si vous l'autorisez, des adaptateurs LoRA, des liens Hugging Face, des discussions plus rapides et le partage de votre appareil comme serveur. Sans oublier le nouveau Llamatik Coding Agent."
image: "images/blog/llamatik_2_1_blogpost_header.png"
image_alt: "Le logo lama de Llamatik sur une icône d'app, avec le texte « Llamatik 2.1 » et des icônes flottantes pour la vidéo, les étincelles, les calques, la recherche et un agent"
author: "Llamatik Team"
categories: ["Announcements"]
tags: ["Llamatik", "Release", "On-Device AI", "llama.cpp", "Agents", "LoRA", "Video", "Hugging Face", "Coding Agent"]
showDate: true
draft: false
---

Llamatik a commencé comme une façon de discuter avec un modèle qui vit sur votre téléphone. Avec la 2.1, c'est un studio d'IA privé : vous pouvez discuter, poser des questions sur des photos, dicter, générer des images et des vidéos, exécuter des agents et partager vos modèles avec vos autres appareils. Tout fonctionne toujours sur votre matériel, sans compte et sans cloud.

Llamatik 2.x est désormais une seule ligne consolidée. Les API sont celles documentées dans le README, et il n'y a rien à migrer entre les versions 2.x.

---

## Partagez cet appareil ou connectez-vous à un autre

Votre PC de jeu a la puissance. Votre téléphone, c'est vous qui l'avez.

Activez **Partager cet appareil** et Llamatik met vos modèles chargés à disposition des autres appareils de votre réseau local. Les hôtes Llamatik à proximité sont trouvés automatiquement avec mDNS, et chaque appareil doit être approuvé avant de pouvoir utiliser le vôtre.

- **Connexion à un serveur** depuis l'app : découverte, génération en streaming et avertissement clair avant de vous connecter
- **Streaming reprenable :** si vous perdez le Wi-Fi au milieu d'une réponse, l'app se reconnecte et continue
- **Android, ordinateur et iOS** peuvent héberger

Les connexions entre appareils se font pour l'instant en HTTP non chiffré : gardez-les sur des réseaux de confiance.

## Génération de vidéo

Décrivez une scène et obtenez un court clip. Les vidéos sont encodées en H.264 et enregistrées dans votre galerie, avec upscaling optionnel sur l'appareil. Les images et vidéos générées portent une mention **Généré par IA** et les fichiers contiennent des métadonnées de provenance. [PROVENANCE.md](https://github.com/llamatik/Llamatik/blob/main/PROVENANCE.md) décrit précisément ce qui est implémenté.

## Des agents qui peuvent chercher sur le web, uniquement si vous l'autorisez

Les agents peuvent désormais utiliser `web.search` et `web.fetch`. Les deux sont **facultatifs**, et l'app demande votre accord dans la discussion avant de les utiliser. L'agent planifie, appelle des outils, observe le résultat et continue, avec des permissions et un journal d'audit. Sur ordinateur, il peut aussi créer des événements de calendrier sous forme de fichiers `.ics`.

La recherche web est le seul moment où l'app communique avec internet pendant que vous discutez : elle est donc désactivée tant que vous ne dites pas le contraire.

## Adaptateurs LoRA

Chargez, empilez et changez à chaud des adaptateurs LoRA sur le modèle déjà chargé. Vous pouvez changer le style ou la spécialité d'un modèle sans en télécharger un nouveau.

## Ouvrez des modèles depuis des liens Hugging Face

Sur la page d'un modèle Hugging Face, **Use this model → Llamatik** ouvre l'app avec ce modèle prêt. Rien n'est téléchargé tant que vous ne confirmez pas dans l'app. Les liens sont `https://www.llamatik.com/open_from_hf?model=<owner/repo>` : sur Android et iOS, ils ouvrent l'app une fois le domaine vérifié, sinon une page web avec un bouton **Ouvrir dans Llamatik** et des liens de téléchargement. Consultez le [guide des liens profonds](https://github.com/llamatik/Llamatik/blob/main/docs/HUGGING_FACE_DEEP_LINKS.md) pour le format.

## Des discussions plus rapides

Le cache KV est désormais réutilisé d'un tour à l'autre, et les tours les plus anciens sont supprimés quand le contexte se remplit, au lieu de relire tout l'historique à chaque fois. Les longues conversations restent rapides.

## Une couche native plus solide

L'essentiel du travail de cette version se situe sous la surface. Le code natif autour de llama.cpp, whisper.cpp et stable-diffusion.cpp :

- libère les modèles avant la fin de la JVM sur macOS, au lieu de s'interrompre
- conserve le modèle actuel lorsque le chargement d'un nouveau échoue, pour le texte, les embeddings et la vision
- réessaie sur le CPU lorsque le GPU manque de mémoire pour le cache KV
- corrige un plantage de la génération d'images dû à des tailles de structures ggml incohérentes
- est vérifié avec AddressSanitizer, UBSan et la détection de fuites de macOS grâce à un banc de test natif

Elle repose aussi sur **llama.cpp 1.1.1** et **whisper.cpp 1.9.6**, tous deux en versionnage sémantique.

---

## Le Llamatik Coding Agent

En parallèle de l'app, nous annonçons le [Llamatik Coding Agent](https://github.com/llamatik/Llamatik-Coding-Agent), un projet open source distinct. Ce n'est pas la même chose que [Llamatik Code](https://plugins.jetbrains.com/plugin/31304), le plugin pour IntelliJ IDEA et Android Studio ([code source](https://github.com/llamatik/Llamatik-Code)) : le Coding Agent est un agent de programmation local-first que vous pouvez exécuter où vous travaillez.

Vous pouvez l'utiliser :

- **Dans votre terminal** avec `llamatik`, avec aperçu des diffs et approbation avant chaque modification ou commande
- **Dans votre éditeur** avec `llamatik-acp`, un agent Agent Client Protocol pour Zed, JetBrains, Neovim et d'autres clients ACP
- **Dans vos propres apps JVM** sous forme de bibliothèques sur Maven Central : `com.llamatik:agent-core` et `com.llamatik:agent-backends`

Il exécute un modèle GGUF dans le même processus, ou utilise un serveur Llamatik. Cela inclut l'app Llamatik avec **Partager cet appareil** activé : votre téléphone ou votre ordinateur peut ainsi être l'hôte de modèles de votre agent de programmation. Il est sous licence MIT, comme tout le reste.

---

## Obtenez-le

- **Android :** [Google Play](https://play.google.com/store/apps/details?id=com.llamatik.app.android)
- **iPhone et iPad :** l'App Store
- **Mac, Windows et Linux :** [llamatik.com/download](https://www.llamatik.com/download/)
- **Web :** ouvrez l'app web dans votre navigateur, sans installation
- **Développeurs :** le SDK est sur Maven Central. Ajoutez `com.llamatik:core`, `sdk` et `sdk-agent` selon vos besoins, et lisez le [README](https://github.com/llamatik/Llamatik)

Llamatik est gratuit et open source. Si vous trouvez un bug ou avez une idée, [ouvrez une issue](https://github.com/llamatik/Llamatik/issues) ou envoyez une pull request.
