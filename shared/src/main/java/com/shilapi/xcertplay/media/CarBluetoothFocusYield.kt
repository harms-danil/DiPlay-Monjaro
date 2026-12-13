package com.shilapi.xcertplay.media

import android.media.AudioManager
import android.media.session.PlaybackState

/**
 * Other apps' media sessions as (package, [PlaybackState] state). Only the host app can read them (it needs
 * DiPlay's notification listener), so it installs [reader]; without it, or without notification access,
 * [read] returns null and the focus decisions below stay as they were.
 */
object OtherMediaSessions {
    @Volatile var reader: (() -> List<Pair<String, Int>>?)? = null

    /** A binder call into the system: callers keep it off audio-critical locks where they can. */
    fun read(): List<Pair<String, Int>>? = reader?.let { read -> runCatching { read() }.getOrNull() }
}

/**
 * Leaves media focus to the car's Bluetooth player while it plays the same iPhone.
 *
 * Monjaro log of 2026-12-13 (wireless CarPlay, DiPlay 1.3.1): the head unit is also the iPhone's A2DP sink.
 * Eleven times in 15 minutes the iPhone's music paused 0.5–1.4 s after it started, DiPlay had sent no command,
 * and each time the car's `com.android.bluetooth` session went playing and paused together with the iPhone.
 * Android's A2DP sink takes media focus when the iPhone plays and sends AVRCP pause to the iPhone when it
 * loses that focus, which pauses CarPlay music as well. DiPlay's two requesters (the sink's
 * [AudioFocusCoordinator] and the media-key session) took focus back after each loss, and from each other
 * (the −1, −1, +1 triple in that log).
 *
 * After a permanent loss in a session DiPlay now keeps playing unfocused, as it already did on a loss, while
 * that session plays, and asks for focus again once it stops. One instance lives for one CarPlay session; the
 * sink's coordinator owns it and hears both requesters (the media keys forward theirs).
 */
internal class CarBluetoothFocusYield(
    private val readSessions: () -> List<Pair<String, Int>>? = OtherMediaSessions::read,
    private val report: (String) -> Unit = {},
) {
    /** DiPlay's two focus requesters. Each takes focus from the other, which is not a loss for DiPlay. */
    enum class Requester { SINK, MEDIA_KEYS }

    /** Sessions read outside any audio lock for one decision; [sessions] is null when they are unreadable. */
    class Sessions(val sessions: List<Pair<String, Int>>?)

    private val held = BooleanArray(Requester.values().size)
    private var lostPermanently = false
    private var announced = false

    /** Whether [requester] holds focus now, as far as its callbacks and grants tell. */
    @Synchronized fun holds(requester: Requester): Boolean = held[requester.ordinal]

    /** A focus change of [requester]'s request. */
    @Synchronized fun onFocusChange(requester: Requester, change: Int) {
        val other = Requester.values().first { it != requester }
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> held[requester.ordinal] = false
            AudioManager.AUDIOFOCUS_GAIN -> held[requester.ordinal] = true
        }
        setLost(lostAfter(lostPermanently, change, otherHolds = held[other.ordinal]))
    }

    /** Android granted [requester]'s request: DiPlay is the focus owner again. */
    @Synchronized fun onGranted(requester: Requester) {
        held[requester.ordinal] = true
        setLost(false)
    }

    /** [requester] abandoned its request (stream end, session end, or left to the car's Bluetooth player). */
    @Synchronized fun onAbandoned(requester: Requester) {
        held[requester.ordinal] = false
    }

    private fun setLost(lost: Boolean) {
        // A new episode after DiPlay held focus again is logged again.
        if (!lost) announced = false
        lostPermanently = lost
    }

    /** Reads the other sessions only after a permanent loss; null when no decision needs them. Call it outside locks. */
    fun sessionsIfLost(): Sessions? = if (synchronized(this) { lostPermanently }) Sessions(readSessions()) else null

    /**
     * False while DiPlay should leave media focus to the car's Bluetooth player. [read] comes from
     * [sessionsIfLost] taken before the caller's lock; when the state changed in between it reads here.
     */
    fun mayTakeMediaFocus(requester: String, read: Sessions? = sessionsIfLost()): Boolean {
        if (!synchronized(this) { lostPermanently }) return true
        val sessions = (read ?: Sessions(readSessions())).sessions
        if (mayTakeMediaFocus(lostPermanently = true, sessions = sessions)) return true
        val first = synchronized(this) { (!announced).also { announced = true } }
        if (first) runCatching {
            report("Audio: focus left to the car's Bluetooth player ($CAR_BLUETOOTH_PLAYER plays after a focus loss;" +
                " asked by $requester); music plays unfocused until it stops; other media sessions: ${describe(sessions)}")
        }
        return false
    }

    /** The tail for a focus-loss line: who else plays when DiPlay loses focus. Reads the sessions. */
    fun lossDetails(): String = "; other media sessions: ${describe(readSessions())}"

    companion object {
        const val CAR_BLUETOOTH_PLAYER = "com.android.bluetooth"

        /**
         * A permanent loss counts only when DiPlay's other requester does not hold focus: one request taking it
         * from the other is DiPlay's own hand-over. It stays until DiPlay holds focus again; transient losses
         * and ducking come back by themselves.
         */
        fun lostAfter(lost: Boolean, change: Int, otherHolds: Boolean): Boolean = when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> !otherHolds
            AudioManager.AUDIOFOCUS_GAIN -> false
            else -> lost
        }

        fun mayTakeMediaFocus(lostPermanently: Boolean, sessions: List<Pair<String, Int>>?): Boolean =
            !lostPermanently || !carBluetoothPlaying(sessions)

        /** Unreadable sessions count as not playing: DiPlay then behaves as before. */
        fun carBluetoothPlaying(sessions: List<Pair<String, Int>>?): Boolean =
            sessions.orEmpty().any { (pkg, state) -> pkg == CAR_BLUETOOTH_PLAYER && state == PlaybackState.STATE_PLAYING }

        /** The same words as the "iPhone music playing/paused" lines of the host's MediaPauseWitness. */
        fun describe(sessions: List<Pair<String, Int>>?): String = when {
            sessions == null -> "unreadable (no notification access)"
            sessions.isEmpty() -> "none"
            else -> sessions.joinToString(", ") { (pkg, state) -> "$pkg=${stateName(state)}" }
        }

        private fun stateName(state: Int): String = when (state) {
            PlaybackState.STATE_PLAYING -> "playing"
            PlaybackState.STATE_PAUSED -> "paused"
            PlaybackState.STATE_STOPPED -> "stopped"
            PlaybackState.STATE_BUFFERING -> "buffering"
            PlaybackState.STATE_CONNECTING -> "connecting"
            PlaybackState.STATE_NONE -> "none"
            PlaybackState.STATE_ERROR -> "error"
            else -> "state$state"
        }
    }
}
