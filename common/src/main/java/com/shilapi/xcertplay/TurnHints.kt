package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat

/** Whether CarPlay's turns go to MConfig+, mSpeed, mHUD and the screensavers. */
internal enum class TurnHintMode(val stored: String) {
    /** Sent, except while Yandex Navigator guides a route of its own. */
    AUTO("auto"),
    ALWAYS("always"),
    OFF("off");

    companion object {
        fun of(stored: String?): TurnHintMode = entries.firstOrNull { it.stored == stored } ?: AUTO
    }
}

/**
 * The driver's choice for turn hints, and whether Yandex Navigator is guiding. MConfig+ shows whichever
 * `com.yandex.*` broadcast came last, so CarPlay's and Yandex's turns took turns on the HUD (2026-12-13).
 */
internal object TurnHints {
    private const val PREFS = "diplay_turn_hints"
    private const val KEY_MODE = "mode"

    /**
     * How long Yandex counts as guiding after its last broadcast. It sends at least the time left, which
     * changes every minute even at a red light; a little over two such minutes stays quiet through a stop.
     */
    const val YANDEX_HOLD_MILLIS = 150_000L

    /**
     * What the patched Yandex Navigator broadcasts to anyone listening while it guides a route, as MConfig+
     * registers for it. Not its speed limit or traffic image: those may come without a route, and only a route
     * competes with CarPlay's. DiPlay sends its own copies to named packages only, so this receiver never hears DiPlay.
     */
    val YANDEX_ACTIONS = listOf(
        GeelyHudBroadcasts.ACTION_MANEUVER, GeelyHudBroadcasts.ACTION_DISTANCE_TO_TURN,
        GeelyHudBroadcasts.ACTION_STREET, GeelyHudBroadcasts.ACTION_ARRIVAL,
        GeelyHudBroadcasts.ACTION_REMAINING_DISTANCE, GeelyHudBroadcasts.ACTION_REMAINING_TIME,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // A hand-edited settings backup may restore another type under the key; it reads as the default.
    fun mode(context: Context): TurnHintMode =
        TurnHintMode.of(runCatching { prefs(context).getString(KEY_MODE, null) }.getOrNull())

    fun saveMode(context: Context, mode: TurnHintMode) {
        prefs(context).edit().putString(KEY_MODE, mode.stored).apply()
        SessionLogLines.append(context.applicationContext, "Turn hints: ${mode.stored}")
    }

    /** elapsedRealtime of Yandex's last broadcast, or 0 when none was heard since DiPlay started. */
    @Volatile var yandexHeardAt = 0L
        private set

    fun yandexGuiding(yandexHeardAt: Long, now: Long): Boolean =
        yandexHeardAt != 0L && now - yandexHeardAt < YANDEX_HOLD_MILLIS

    /** Listens for Yandex Navigator's broadcasts for as long as DiPlay's process lives. */
    fun listen(context: Context, clock: () -> Long) {
        val filter = IntentFilter().apply { YANDEX_ACTIONS.forEach(::addAction) }
        // Exported: Yandex Navigator is another app. Flagged as the rest of DiPlay's receivers are, for newer Android.
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // A copy that names its source is no navigator's own; DiPlay marks every turn it sends.
                if (intent.getStringExtra(GeelyHudBroadcasts.EXTRA_SOURCE) != null) return
                // Once per process: whether this head unit's Yandex Navigator broadcasts at all.
                if (yandexHeardAt == 0L) {
                    SessionLogLines.append(context.applicationContext, "Turn hints: Yandex Navigator heard (${intent.action})")
                }
                yandexHeardAt = clock()
            }
        }, filter, ContextCompat.RECEIVER_EXPORTED)
    }
}
