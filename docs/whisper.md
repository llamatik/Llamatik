# WhisperBridge: on-device speech-to-text

Reference for `WhisperBridge` in `com.llamatik:core` (whisper.cpp): offline transcription on Android, iOS, Desktop and WASM.

[← Back to the README](../README.md)

## Speech-to-Text (WhisperBridge)

WhisperBridge exposes a small, platform-friendly wrapper around whisper.cpp for on-device speech-to-text.

The workflow is:
1.	Download a Whisper ggml model (e.g. ggml-tiny-q8_0.bin) to local storage (the app does this for you).
2.	Initialize Whisper once with the local model path.
3.	Record audio to a WAV file and transcribe it.

## Whisper API surface

```kotlin
object WhisperBridge {
    /** Returns a platform-specific absolute path for the model filename. */
    fun getModelPath(modelFileName: String): String

    /** Loads the model at [modelPath]. Returns true if loaded. */
    fun initModel(modelPath: String): Boolean

    /**
     * Transcribes a WAV file and returns text.
     * Tip: record WAV as 16 kHz, mono, 16-bit PCM for best compatibility.
     *
     * @param initialPrompt Optional text prepended to the decoder input (up to 224 tokens).
     *   Use it to bias transcription toward domain-specific vocabulary (e.g. medical terms).
     */
    fun transcribeWav(wavPath: String, language: String? = null, initialPrompt: String? = null): String

    /**
     * Segment-aware transcription. Returns a JSON document with per-segment text,
     * start/end timestamps (milliseconds), speaker-turn flag, and the detected
     * language code. Shape:
     *
     * ```json
     * {"language":"de","segments":[
     *     {"text":"Guten Morgen.","t0":0,"t1":1200,"speaker_turn_next":false}
     * ]}
     * ```
     *
     * @param translate  `true` = translate audio to English (whisper's built-in
     *                   translate task). Default `false` = language-preserving.
     * @param diarize    `true` = enable tinydiarize speaker-turn detection. Only
     *                   meaningful with a `…-tdrz` model; leave `false` otherwise.
     */
    fun transcribeWavSegments(
        wavPath: String,
        language: String? = null,
        initialPrompt: String? = null,
        translate: Boolean = false,
        diarize: Boolean = false,
    ): String

    /** Frees native resources. */
    fun release()
}
```

#### Example

```kotlin
import com.llamatik.core.platform.WhisperBridge

val modelPath = WhisperBridge.getModelPath("ggml-tiny-q8_0.bin")

// 1) Init once (e.g. app start)
WhisperBridge.initModel(modelPath)

// 2) Record to a WAV file (16kHz mono PCM16) using your own recorder
val wavPath: String = "/path/to/recording.wav"

// 3) Transcribe
val text = WhisperBridge.transcribeWav(wavPath, language = null).trim()
println(text)

// 4) Optional: release on app shutdown
WhisperBridge.release()
```

**Note**: WhisperBridge expects a WAV file path. Llamatik’s app uses AudioRecorder + AudioPaths.tempWavPath() to generate the WAV before calling transcribeWav(...).

#### Segment-aware transcription

`transcribeWavSegments` returns a JSON document that exposes everything `transcribeWav` discards — per-segment timestamps, the auto-detected language, and (with a `-tdrz` model) speaker-turn boundaries.

```kotlin
import com.llamatik.core.platform.WhisperBridge
import kotlinx.serialization.json.*

WhisperBridge.initModel(modelPath)

val json = WhisperBridge.transcribeWavSegments(
    wavPath  = "/path/to/recording.wav",
    language = null,           // auto-detect
)
// {"language":"de","segments":[{"text":"Guten Morgen.","t0":0,"t1":1200,"speaker_turn_next":false},...]}

// Parse with kotlinx.serialization or any JSON library
val root     = Json.parseToJsonElement(json).jsonObject
val language = root["language"]?.jsonPrimitive?.content
val segments = root["segments"]!!.jsonArray
for (seg in segments) {
    val obj   = seg.jsonObject
    val text  = obj["text"]?.jsonPrimitive?.content
    val t0Ms  = obj["t0"]?.jsonPrimitive?.long   // start in milliseconds
    val t1Ms  = obj["t1"]?.jsonPrimitive?.long   // end in milliseconds
    val turn  = obj["speaker_turn_next"]?.jsonPrimitive?.boolean
    println("[$t0Ms–$t1Ms ms] $text  (speaker_turn=$turn)")
}
```

**Translate to English** — pass `translate = true` to get the English translation of the audio regardless of the spoken language:

```kotlin
val json = WhisperBridge.transcribeWavSegments(wavPath, translate = true)
```

**Speaker diarization** — pass `diarize = true` **only** with a tinydiarize (`…-tdrz`) model to get real `speaker_turn_next` boundaries:

```kotlin
val json = WhisperBridge.transcribeWavSegments(
    wavPath = wavPath,
    diarize = true,   // requires a …-tdrz model (e.g. small.en-tdrz)
)
```
