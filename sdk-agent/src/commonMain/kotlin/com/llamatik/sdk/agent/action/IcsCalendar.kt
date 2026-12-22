package com.llamatik.sdk.agent.action

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Builds an iCalendar (RFC 5545) file with a single event. Opening it hands the event to the system
 * calendar app (Calendar.app on macOS), which asks the user to add it.
 *
 * Times are written as floating local times, so the event lands at the time the user meant on their
 * own clock without this code having to know the time zone.
 */
internal object IcsCalendar {

    private val timeFormat = Regex("""^(\d{1,2}):(\d{2})(?::\d{2})?$""")

    /**
     * @param date `YYYY-MM-DD`.
     * @param time `HH:MM`; null or blank makes an all-day event.
     * @param alarmAtStart adds a display alarm when the event starts, which is what makes it a reminder.
     * @param uid unique id of the event; [stamp] is the creation time as `YYYYMMDDTHHMMSSZ`.
     * @throws IllegalArgumentException when the date or time cannot be read.
     */
    fun event(
        title: String,
        date: String,
        time: String?,
        durationMinutes: Int,
        notes: String?,
        alarmAtStart: Boolean,
        uid: String,
        stamp: String,
    ): String {
        val day = runCatching { LocalDate.parse(date.trim()) }
            .getOrElse { throw IllegalArgumentException("Invalid date '$date', expected YYYY-MM-DD") }

        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Llamatik//Agent//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:$uid",
            "DTSTAMP:$stamp",
        )

        if (time.isNullOrBlank()) {
            lines += "DTSTART;VALUE=DATE:${day.compact()}"
            lines += "DTEND;VALUE=DATE:${day.plus(1, DateTimeUnit.DAY).compact()}"
        } else {
            val match = timeFormat.matchEntire(time.trim())
                ?: throw IllegalArgumentException("Invalid time '$time', expected HH:MM")
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            require(hour in 0..23 && minute in 0..59) { "Invalid time '$time', expected HH:MM" }

            val total = hour * 60 + minute + durationMinutes.coerceAtLeast(1)
            val endDay = day.plus(total / MINUTES_PER_DAY, DateTimeUnit.DAY)
            val endMinuteOfDay = total % MINUTES_PER_DAY
            lines += "DTSTART:${day.compact()}T${pad(hour)}${pad(minute)}00"
            lines += "DTEND:${endDay.compact()}T${pad(endMinuteOfDay / 60)}${pad(endMinuteOfDay % 60)}00"
        }

        lines += "SUMMARY:${escape(title)}"
        if (!notes.isNullOrBlank()) lines += "DESCRIPTION:${escape(notes)}"
        if (alarmAtStart) {
            lines += "BEGIN:VALARM"
            lines += "ACTION:DISPLAY"
            lines += "DESCRIPTION:${escape(title)}"
            lines += "TRIGGER:PT0M"
            lines += "END:VALARM"
        }
        lines += "END:VEVENT"
        lines += "END:VCALENDAR"

        return lines.joinToString(separator = "") { fold(it) + "\r\n" }
    }

    /** Text values escape backslash, semicolon, comma and line breaks. */
    internal fun escape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\n' -> append("\\n")
                '\r' -> Unit
                else -> append(c)
            }
        }
    }

    /** Lines are limited to 75 octets; longer ones continue on the next line after a single space. */
    internal fun fold(line: String): String {
        val out = StringBuilder()
        var octets = 0
        var limit = MAX_OCTETS
        for (c in line) {
            val size = when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                else -> 3 // also a safe count for each half of a surrogate pair
            }
            if (octets + size > limit) {
                out.append("\r\n ")
                octets = 0
                limit = MAX_OCTETS - 1
            }
            out.append(c)
            octets += size
        }
        return out.toString()
    }

    private fun LocalDate.compact() = "${pad(year, 4)}${pad(monthNumber)}${pad(dayOfMonth)}"

    private fun pad(value: Int, width: Int = 2) = value.toString().padStart(width, '0')

    private const val MAX_OCTETS = 75
    private const val MINUTES_PER_DAY = 24 * 60
}
