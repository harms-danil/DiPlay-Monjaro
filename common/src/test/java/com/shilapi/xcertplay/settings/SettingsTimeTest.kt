package com.shilapi.xcertplay.settings

import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTimeTest {
    private val zone = TimeZone.getTimeZone("Europe/Moscow")
    private val at = 1_765_526_340_000L // 12 Dec 2025, 10:59 in Moscow
    private val russian = Locale.forLanguageTag("ru")

    @Test fun aReadFromTodayShowsTheClockInDiPlaysLanguage() {
        val shown = SettingsTime.moment(at, at + 60 * 60_000L, russian, zone)
        assertEquals("10:59", shown)
        assertFalse(shown, shown.contains("AM"))
    }

    @Test fun aReadFromAnotherDayAlsoShowsTheDate() {
        val shown = SettingsTime.moment(at, at + 24 * 60 * 60_000L, russian, zone)
        assertTrue(shown, shown.startsWith("12.12.") && shown.endsWith("10:59"))
    }

    @Test fun englishKeepsItsOwnClock() {
        assertTrue(SettingsTime.moment(at, at, Locale.US, zone).endsWith("AM"))
    }
}
