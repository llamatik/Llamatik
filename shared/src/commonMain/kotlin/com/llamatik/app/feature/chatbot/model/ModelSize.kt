package com.llamatik.app.feature.chatbot.model

private const val MB_PER_GB = 1000

/**
 * A model size for display: megabytes below 1,000 ("806 MB"), gigabytes from there on with one decimal
 * ("2.5 GB", "18.6 GB"; "1 GB" rather than "1.0 GB"). The sizes in the catalog are decimal megabytes, so a
 * gigabyte is 1,000 of them.
 */
fun formatModelSize(sizeMb: Int): String {
    if (sizeMb < MB_PER_GB) return "$sizeMb MB"
    val tenths = (sizeMb + MB_PER_GB / 20) / (MB_PER_GB / 10) // rounded to the nearest tenth of a gigabyte
    val whole = tenths / 10
    val decimal = tenths % 10
    return if (decimal == 0) "$whole GB" else "$whole.$decimal GB"
}
