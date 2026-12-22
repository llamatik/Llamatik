package com.llamatik

import com.llamatik.core.platform.GenStream
import io.ktor.util.AttributeKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeSource

const val API_VERSION = "/v1"

/** Groups of endpoints a host can enable. */
enum class ServerFeature { TEXT, EMBEDDINGS, WHISPER, IMAGE, VIDEO, VISION }

/**
 * Configuration for [installLlamatikServer].
 *
 * The standalone server maps environment variables onto this; the Llamatik app builds it in code.
 *
 * @property features endpoint groups that are served. Disabled groups answer `404`.
 * @property allowAdminEndpoints when false, endpoints that change host state (model init / release /
 *   shutdown, generation params, KV-session save/load, MTP) answer `403`. An embedding host that
 *   shares *its own* loaded models must keep this false so a remote client cannot unload them.
 * @property modelsDir / [sessionsDir] filesystem containment for caller-supplied paths
 *   (see [com.llamatik.util.PathValidator]); `null` keeps the environment-derived defaults.
 * @property isBusy returns true while the host itself is using the inference bridge; inference
 *   requests then get `503` + `Retry-After` instead of interleaving with the host's own generation.
 * @property pairing when set, every endpoint except `GET /` and `/v1/pairing/{id}` requires a
 *   per-device bearer token issued after the host approves the device.
 * @property metrics live request counters, updated for every request.
 */
class LlamatikServerConfig(
    val features: Set<ServerFeature> = ServerFeature.entries.toSet(),
    val allowAdminEndpoints: Boolean = true,
    val modelsDir: String? = null,
    val sessionsDir: String? = null,
    val isBusy: () -> Boolean = { false },
    val pairing: PairingManager? = null,
    val metrics: ServerMetrics = ServerMetrics(),
)

/** Lets a route reach the serving host's [ServerMetrics] (set by the guard for every request). */
internal val ServerMetricsKey = AttributeKey<ServerMetrics>("llamatik.server.metrics")

/** Live request counters and generation speed for a hosting UI. */
class ServerMetrics {
    private val _active = MutableStateFlow(0)
    private val _total = MutableStateFlow(0L)
    private val _tokensPerSecond = MutableStateFlow(0f)
    private val _lastTokensPerSecond = MutableStateFlow(0f)
    val activeRequests: StateFlow<Int> get() = _active
    val totalRequests: StateFlow<Long> get() = _total

    /** Speed of the generation running right now, in tokens (stream chunks) per second; 0 when idle. */
    val tokensPerSecond: StateFlow<Float> get() = _tokensPerSecond

    /** Average speed of the most recent generation that produced output; 0 until one has. */
    val lastTokensPerSecond: StateFlow<Float> get() = _lastTokensPerSecond

    internal fun started() {
        _active.value += 1
        _total.value += 1
    }

    internal fun finished() {
        _active.value -= 1
    }

    /**
     * Wraps [target] so the chunks of one streamed generation feed the speed figures. Timing starts at
     * the first chunk, so prompt processing does not count. The wrapper is used from the single
     * thread that runs the generation.
     */
    internal fun track(target: GenStream): TrackedStream = TrackedStream(target)

    internal inner class TrackedStream(private val target: GenStream) : GenStream {
        private var firstChunk = TimeSource.Monotonic.markNow()
        private var lastChunk = firstChunk
        private var chunks = 0
        private var smoothed = 0.0

        override fun onDelta(text: String) {
            val now = TimeSource.Monotonic.markNow()
            if (chunks == 0) {
                firstChunk = now
            } else {
                val seconds = (now - lastChunk).inWholeNanoseconds / NANOS_PER_SECOND
                if (seconds > 0) {
                    val instant = 1.0 / seconds
                    smoothed = if (smoothed == 0.0) instant else smoothed * (1 - SMOOTHING) + instant * SMOOTHING
                    _tokensPerSecond.value = smoothed.toFloat()
                }
            }
            lastChunk = now
            chunks++
            target.onDelta(text)
        }

        override fun onComplete() {
            end()
            target.onComplete()
        }

        override fun onError(message: String) {
            end()
            target.onError(message)
        }

        /**
         * Finishes the measurement. Safe to call more than once and from both the terminal callback and
         * the generation function returning: a bridge that returns before it finishes simply starts a
         * new measurement with its next chunk.
         */
        fun end() {
            _tokensPerSecond.value = 0f
            val seconds = (lastChunk - firstChunk).inWholeNanoseconds / NANOS_PER_SECOND
            if (chunks > 1 && seconds > 0) _lastTokensPerSecond.value = ((chunks - 1) / seconds).toFloat()
            chunks = 0
            smoothed = 0.0
        }
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val SMOOTHING = 0.2
    }
}
