package com.llamatik.app.feature.deeplink

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopLinkRelayTest {

    private val directory: File = Files.createTempDirectory("llamatik-relay").toFile()
    private val relays = mutableListOf<DesktopLinkRelay>()

    private fun relay() = DesktopLinkRelay(directory).also { relays += it }

    @AfterTest
    fun cleanUp() {
        relays.forEach { it.release() }
        directory.deleteRecursively()
    }

    private val link = "llamatik://open_from_hf?model=Qwen/Qwen3-4B-GGUF&file=Qwen3-4B-Q4_K_M.gguf"

    @Test
    fun `only one process is the running instance`() {
        val first = relay()
        val second = relay()
        assertTrue(first.acquirePrimary())
        assertTrue(first.acquirePrimary(), "asking again is fine")
        assertFalse(second.acquirePrimary(), "another Llamatik is already running")

        // When the first one ends, the next launch becomes the running instance.
        first.release()
        assertTrue(second.acquirePrimary())
    }

    @Test
    fun `a link forwarded by a second launch reaches the running app`() {
        val running = relay()
        assertTrue(running.acquirePrimary())
        val received = CopyOnWriteArrayList<String>()
        val arrived = CountDownLatch(1)
        running.listen { received += it; arrived.countDown() }

        // The second launch (Windows or Linux start a new process with the link as an argument).
        relay().forward(link)

        assertTrue(arrived.await(5, TimeUnit.SECONDS), "the running app never got the link")
        assertEquals(listOf(link), received.toList())
        // It is consumed, not left behind to be delivered again.
        assertTrue(File(directory, "links").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `links left while the app was starting are delivered when it listens`() {
        relay().apply { forward(link); forward("llamatik://open_from_hf?model=a/b") }

        val received = CopyOnWriteArrayList<String>()
        relay().listen { received += it }

        assertEquals(setOf(link, "llamatik://open_from_hf?model=a/b"), received.toSet())
    }

    @Test
    fun `a link nobody collected for a while is not acted on`() {
        relay().forward(link)
        File(directory, "links").listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 10 * 60_000L) }

        val received = CopyOnWriteArrayList<String>()
        relay().listen { received += it }

        assertTrue(received.isEmpty())
        assertTrue(File(directory, "links").listFiles().orEmpty().isEmpty(), "and it is cleaned up")
    }

    @Test
    fun `half written links are never read`() {
        File(directory, "links").mkdirs()
        // forward() writes to .tmp and moves it into place; a .tmp file is not a link yet.
        File(directory, "links/x.tmp").writeText("llamatik://open_from_hf?model=a/")
        val received = CopyOnWriteArrayList<String>()
        relay().listen { received += it }
        assertTrue(received.isEmpty())
    }

    @Test
    fun `the link is found in the command line`() {
        assertEquals(link, DesktopLinkRelay.linkFrom(arrayOf("--flag", link)))
        assertEquals(link.replace("llamatik", "LLAMATIK"), DesktopLinkRelay.linkFrom(arrayOf(link.replace("llamatik", "LLAMATIK"))))
        assertNull(DesktopLinkRelay.linkFrom(emptyArray()))
        assertNull(DesktopLinkRelay.linkFrom(arrayOf("https://example.com", "--help")))
    }
}
