package com.shilapi.xcertplay.settings

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A moment shown in Settings, in DiPlay's language: Android's own helpers use the system's. */
object SettingsTime {
    /** The clock time for [millis] on the day of [nowMillis], the date and time on another day. */
    fun moment(millis: Long, nowMillis: Long, locale: Locale, zone: TimeZone = TimeZone.getDefault()): String {
        fun day(at: Long) = Calendar.getInstance(zone, locale).apply { timeInMillis = at }
            .let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        val format = if (day(millis) == day(nowMillis)) DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
        return format.apply { timeZone = zone }.format(Date(millis))
    }
}
