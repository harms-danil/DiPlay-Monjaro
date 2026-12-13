package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSummaryTest {
    private val words = SessionSummary.Words(
        wireless = "Беспроводное",
        usb = "USB",
        fps = { "$it кадров/с" },
        underMinute = "меньше минуты",
        minutes = "%1\$d мин",
        hoursMinutes = "%1\$d ч %2\$02d мин",
    )

    @Test fun wirelessSessionNamesTypeSizeRateAndTime() {
        assertEquals("Беспроводное · 1920×720 · 60 кадров/с · 12 мин",
            SessionSummary.line(words, CarPlayBackgroundSession.Kind(wireless = true, fps = 60), 1920, 720, 12 * 60_000L + 59_000L))
    }

    @Test fun usbSessionOverAnHourShowsHoursAndPaddedMinutes() {
        assertEquals("USB · 1760×720 · 30 кадров/с · 1 ч 05 мин",
            SessionSummary.line(words, CarPlayBackgroundSession.Kind(wireless = false, fps = 30), 1760, 720, 65 * 60_000L))
    }

    @Test fun firstMinuteSaysUnderAMinute() {
        assertEquals("меньше минуты", SessionSummary.duration(words, 59_999L))
        assertEquals("1 мин", SessionSummary.duration(words, 60_000L))
    }

    @Test fun unknownSizeAndRateAreLeftOut() {
        assertEquals("USB · меньше минуты",
            SessionSummary.line(words, CarPlayBackgroundSession.Kind(wireless = false, fps = 0), 0, 0, 1_000L))
    }

    @Test fun noLineWithoutASession() {
        assertNull(SessionSummary.line(words, null, 1920, 720, 1_000L))
        assertNull(SessionSummary.line(words, CarPlayBackgroundSession.Kind(true, 60), 1920, 720, -1L))
    }
}
