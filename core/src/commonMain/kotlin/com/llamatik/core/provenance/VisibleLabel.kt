package com.llamatik.core.provenance

/**
 * Draws a small visible "AI GENERATED" badge onto raw RGBA pixels, in the bottom-right corner.
 *
 * Unlike XMP metadata this survives re-encoding and metadata stripping. It uses a built-in 5x7
 * pixel font (A-Z and space; other characters are drawn as spaces) so it works identically on
 * every Kotlin target without fonts or platform graphics APIs.
 */
object VisibleLabel {
    const val DEFAULT_TEXT = "AI GENERATED"

    private const val GLYPH_W = 5
    private const val GLYPH_H = 7
    private const val ADVANCE = GLYPH_W + 1

    // Rows top to bottom, 5 bits per row (MSB = left pixel). Index 0 = 'A'.
    private val FONT: Array<IntArray> = arrayOf(
        intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001), // A
        intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110), // B
        intArrayOf(0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110), // C
        intArrayOf(0b11110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b11110), // D
        intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111), // E
        intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000), // F
        intArrayOf(0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01111), // G
        intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001), // H
        intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110), // I
        intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b00010, 0b10010, 0b01100), // J
        intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001), // K
        intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111), // L
        intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001), // M
        intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001), // N
        intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110), // O
        intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000), // P
        intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101), // Q
        intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001), // R
        intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110), // S
        intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100), // T
        intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110), // U
        intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100), // V
        intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b10101, 0b01010), // W
        intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001), // X
        intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100), // Y
        intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111), // Z
    )

    /**
     * Returns a copy of [rgba] (width x height, 4 bytes per pixel) with [text] drawn on a dark
     * badge. The input is never modified. Images too small to hold a readable label are returned
     * as an unchanged copy.
     */
    fun apply(rgba: ByteArray, width: Int, height: Int, text: String = DEFAULT_TEXT): ByteArray {
        require(width > 0 && height > 0) { "Invalid size" }
        require(rgba.size >= width.toLong() * height * 4) { "RGBA buffer too small" }
        val out = rgba.copyOf()
        val label = text.uppercase()
        if (label.isEmpty()) return out

        val textUnits = label.length * ADVANCE - 1
        // Scale so the badge takes at most ~60% of the width, never below 1 pixel per dot.
        val scale = ((width * 0.6) / (textUnits + 4)).toInt().coerceIn(1, 8)
        val pad = 2 * scale
        val margin = 3 * scale
        val boxW = textUnits * scale + 2 * pad
        val boxH = GLYPH_H * scale + 2 * pad
        if (boxW + margin > width || boxH + margin > height) return out

        val x0 = width - margin - boxW
        val y0 = height - margin - boxH
        for (y in y0 until y0 + boxH) for (x in x0 until x0 + boxW) darken(out, (y * width + x) * 4)

        var cx = x0 + pad
        for (ch in label) {
            val glyph = if (ch in 'A'..'Z') FONT[ch - 'A'] else null
            if (glyph != null) {
                for (row in 0 until GLYPH_H) for (col in 0 until GLYPH_W) {
                    if (glyph[row] and (1 shl (GLYPH_W - 1 - col)) == 0) continue
                    for (dy in 0 until scale) for (dx in 0 until scale) {
                        val i = ((y0 + pad + row * scale + dy) * width + cx + col * scale + dx) * 4
                        out[i] = 0xFF.toByte(); out[i + 1] = 0xFF.toByte(); out[i + 2] = 0xFF.toByte(); out[i + 3] = 0xFF.toByte()
                    }
                }
            }
            cx += ADVANCE * scale
        }
        return out
    }

    private fun darken(buf: ByteArray, i: Int) {
        // 60% black over the existing pixel.
        for (c in 0..2) buf[i + c] = ((buf[i + c].toInt() and 0xFF) * 4 / 10).toByte()
        buf[i + 3] = 0xFF.toByte()
    }
}
