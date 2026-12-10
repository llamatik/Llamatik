package com.llamatik.sdk.agent

import com.llamatik.sdk.agent.action.IcsCalendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IcsCalendarTest {

    private fun event(
        title: String = "Call dad",
        date: String = "2026-12-10",
        time: String? = "18:00",
        duration: Int = 60,
        notes: String? = null,
        alarm: Boolean = false,
    ) = IcsCalendar.event(title, date, time, duration, notes, alarm, uid = "u1@llamatik", stamp = "20261209T180000Z")

    private fun lines(ics: String) = ics.trimEnd().split("\r\n")

    @Test
    fun `a timed event has floating start and end`() {
        val l = lines(event())
        assertEquals("BEGIN:VCALENDAR", l.first())
        assertEquals("END:VCALENDAR", l.last())
        assertTrue("DTSTART:20261210T180000" in l)
        assertTrue("DTEND:20261210T190000" in l)
        assertTrue("SUMMARY:Call dad" in l)
        assertTrue("UID:u1@llamatik" in l)
    }

    @Test
    fun `an event running past midnight ends on the next day`() {
        val l = lines(event(time = "23:30", duration = 60))
        assertTrue("DTEND:20261211T003000" in l, l.toString())
    }

    @Test
    fun `no time makes an all-day event ending the next day`() {
        val l = lines(event(time = null))
        assertTrue("DTSTART;VALUE=DATE:20261210" in l)
        assertTrue("DTEND;VALUE=DATE:20261211" in l)
    }

    @Test
    fun `a reminder carries an alarm at the start`() {
        val l = lines(event(alarm = true))
        assertTrue("TRIGGER:PT0M" in l)
        assertFalse("TRIGGER:PT0M" in lines(event(alarm = false)))
    }

    @Test
    fun `special characters in text are escaped`() {
        val l = lines(event(title = "Call dad, mum; ok\\", notes = "line1\nline2"))
        assertTrue("SUMMARY:Call dad\\, mum\\; ok\\\\" in l)
        assertTrue("DESCRIPTION:line1\\nline2" in l)
    }

    @Test
    fun `long lines are folded to 75 octets`() {
        val ics = event(title = "x".repeat(200))
        ics.split("\r\n").forEach { assertTrue(it.encodeToByteArray().size <= 75, it) }
        // Unfolding restores the title.
        assertTrue(ics.replace("\r\n ", "").contains("SUMMARY:" + "x".repeat(200)))
    }

    @Test
    fun `multibyte text is folded within the octet limit`() {
        val ics = event(title = "Llamar a papá ".repeat(20) + "日本語".repeat(20))
        ics.split("\r\n").forEach { assertTrue(it.encodeToByteArray().size <= 75, it) }
    }

    @Test
    fun `invalid dates and times are rejected`() {
        assertFailsWith<IllegalArgumentException> { event(date = "tomorrow") }
        assertFailsWith<IllegalArgumentException> { event(time = "25:00") }
        assertFailsWith<IllegalArgumentException> { event(time = "6pm") }
    }
}
