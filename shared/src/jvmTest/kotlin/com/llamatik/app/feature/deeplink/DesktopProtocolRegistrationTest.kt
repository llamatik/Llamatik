package com.llamatik.app.feature.deeplink

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopProtocolRegistrationTest {

    private val home = Files.createTempDirectory("llamatik-home").toFile()
    private val exe = File(home, "Llamatik").also { it.writeText("x") }
    private val commands = mutableListOf<List<String>>()

    private fun registration(os: String, appPath: String? = exe.absolutePath, query: String? = null) =
        DesktopProtocolRegistration(os, appPath, home) { command ->
            commands += command
            if (command.firstOrNull() == "reg" && command[1] == "query") query else ""
        }

    @Test
    fun `a development run changes nothing`() {
        assertFalse(registration("Linux", appPath = null).register())
        assertFalse(registration("Windows 11", appPath = File(home, "missing").path).register())
        assertFalse(registration("Mac OS X").register())
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `linux writes a handler entry once and makes it the default`() {
        assertTrue(registration("Linux").register())
        val entry = File(home, ".local/share/applications/llamatik-url-handler.desktop").readText()
        assertTrue("Exec=\"${exe.absolutePath}\" %u" in entry, entry)
        assertTrue("MimeType=x-scheme-handler/llamatik;" in entry)
        assertEquals(listOf("xdg-mime", "default", "llamatik-url-handler.desktop", "x-scheme-handler/llamatik"), commands.first())

        commands.clear()
        assertFalse(registration("Linux").register(), "already registered for this path")
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `a moved app is registered again`() {
        registration("Linux").register()
        val moved = File(home, "moved").also { it.writeText("x") }
        assertTrue(registration("Linux", appPath = moved.absolutePath).register())
        assertTrue(moved.absolutePath in File(home, ".local/share/applications/llamatik-url-handler.desktop").readText())
    }

    @Test
    fun `windows registers the protocol for the current user`() {
        assertTrue(registration("Windows 11").register())
        val adds = commands.filter { it[1] == "add" }
        assertEquals(3, adds.size)
        assertTrue(adds.all { it[2].startsWith("HKCU\\Software\\Classes\\llamatik") })
        assertEquals("\"${exe.absolutePath}\" \"%1\"", adds.last()[5])
    }

    @Test
    fun `windows does not rewrite a registration that is already right`() {
        val command = DesktopProtocolRegistration.windowsCommand(exe.absolutePath)
        assertFalse(registration("Windows 11", query = "    (Default)    REG_SZ    $command").register())
        assertTrue(commands.none { it[1] == "add" })
    }
}
