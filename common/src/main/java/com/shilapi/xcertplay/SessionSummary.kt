package com.shilapi.xcertplay

/**
 * Overview's line about the running CarPlay session: how the iPhone is connected, the picture size, the frame rate
 * offered to the iPhone and how long the session has run, for example "Wireless · 1920×720 · 60 fps · 12 min".
 */
internal object SessionSummary {
    /** The localized words of the line; each format takes the numbers in the order its name says. */
    data class Words(
        val wireless: String,
        val usb: String,
        /** Frame rate, from the number. */
        val fps: (Int) -> String,
        /** Under a minute. */
        val underMinute: String,
        /** %1$d minutes. */
        val minutes: String,
        /** %1$d hours, %2$d minutes. */
        val hoursMinutes: String,
    )

    /** Null when there is no live session to describe. */
    fun line(words: Words, kind: CarPlayBackgroundSession.Kind?, width: Int, height: Int, elapsedMillis: Long): String? {
        if (kind == null || elapsedMillis < 0) return null
        return buildList {
            add(if (kind.wireless) words.wireless else words.usb)
            if (width > 0 && height > 0) add("$width×$height")
            if (kind.fps > 0) add(words.fps(kind.fps))
            add(duration(words, elapsedMillis))
        }.joinToString(" · ")
    }

    fun duration(words: Words, elapsedMillis: Long): String {
        val minutes = elapsedMillis / 60_000L
        return when {
            minutes < 1 -> words.underMinute
            minutes < 60 -> String.format(java.util.Locale.ROOT, words.minutes, minutes)
            else -> String.format(java.util.Locale.ROOT, words.hoursMinutes, minutes / 60, minutes % 60)
        }
    }
}
