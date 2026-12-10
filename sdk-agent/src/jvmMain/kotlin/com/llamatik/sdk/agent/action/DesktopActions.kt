package com.llamatik.sdk.agent.action

import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Desktop (JVM) platform actions. IDs match BuiltInToolDefinitions tool IDs. */

class DesktopOpenUrlAction : Action {
    override val id = "browser.open_url"
    override fun isSupported() = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)
    override fun requiredPermissions() = emptySet<String>()

    override fun validate(context: ActionContext): ActionValidationResult {
        if (context.arguments["url"].isNullOrBlank())
            return ActionValidationResult(false, "Missing required argument: url")
        return ActionValidationResult(true)
    }

    override suspend fun execute(context: ActionContext): ActionResult {
        var url = context.arguments["url"] ?: return ActionResult.Failure("Missing url")
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        return runCatching {
            Desktop.getDesktop().browse(URI(url))
            ActionResult.Success("Opened: $url")
        }.getOrElse { ActionResult.Failure("Failed to open URL: ${it.message}") }
    }
}

class DesktopClipboardAction : Action {
    override val id = "clipboard.copy"
    override fun isSupported() = runCatching { Toolkit.getDefaultToolkit().systemClipboard != null }.getOrElse { false }
    override fun requiredPermissions() = emptySet<String>()

    override fun validate(context: ActionContext): ActionValidationResult {
        if (context.arguments["text"].isNullOrBlank())
            return ActionValidationResult(false, "Missing required argument: text")
        return ActionValidationResult(true)
    }

    override suspend fun execute(context: ActionContext): ActionResult {
        val text = context.arguments["text"] ?: return ActionResult.Failure("Missing text")
        return runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            clipboard.setContents(StringSelection(text), null)
            ActionResult.Success("Copied to clipboard")
        }.getOrElse { ActionResult.Failure("Clipboard write failed: ${it.message}") }
    }
}

class DesktopNotificationAction : Action {
    override val id = "notifications.post"
    override fun isSupported() = false
    override fun requiredPermissions() = emptySet<String>()

    override fun validate(context: ActionContext): ActionValidationResult {
        if (context.arguments["title"].isNullOrBlank())
            return ActionValidationResult(false, "Missing required argument: title")
        return ActionValidationResult(true)
    }

    override suspend fun execute(context: ActionContext): ActionResult = ActionResult.Unsupported
}

class DesktopOpenFileAction : Action {
    override val id = "files.open"
    override fun isSupported() = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)
    override fun requiredPermissions() = emptySet<String>()

    override fun validate(context: ActionContext): ActionValidationResult {
        if (context.arguments["path"].isNullOrBlank())
            return ActionValidationResult(false, "Missing required argument: path")
        return ActionValidationResult(true)
    }

    override suspend fun execute(context: ActionContext): ActionResult {
        val path = context.arguments["path"] ?: return ActionResult.Failure("Missing path")
        return runCatching {
            Desktop.getDesktop().open(File(path))
            ActionResult.Success("Opened file: $path")
        }.getOrElse { ActionResult.Failure("Failed to open file: ${it.message}") }
    }
}

/**
 * Writes the event to a temporary `.ics` file and opens it, which hands it to the system calendar app
 * (Calendar.app on macOS). The user still confirms the import there, so the result says so.
 */
private suspend fun openAsCalendarEvent(
    arguments: Map<String, String>,
    alarmAtStart: Boolean,
    defaultDurationMinutes: Int,
    label: String,
): ActionResult {
    val title = arguments["title"] ?: return ActionResult.Failure("Missing title")
    val date = arguments["date"] ?: return ActionResult.Failure("Missing date")
    val time = arguments["time"]
    val duration = arguments["duration_minutes"]?.toIntOrNull() ?: defaultDurationMinutes
    return runCatching {
        val uid = "${UUID.randomUUID()}@llamatik"
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").format(Instant.now().atZone(ZoneOffset.UTC))
        val ics = IcsCalendar.event(title, date, time, duration, arguments["notes"], alarmAtStart, uid, stamp)
        val file = File.createTempFile("llamatik-event-", ".ics").apply {
            writeText(ics, Charsets.UTF_8)
            deleteOnExit()
        }
        Desktop.getDesktop().open(file)
        val whenText = if (time.isNullOrBlank()) date else "$date at $time"
        ActionResult.Success(
            "Opened '$title' ($whenText) in the calendar app as a $label. " +
                "It is only added once the user confirms it there.",
        )
    }.getOrElse {
        when (it) {
            is IllegalArgumentException -> ActionResult.Failure(it.message ?: "Invalid event")
            else -> ActionResult.Failure("Could not open the calendar app: ${it.message}")
        }
    }
}

private fun validateEvent(context: ActionContext, requireDate: Boolean): ActionValidationResult {
    if (context.arguments["title"].isNullOrBlank())
        return ActionValidationResult(false, "Missing required argument: title")
    if (requireDate && context.arguments["date"].isNullOrBlank())
        return ActionValidationResult(false, "Missing required argument: date")
    return ActionValidationResult(true)
}

private fun canOpenFiles() = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)

class DesktopCalendarAction : Action {
    override val id = "calendar.create_event"
    override fun isSupported() = canOpenFiles()
    override fun requiredPermissions() = emptySet<String>()
    override fun validate(context: ActionContext) = validateEvent(context, requireDate = true)
    override suspend fun execute(context: ActionContext) =
        openAsCalendarEvent(context.arguments, alarmAtStart = false, defaultDurationMinutes = 60, label = "calendar event")
}

/** A reminder is a short calendar event with an alarm at its start. */
class DesktopReminderAction : Action {
    override val id = "reminder.create"
    override fun isSupported() = canOpenFiles()
    override fun requiredPermissions() = emptySet<String>()
    override fun validate(context: ActionContext) = validateEvent(context, requireDate = true)
    override suspend fun execute(context: ActionContext) =
        openAsCalendarEvent(context.arguments, alarmAtStart = true, defaultDurationMinutes = 15, label = "reminder")
}

fun desktopPlatformActions(): List<Action> = listOf(
    DesktopOpenUrlAction(),
    DesktopClipboardAction(),
    DesktopNotificationAction(),
    DesktopOpenFileAction(),
    DesktopCalendarAction(),
    DesktopReminderAction(),
)
