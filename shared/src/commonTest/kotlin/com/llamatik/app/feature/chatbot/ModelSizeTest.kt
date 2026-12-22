package com.llamatik.app.feature.chatbot

import com.llamatik.app.feature.chatbot.model.formatModelSize
import kotlin.test.Test
import kotlin.test.assertEquals

class ModelSizeTest {

    @Test
    fun `below a thousand megabytes the size stays in megabytes`() {
        assertEquals("0 MB", formatModelSize(0))
        assertEquals("175 MB", formatModelSize(175))
        assertEquals("806 MB", formatModelSize(806))
        assertEquals("999 MB", formatModelSize(999))
    }

    @Test
    fun `from a thousand megabytes it is gigabytes with one decimal`() {
        assertEquals("1 GB", formatModelSize(1000))
        assertEquals("1.1 GB", formatModelSize(1117))
        assertEquals("1.9 GB", formatModelSize(1895))
        assertEquals("2.5 GB", formatModelSize(2497))
        assertEquals("4.7 GB", formatModelSize(4683))
        assertEquals("9 GB", formatModelSize(8988))
        assertEquals("18.6 GB", formatModelSize(18557))
    }

    @Test
    fun `it rounds to the nearest tenth and never shows 10 tenths`() {
        assertEquals("1 GB", formatModelSize(1049))
        assertEquals("1.1 GB", formatModelSize(1050))
        assertEquals("2 GB", formatModelSize(1950))
        assertEquals("1.9 GB", formatModelSize(1949))
    }
}
