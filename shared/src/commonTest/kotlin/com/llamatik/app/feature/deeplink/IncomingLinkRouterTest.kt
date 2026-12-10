package com.llamatik.app.feature.deeplink

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

class IncomingLinkRouterTest {

    private class ManualClock : TimeSource {
        var nowMs = 0L
        override fun markNow(): TimeMark = object : TimeMark {
            private val startedAt = nowMs
            override fun elapsedNow() = (nowMs - startedAt).milliseconds
        }
    }

    private val clock = ManualClock()
    private val router = IncomingLinkRouter(duplicateWindow = 3.seconds, clock = clock)

    private val link = "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf"
    private val request = HuggingFaceModelImportRequest("Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf")

    @Test
    fun `a link that arrives before anything is listening is not lost`() = runTest {
        // The app is still starting: nobody collects yet.
        assertTrue(router.handle(link))
        assertTrue(router.handle("llamatik://open_from_hf?model=a/b"))

        // The UI is ready.
        val received = router.events.take(2).toList()
        assertEquals(IncomingLink.ImportFromHuggingFace(request), received[0])
        assertEquals(IncomingLink.ImportFromHuggingFace(HuggingFaceModelImportRequest("a/b")), received[1])
    }

    @Test
    fun `the same link twice in a row counts once`() = runTest {
        assertTrue(router.handle(link))
        clock.nowMs += 500
        assertFalse(router.handle(link), "a repeat within the window is dropped")

        clock.nowMs += 5_000
        assertTrue(router.handle(link), "after the window the same link is a new request")

        val received = router.events.take(2).toList()
        assertEquals(2, received.size)
    }

    @Test
    fun `different links in a row are all delivered`() = runTest {
        assertTrue(router.handle("llamatik://open_from_hf?model=a/b"))
        assertTrue(router.handle("llamatik://open_from_hf?model=a/c"))
        assertTrue(router.handle("llamatik://open_from_hf?model=a/b"), "a/b again, but not straight after itself")
        assertEquals(3, router.events.take(3).toList().size)
    }

    @Test
    fun `the same repository with another file is another request`() = runTest {
        assertTrue(router.handle("llamatik://open_from_hf?model=a/b"))
        assertTrue(router.handle("llamatik://open_from_hf?model=a/b&file=x.gguf"))
        assertEquals(2, router.events.take(2).toList().size)
    }

    @Test
    fun `a refused link is reported, never dropped silently, and never throws`() = runTest {
        assertTrue(router.handle("llamatik://open_from_hf?model=../etc"))
        assertTrue(router.handle("not a link at all"))
        val first = assertIs<IncomingLink.Invalid>(router.events.first())
        assertEquals(LinkRejection.InvalidModel, first.reason)
    }
}
