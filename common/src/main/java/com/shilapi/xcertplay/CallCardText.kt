package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.CarPlayCallCard

/** The two lines DiPlay's call card shows: who, and the call's state or time. */
internal data class CallCardLines(val name: String, val state: String)

/** Experiment call_card's switch. */
internal object CallCardSettings {
    private const val PREFS = "diplay_call_card"
    private const val ENABLED = "enabled"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, on).apply()
}

internal object CallCardText {
    /** [card] as the card shows it at [nowMillis] (the clock its active time was taken on). */
    fun lines(context: Context, card: CarPlayCallCard, nowMillis: Long): CallCardLines {
        val name = card.name.trim().ifEmpty { context.getString(R.string.settings_call_card_unknown) }
        val state = when (card.phase) {
            CarPlayCallCard.Phase.RINGING -> context.getString(R.string.settings_call_card_incoming)
            CarPlayCallCard.Phase.DIALING -> context.getString(R.string.settings_call_card_calling)
            CarPlayCallCard.Phase.ACTIVE -> elapsed(((nowMillis - (card.activeSinceMillis ?: nowMillis)) / 1000).coerceAtLeast(0))
        }
        return CallCardLines(name, state)
    }

    /** 0:42, 12:05 or 1:02:04, as a phone shows a call's time. */
    private fun elapsed(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val rest = seconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
    }
}
