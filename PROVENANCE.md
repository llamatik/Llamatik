# AI-generated content provenance

Llamatik produces AI-generated text, images and video. This document describes how that content is identified as AI-generated, in the app and for library users. It describes what is implemented; it is not a statement of legal compliance.

## What the Llamatik app does

| Surface | Behaviour |
|---|---|
| Chat (assistant text, images, video) | Assistant messages show a small **AI generated** label with an info dialog. User messages never show it. |
| Onboarding | The "Run models on your device" page states that generated content is AI-generated and may be inaccurate. |
| Saved images | The **Save image** action writes a PNG with embedded provenance metadata to the gallery (Android, iOS) or `~/Pictures/Llamatik` (Desktop). Web: not supported. |
| Saved videos | Saved MP4 files carry the same provenance on Android, iOS and Desktop (`~/Movies/Llamatik`, H.264 via JCodec). On Web the video is recorded with the browser's MediaRecorder and downloaded: MP4 in Chrome/Safari (provenance embedded), WebM in Firefox (**no provenance**). |

No visible watermark is burned into images or video.

## Mechanism: XMP metadata (not C2PA)

Provenance is written locally, at the export boundary, as an XMP packet. It does not depend on stable-diffusion.cpp. The implementation is in `:core`, package `com.llamatik.core.provenance`:

- `GeneratedContentProvenance`: the statement (content type, generator, engine, model name, timestamp, version).
- `ContentProvenanceWriter`: the interface for writers. `DefaultContentProvenanceWriter` is the built-in one. A signed C2PA writer can be added later as another implementation without changing callers.
- `GeneratedContentExporter`: the library entry point (`encodePng`, `apply`).
- `ContentProvenanceReader`: reads the metadata back.
- `PngEncoder`: a dependency-free RGBA→PNG encoder. It uses stored (uncompressed) deflate blocks, so files are larger than typical PNGs.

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
| WebM | **No** | Web fallback when the browser cannot record MP4 (e.g. Firefox); saved without provenance |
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

## Verifying a file

```
exiftool -XMP:all image.png        # shows DigitalSourceType and llamatik:* tags
```

`exiftool` (or any XMP-aware tool) will show `trainedAlgorithmicMedia` for Llamatik-saved images.
