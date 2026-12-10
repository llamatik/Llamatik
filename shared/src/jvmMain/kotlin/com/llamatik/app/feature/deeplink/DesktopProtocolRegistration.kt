package com.llamatik.app.feature.deeplink

import java.io.File
import kotlin.concurrent.thread

/**
 * Makes `llamatik://` links open this app on Windows and Linux.
 *
 * jpackage cannot register a URL scheme in the `.msi` or the `.deb`, so the installed app does it for the
 * current user the first time it runs (and again if it was moved):
 * - **Linux**: a `.desktop` entry in `~/.local/share/applications` with `x-scheme-handler/llamatik`, made the
 *   default with `xdg-mime`.
 * - **Windows**: `HKCU\Software\Classes\llamatik`. Only the current user's settings are touched, so no
 *   administrator rights are needed.
 * - **macOS** registers the scheme in the app's `Info.plist`, so nothing is done there.
 *
 * Nothing happens when the app is not an installed package (a development run has no `jpackage.app-path`),
 * so running from Gradle never changes the system.
 */
class DesktopProtocolRegistration(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val appPath: String? = System.getProperty("jpackage.app-path"),
    private val home: File = File(System.getProperty("user.home").orEmpty()),
    private val run: (List<String>) -> String? = ::runCommand,
) {
    /** Registers the scheme in the background; failures are ignored because opening links is a convenience. */
    fun registerInBackground() {
        thread(isDaemon = true, name = "llamatik-protocol") { runCatching { register() } }
    }

    /** Returns true when something was written. */
    fun register(): Boolean {
        val exe = appPath?.takeIf { it.isNotBlank() && File(it).exists() } ?: return false
        return when {
            osName.contains("linux", ignoreCase = true) -> registerLinux(exe)
            osName.contains("windows", ignoreCase = true) -> registerWindows(exe)
            else -> false
        }
    }

    private fun registerLinux(exe: String): Boolean {
        val file = File(home, ".local/share/applications/$DESKTOP_FILE")
        val entry = linuxEntry(exe)
        if (file.exists() && file.readText() == entry) return false
        file.parentFile.mkdirs()
        file.writeText(entry)
        run(listOf("xdg-mime", "default", DESKTOP_FILE, "x-scheme-handler/$SCHEME"))
        run(listOf("update-desktop-database", file.parentFile.absolutePath))
        return true
    }

    private fun registerWindows(exe: String): Boolean {
        val command = windowsCommand(exe)
        val current = run(listOf("reg", "query", "$KEY\\shell\\open\\command", "/ve"))
        if (current != null && current.contains(command)) return false
        run(listOf("reg", "add", KEY, "/ve", "/d", "URL:Llamatik", "/f"))
        run(listOf("reg", "add", KEY, "/v", "URL Protocol", "/d", "", "/f"))
        run(listOf("reg", "add", "$KEY\\shell\\open\\command", "/ve", "/d", command, "/f"))
        return true
    }

    companion object {
        private const val SCHEME = "llamatik"
        private const val DESKTOP_FILE = "llamatik-url-handler.desktop"
        private const val KEY = "HKCU\\Software\\Classes\\llamatik"

        /** The `.desktop` entry that sends `llamatik://` links to the app at [exe]. */
        fun linuxEntry(exe: String): String = """
            [Desktop Entry]
            Type=Application
            Name=Llamatik (link handler)
            Comment=Opens llamatik:// links, such as "Use this model" on Hugging Face
            Exec="${exe.replace("\\", "\\\\").replace("\"", "\\\"")}" %u
            Terminal=false
            NoDisplay=true
            Categories=Utility;
            MimeType=x-scheme-handler/$SCHEME;
        """.trimIndent() + "\n"

        /** The command Windows runs for a link: the program, then the link as one quoted argument. */
        fun windowsCommand(exe: String): String = "\"$exe\" \"%1\""

        private fun runCommand(command: List<String>): String? = try {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            if (process.waitFor() == 0) output else null
        } catch (e: Exception) {
            null
        }
    }
}
