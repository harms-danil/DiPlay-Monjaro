package com.shilapi.xcertplay.media

import android.content.Context
import android.os.SystemClock

/**
 * The "undo the car's pause" mode of Settings' car Bluetooth block: the car's Bluetooth is left alone, and DiPlay
 * plays the music again when the iPhone pauses right after a track starts and nobody touched anything.
 *
 * On the Geely Monjaro (drive of 2026-12-15) the car's Bluetooth music link to the iPhone sends an AVRCP pause
 * a moment after a track starts: 33 of 45 pauses came within 1.6 s of the start. A driver's own pause comes
 * through DiPlay (the screen, the knob, the wheel keys), so a pause early in a track with no input since the track
 * started is taken for the car's; the tap that started the track does not count. Siri, the iPhone's own screen and
 * the car's own Bluetooth-music controls are not seen and would be undone the same way.
 * The car may pause each new play again, so a track is undone at most [MAX_PER_TRACK] times.
 */
class CarPauseUndo(private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    /** What a pause was taken for; only [UNDO] sends a play. */
    enum class Decision { UNDO, USER, GAVE_UP }

    private var playing = false
    private var title: String? = null
    private var startedAt = NEVER
    private var inputAt = NEVER
    private var undone = 0

    /** The driver touched the screen, turned the knob or pressed a media key. */
    @Synchronized
    fun userInput() {
        inputAt = now()
    }

    /**
     * For each new now-playing state. Null unless the iPhone just paused within [WINDOW_MS] of the track's start;
     * then whether to play again. [enabled] is the setting and [callActive] a running call (whose pause is
     * DiPlay's own); both are read at the pause.
     */
    @Synchronized
    fun onNowPlaying(state: CarPlayNowPlaying, enabled: () -> Boolean, callActive: Boolean): Decision? {
        val time = now()
        val newTrack = state.title != title
        if (newTrack) {
            title = state.title
            undone = 0
        }
        if (state.playing && (!playing || newTrack)) startedAt = time
        val paused = playing && !state.playing
        playing = state.playing
        if (!paused || callActive || time - startedAt > WINDOW_MS || !enabled()) return null
        if (inputSince(startedAt)) return Decision.USER
        if (undone >= MAX_PER_TRACK) return Decision.GAVE_UP
        undone += 1
        return Decision.UNDO
    }

    /** Whether the driver did anything at or after [time] (a [now] reading). */
    @Synchronized
    fun inputSince(time: Long): Boolean = inputAt >= time

    /** The clock this uses, for [inputSince]. */
    fun now(): Long = clock()

    /** Milliseconds from the track's start to the pause, for the log. */
    @Synchronized
    fun sinceStart(): Long = now() - startedAt

    /** The session ended. */
    @Synchronized
    fun reset() {
        playing = false
        title = null
        startedAt = NEVER
        inputAt = NEVER
        undone = 0
    }

    companion object {
        /** The car's pauses came 0.5–1.6 s after the start; a little more for a slow NowPlayingUpdate. */
        const val WINDOW_MS = 2_000L
        const val MAX_PER_TRACK = 2
        /** Before playing again, so the iPhone has settled its pause. */
        const val PLAY_DELAY_MS = 400L
        private const val NEVER = Long.MIN_VALUE / 2

        /** Settings' car Bluetooth mode (DiPlay's CarBluetoothMode), in DiPlay's AirPlay preferences. */
        const val PREFS = "xcertplay_airplay"
        const val MODE_KEY = "car_bluetooth_mode"
        const val MODE_UNDO_PAUSE = "undo_pause"
        private const val KEY_BT_SUSPEND = "bt_suspend_during_carplay"

        /** Whether Settings has this mode; the whole Bluetooth pause, kept in its own key, wins. */
        fun enabled(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return !prefs.getBoolean(KEY_BT_SUSPEND, false) && prefs.getString(MODE_KEY, null) == MODE_UNDO_PAUSE
        }
    }
}
