package com.llamatik.app.feature.deeplink

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.awt.Desktop
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Gets `llamatik://` links to the running desktop app.
 *
 * - **macOS** tells the running app about a link with an "open URI" event, so no second process is started;
 *   [installOpenUriHandler] receives it.
 * - **Windows and Linux** start a new process with the link as an argument. That process asks [acquirePrimary]
 *   whether another Llamatik is running; if one is, it [forward]s the link and exits, and the running app
 *   gets it from [listen]. Without this, every link would open a second copy of the app and a second model
 *   in memory.
 *
 * "Is another one running" is an exclusive lock on a file in [directory], which the system releases when
 * the process ends, so a crash cannot leave a stale lock. A forwarded link is a small file in `links/`,
 * moved into place only once complete; the running app reads it, deletes it, and ignores any that are old.
 *
 * Nothing here trusts the link: it is passed on as text to [IncomingLinks], which validates it.
 */
class DesktopLinkRelay(
    private val directory: File = File(System.getProperty("user.home") ?: ".", ".llamatik"),
) {
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    private val linksDirectory get() = File(directory, "links")

    private val _arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when a link was delivered, so the window can come to the front. */
    val arrived: SharedFlow<Unit> = _arrived

    /** True when this process is now the running instance (or already was); false when another one is. */
    @Synchronized
    fun acquirePrimary(): Boolean {
        if (lock?.isValid == true) return true
        directory.mkdirs()
        val file = File(directory, "instance.lock").toPath()
        val opened = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val acquired = try {
            opened.tryLock()
        } catch (e: OverlappingFileLockException) {
            null // held by this very process through another relay
        }
        if (acquired == null) {
            opened.close()
            return false
        }
        channel = opened
        lock = acquired
        return true
    }

    /** Lets go of "the running instance". The system does this itself when the process ends. */
    @Synchronized
    fun release() {
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }

    /** Hands [link] to the running instance. */
    fun forward(link: String) {
        linksDirectory.mkdirs()
        val name = UUID.randomUUID().toString()
        val partial = File(linksDirectory, "$name.tmp").toPath()
        val complete = File(linksDirectory, "$name.link").toPath()
        Files.write(partial, link.toByteArray(Charsets.UTF_8))
        try {
            Files.move(partial, complete, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(partial, complete, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Delivers links forwarded by other processes to [onLink], including any that were left while this app
     * was starting. Runs on a background thread until the process ends.
     */
    fun listen(onLink: (String) -> Unit) {
        linksDirectory.mkdirs()
        deliverPending(onLink)
        val watcher = linksDirectory.toPath().fileSystem.newWatchService()
        linksDirectory.toPath().register(watcher, StandardWatchEventKinds.ENTRY_CREATE)
        thread(name = "llamatik-link-relay", isDaemon = true) {
            while (true) {
                val key = try {
                    watcher.take()
                } catch (e: InterruptedException) {
                    return@thread
                }
                key.pollEvents()
                deliverPending(onLink)
                if (!key.reset()) return@thread
            }
        }
    }

    /** The macOS "open URI" event: delivered to the running app, and queued by the system until this is set. */
    fun installOpenUriHandler(onLink: (String) -> Unit) {
        if (!Desktop.isDesktopSupported()) return
        val desktop = Desktop.getDesktop()
        if (desktop.isSupported(Desktop.Action.APP_OPEN_URI)) {
            desktop.setOpenURIHandler { event ->
                onLink(event.uri.toString())
                _arrived.tryEmit(Unit)
            }
        }
    }

    private fun deliverPending(onLink: (String) -> Unit) {
        val files = linksDirectory.listFiles { file -> file.extension == "link" } ?: return
        val now = System.currentTimeMillis()
        for (file in files.sortedBy { it.lastModified() }) {
            val link = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            val fresh = now - file.lastModified() <= MAX_LINK_AGE_MS
            file.delete()
            // A link nobody collected for a while is not acted on: it would be a surprise.
            if (link != null && fresh) {
                onLink(link)
                _arrived.tryEmit(Unit)
            }
        }
    }

    companion object {
        private const val MAX_LINK_AGE_MS = 2 * 60 * 1000L

        /** The `llamatik://` link in the command line, which Windows and Linux use to pass it. */
        fun linkFrom(args: Array<String>): String? =
            args.firstOrNull { it.startsWith("llamatik://", ignoreCase = true) }
    }
}
