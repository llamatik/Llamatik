# AI-generated content provenance

Llamatik produces AI-generated text, images and video. This document describes how that content is identified as AI-generated, in the app and for library users. It describes what is implemented; it is not a statement of legal compliance.

## What the Llamatik app does

| Surface | Behaviour |
|---|---|
| Chat (assistant text, images, video) | Assistant messages show a small **AI generated** label with an info dialog. User messages never show it. |
| Onboarding | The "Run models on your device" page states that generated content is AI-generated and may be inaccurate. |
| Copied text | **Copy** on an assistant message appends a disclosure line (`— AI generated`, localized) to prose. Plain text cannot carry XMP, so the marker is visible and easy to delete. Code, commands, JSON/XML, bare URLs and short one-line values are copied unchanged so they paste intact (a heuristic: `TextProvenance.looksLikeMachineText`). User messages are never changed. |
| Agent clipboard and share | The agent's `clipboard.copy` copies **verbatim** (it is used for commands and snippets). `share.content` and the share action mark prose the same way as Copy. |
| Info dialog | Tapping the **AI generated** label explains that responses are AI-generated and that saved images and videos include AI-generated metadata (model name and time, never the prompt). |
| Saved images | The **Save image** action writes a PNG with embedded provenance metadata to the gallery (Android, iOS) or `~/Pictures/Llamatik` (Desktop). On Web the PNG is downloaded through the browser, byte for byte. |
| Saved videos | Saved MP4 files carry the same provenance on Android, iOS and Desktop (`~/Movies/Llamatik`, H.264 via JCodec). On Web the video is recorded with the browser's MediaRecorder and downloaded: MP4 in Chrome/Safari (XMP embedded), WebM in Firefox (a Matroska `Tags` element carrying the same XMP packet). |

### Visible label (optional)

**Settings → Visible AI label** (on by default; the user can turn it off) burns a small "AI GENERATED" badge into the bottom-right corner of saved images and videos. Unlike XMP it survives re-encoding and metadata stripping. The badge is drawn with a built-in pixel font, so it is always the English text `AI GENERATED`, whatever the app language. It is applied to images saved from generated pixels and to every frame of saved videos; it is not applied to an image that only exists as an already-encoded PNG, and not on images too small to hold it. XMP metadata is written whether or not this is on.

## Mechanism: XMP metadata (not C2PA)

Provenance is written locally, at the export boundary, as an XMP packet. It does not depend on stable-diffusion.cpp. The implementation is in `:core`, package `com.llamatik.core.provenance`:

- `GeneratedContentProvenance`: the statement (content type, generator, engine, model name, timestamp, version).
- `ContentProvenanceWriter`: the interface for writers. `DefaultContentProvenanceWriter` is the built-in one. A signed C2PA writer can be added later as another implementation without changing callers.
- `GeneratedContentExporter`: the library entry point (`encodePng`, `apply`).
- `ContentProvenanceReader`: reads the metadata back.
- `PngEncoder`: a dependency-free RGBA→PNG encoder. It filters rows and compresses them with a built-in DEFLATE (LZ77 + dynamic Huffman), so it behaves the same on every platform without a platform zlib. Compression is modest compared with zlib at its highest level, but far smaller than uncompressed.

### Guarantees and limits

- The metadata is **machine-readable** (XMP, `Iptc4xmpExt:DigitalSourceType = trainedAlgorithmicMedia`, `llamatik:AIGenerated = True`).
- It is **not cryptographically signed and not tamper-evident**. Anyone can remove or edit it, and many platforms strip metadata when re-encoding or uploading.
- It is **not a C2PA Content Credential**. C2PA needs signing keys and a native library (c2pa-rs), whose binary-size and key-management cost has not been accepted yet. The abstraction is ready for it.

### Supported formats

| Format | Provenance | Notes |
|---|---|---|
| PNG | Yes | `iTXt` chunk `XML:com.adobe.xmp`, plus a `tEXt` chunk `llamatik:ai-generated` |
| JPEG | Writer supported | XMP in an APP1 segment. The app does not currently export JPEG. |
| MP4 | Yes | Top-level Adobe XMP `uuid` box appended after muxing |
| WebP | **No** | Not supported; the writer reports a failure |
| WebM | Yes | Web fallback when the browser cannot record MP4 (e.g. Firefox). A Matroska `Tags` element appended at the end of the file holds a `llamatik:ai-generated` tag and the XMP packet as an `XMP` tag. Other tools may not display it the way they show XMP |
| Others | **No** | |

If embedding fails, the content is still saved unchanged. The failure is logged by error type only.

### Included

Content type, `AI generated = true`, generator (`Llamatik`), engine (`stable-diffusion.cpp`), model display name when known, generation timestamp (UTC), format version.

### Deliberately not included

The prompt or negative prompt, seed or generation settings, file paths, device or user identifiers, location, and any network or analytics data. Nothing is uploaded and no service is contacted.

## Library usage

```kotlin
val rgba = StableDiffusionBridge.txt2img(prompt = "a lighthouse at dusk")

val encoded = GeneratedContentExporter.encodePng(
    rgba, width = 512, height = 512,
    provenance = GeneratedContentProvenance(
        contentType = GeneratedContentType.IMAGE,
        engine = "stable-diffusion.cpp",
        modelName = "my-model",
    ),
)
saveToFile(encoded.bytes)                  // PNG with embedded provenance
if (!encoded.provenanceApplied) { /* encoded.provenanceError explains why */ }
```

The library never applies provenance automatically: `StableDiffusionBridge` still returns raw RGBA. Provenance is applied by the Llamatik app at export, and by library users calling `GeneratedContentExporter`. This keeps the public API unchanged.

## Llamatik Server

`POST /v1/stablediffusion/txt2img` and `/img2img` return a PNG with the provenance already embedded by default (`"format": "png"`); the response includes `mimeType` and `provenanceApplied`. Send `"format": "rgba"` to opt out and receive raw pixels with no metadata, for example when you mark the image yourself. Video responses stay raw frames.

## SDK (`Assistant`)

Images generated by `Assistant` (`generateImage`, `imageToImage`, `generateImageWithControl`) are stored in `ConversationMessage.imagePng` as a PNG that **already carries the AI-generated metadata**; `imageRgba` is `null`. Decode the PNG for display, and pass it as the encoded input when chaining into `imageToImage` or ControlNet. Set `assistant.visibleAiLabel = true` (off by default in the SDK; the app turns it on by default) before generating to also draw the visible badge; it cannot be added to a PNG afterwards.

When text or images leave your app, use the export helpers:

- `ConversationMessage.textForExport()`: assistant text with the disclosure line, the user's own text unchanged.
- `ConversationMessage.imageForExport(modelName, visibleLabel)`: the marked PNG (returned as is if already marked, never marked twice), or `null` if there is no image. `visibleLabel` only applies to messages you build from raw `imageRgba`.

This is a breaking change from earlier versions, which stored raw RGBA: see [MIGRATION.md](MIGRATION.md).

## Integrators: your own obligations

Llamatik marks what it exports. If you publish AI-generated content, you may have duties of your own under EU AI Act Article 50(4): deployers must disclose deepfakes, and AI-generated text published to inform the public on matters of public interest. Keep the marking in place, do not strip it, and add the disclosure your use case requires. Seek legal advice for your product.

## Verifying a file

```
exiftool -XMP:all image.png        # shows DigitalSourceType and llamatik:* tags
```

`exiftool` (or any XMP-aware tool) will show `trainedAlgorithmicMedia` for Llamatik-saved images.
