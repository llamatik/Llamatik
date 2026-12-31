# StableDiffusionBridge: on-device image and video generation

Reference for `StableDiffusionBridge` in `com.llamatik:core` (stable-diffusion.cpp): text-to-image, image-to-image, text-to-video, ControlNet and video upscaling.

[← Back to the README](../README.md)

## 🎨 Image Generation (StableDiffusionBridge)

Llamatik exposes Stable Diffusion through StableDiffusionBridge.

Workflow
1.	Download or bundle a Stable Diffusion model.
2.	Initialize once.
3.	Generate images from text prompts.

## Stable-Diffusion API surface

```kotlin
object StableDiffusionBridge {

    /** Returns absolute model path (copied from assets/bundle if needed). */
    fun getModelPath(modelFileName: String): String

    /**
     * Loads the Stable Diffusion model.
     * @param threads CPU threads to use; -1 lets the backend decide.
     */
    fun initModel(
        modelPath: String,
        threads: Int = -1,
        vaePath: String? = null,
        t5xxlPath: String? = null,
        clipVisionPath: String? = null,
    ): Boolean

    /**
     * Text-to-image generation. Returns raw RGBA pixels (width * height * 4 bytes).
     * Returns an empty array on failure.
     */
    fun txt2img(
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        seed: Long = -1L,
    ): ByteArray

    /**
     * Image-to-image generation. Starts from [initImageRgba] and steers it with [prompt].
     * [strength] controls how much the source image is preserved (0.0 = unchanged, 1.0 = ignored).
     * Returns raw RGBA pixels (width * height * 4 bytes). Returns an empty array on failure.
     */
    fun img2img(
        initImageRgba: ByteArray,
        initImageW: Int,
        initImageH: Int,
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        strength: Float = 0.75f,
        seed: Long = -1L,
    ): ByteArray

    /** Releases native resources. */
    fun release()

    /** Returns true if the loaded model supports video generation. */
    fun supportsVideoGeneration(): Boolean

    /**
     * Generates video frames. Returns a packed byte array:
     * 16-byte LE header [frameCount, width, height, fps] + frameCount*(width*height*4) RGBA bytes.
     * Empty array on failure.
     */
    fun txt2video(
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        videoFrames: Int = 16,
        fps: Int = 8,
        cfgScale: Float = 7.0f,
        seed: Long = -1L,
    ): ByteArray

    /**
     * Receives progress during txt2img / img2img / generateWithControl / txt2video.
     * Called synchronously on the generation thread. Pass null to clear. No-op on WASM.
     */
    fun setProgressListener(listener: SdProgressListener?)

    /** ControlNet hot-swap. Requires initModel first; never call during a generation. */
    fun loadControlNet(path: String): Boolean
    fun unloadControlNet(): Boolean
    fun hasControlNet(): Boolean

    /**
     * Image generation guided by a control image (RGBA, controlImageW * controlImageH * 4 bytes).
     * Requires a loaded ControlNet. Returns raw RGBA pixels, or an empty array on failure.
     */
    fun generateWithControl(
        controlImageRgba: ByteArray,
        controlImageW: Int,
        controlImageH: Int,
        controlType: SdControlType,
        prompt: String,
        negativePrompt: String? = null,
        width: Int = 512,
        height: Int = 512,
        steps: Int = 20,
        cfgScale: Float = 7.0f,
        controlStrength: Float = 0.9f,
        seed: Long = -1L,
    ): ByteArray
}
```

#### txt2img example

```kotlin
import com.llamatik.core.platform.StableDiffusionBridge

val modelPath = StableDiffusionBridge.getModelPath("dreamshaper.safetensors")
StableDiffusionBridge.initModel(modelPath, threads = 4)

val rgba = StableDiffusionBridge.txt2img(
    prompt = "A cyberpunk llama in neon Tokyo",
    negativePrompt = "blurry, low quality",
    width = 512,
    height = 512,
    steps = 20,
    cfgScale = 7.0f,
    seed = 42L,
)
// Convert rgba (ByteArray, width*height*4) to a platform Bitmap / UIImage / BufferedImage
```

#### img2img example

```kotlin
val sourceRgba: ByteArray = /* existing RGBA image bytes */

val rgba = StableDiffusionBridge.img2img(
    initImageRgba = sourceRgba,
    initImageW = 512,
    initImageH = 512,
    prompt = "The same scene as a watercolor painting",
    negativePrompt = "low quality",
    strength = 0.75f,
    seed = 42L,
)
```

#### txt2video example

```kotlin
// Check if video generation is supported by the loaded model
if (StableDiffusionBridge.supportsVideoGeneration()) {
    val raw = StableDiffusionBridge.txt2video(
        prompt = "A llama walking through a futuristic city",
        negativePrompt = "blurry, low quality",
        width = 512,
        height = 512,
        videoFrames = 16,
        fps = 8,
        cfgScale = 7.0f,
        seed = 42L,
    )
    // raw starts with a 16-byte LE header: frameCount, width, height, fps
    // followed by frameCount * width * height * 4 RGBA bytes
}
```

#### Progress example

```kotlin
StableDiffusionBridge.setProgressListener { p ->
    p.fraction?.let { updateProgressBar(it) }   // 0f..1f, null when the total is unknown
}
try {
    val rgba = StableDiffusionBridge.txt2img(prompt = "a lighthouse at dusk")
} finally {
    StableDiffusionBridge.setProgressListener(null)
}
```

#### ControlNet example

```kotlin
StableDiffusionBridge.initModel(modelPath)
StableDiffusionBridge.loadControlNet(controlNetPath)   // reload after every initModel

val rgba = StableDiffusionBridge.generateWithControl(
    controlImageRgba = edgesRgba,       // already preprocessed, e.g. an edge map for CANNY
    controlImageW = 512,
    controlImageH = 512,
    controlType = SdControlType.CANNY,
    prompt = "a modern glass house, golden hour",
)
```

#### Video upscaling (VideoUpscalerBridge)

`VideoUpscalerBridge` upscales a packed clip (the layout `txt2video` returns) and keeps its own native context. Not available on WASM.

```kotlin
VideoUpscalerBridge.initModel(upscalerModelPath, upscalerVaePath, upscaleFactor = 2)
val upscaled = VideoUpscalerBridge.upscale(packedBytes)   // background thread; empty array on failure
VideoUpscalerBridge.release()
```
