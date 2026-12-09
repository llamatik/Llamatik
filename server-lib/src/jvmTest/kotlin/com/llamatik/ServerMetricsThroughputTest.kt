package com.llamatik

import com.llamatik.core.platform.GenStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerMetricsThroughputTest {

    private val sink = object : GenStream {
        val received = mutableListOf<String>()
        override fun onDelta(text: String) { received += text }
        override fun onComplete() {}
        override fun onError(message: String) {}
    }

    @Test
    fun `speed is live while generating and kept as last speed afterwards`() {
        val metrics = ServerMetrics()
        val stream = metrics.track(sink)

        repeat(5) {
            stream.onDelta("t")
            Thread.sleep(20)
        }
        assertTrue(metrics.tokensPerSecond.value > 0f, "live speed while generating")
        assertEquals(0f, metrics.lastTokensPerSecond.value)

        stream.onComplete()
        assertEquals(0f, metrics.tokensPerSecond.value)
        assertTrue(metrics.lastTokensPerSecond.value in 10f..80f, "got ${metrics.lastTokensPerSecond.value}")
        assertEquals(5, sink.received.size)
    }

    @Test
    fun `a generation with a single chunk leaves the last speed untouched`() {
        val metrics = ServerMetrics()
        val stream = metrics.track(sink)
        stream.onDelta("t")
        stream.end()
        assertEquals(0f, metrics.lastTokensPerSecond.value)
        assertEquals(0f, metrics.tokensPerSecond.value)
    }
}
