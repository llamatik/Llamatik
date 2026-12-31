# Llamatik Server, connecting the app to a server, and Share this device

Run inference on another machine, or share the models on this device with your other devices.

[← Back to the README](../README.md)

## 🧑‍💻 Backend Usage

The Llamatik backend server is now maintained in a dedicated repository.

👉 Llamatik Server Repository
[https://github.com/llamatik/Llamatik-Server](https://github.com/llamatik/Llamatik-Server)

Visit the repository for full setup instructions, configuration options, and usage details.

## Connecting the app to a server

The Llamatik app can use a Llamatik Server for generation, with or without a local model:

- **Settings → Connect to Server**: add a server manually by IP and port, or scan the local network (Llamatik Server advertises itself via mDNS as `_llamatik._tcp`); saved servers can be reconnected in one tap.
- Capability chips show what the server has loaded (text, image, vision, video, audio).
- Chat works with only a server connected; responses are streamed, and a dropped connection mid-response is resumed automatically (the server replays what you missed) instead of switching to the local model.
- A status dot in the chat toolbar shows the server state: green (online), yellow (reachable but no text model), red (unreachable).
- If the server stays unreachable after several reconnect attempts or has no text model, the app falls back to local generation.

> **Security note:** server connections are currently **not encrypted**. The app warns you before connecting. Be careful about what you send and avoid sharing passwords or sensitive information. Encrypted and unencrypted modes will both be supported in the future.

Details: https://docs.llamatik.com/guides/connecting-to-a-server/

## Share this device

The app can also act as a server for your other Llamatik devices. Turn on **Settings → Share this device** to let other devices on the network send prompts to this one and use the models you have loaded.

- Supported on **Android** (foreground service), **Desktop** and **iOS** (foreground only). Web (Wasm) cannot host.
- Shares text generation and embeddings. Admin endpoints are disabled for remote clients, and a busy host answers `503 Retry-After`.
- **Each device must be approved by you** before it can connect; approvals persist and can be revoked.
- Settings shows how many devices are connected under the row (and whether the host is generating for them), and the chat toolbar shows a share icon: grey (nobody connected), green with a count (connected), pulsing orange (generating for another device).

> **Security note:** traffic between devices is **not encrypted**. Only approve devices you trust on a network you trust.

Details: https://docs.llamatik.com/guides/share-this-device/
