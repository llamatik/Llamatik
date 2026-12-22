package com.llamatik

import com.llamatik.status.ModelRegistry
import com.llamatik.util.respondResumableStream
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertTrue

/** The speed figures must be fed by a real streamed request going through the server's guard. */
class StreamThroughputRouteTest {

    @Test
    fun `a streamed request updates the host metrics`() = testApplication {
        ModelRegistry.reset()
        val config = LlamatikServerConfig()
        val seenLive = mutableListOf<Float>()
        application {
            installLlamatikServer(config)
            routing {
                post("/v1/generation/probe") {
                    call.respondResumableStream(onAbandon = {}) { cb ->
                        repeat(8) {
                            cb.onDelta("t")
                            seenLive += config.metrics.tokensPerSecond.value
                            Thread.sleep(25)
                        }
                        cb.onComplete()
                    }
                }
            }
        }

        val body = client.post("/v1/generation/probe") { header("X-Stream-Id", "probe") }.bodyAsText()
        assertTrue(body.contains("\"event\":\"done\""), body)
        assertTrue(seenLive.any { it > 0f }, "live speed was never above 0: $seenLive")
        assertTrue(config.metrics.lastTokensPerSecond.value > 0f, "no last speed recorded")
    }
}
