package com.shilapi.xcertplay.media

import android.media.session.PlaybackState

/**
 * Other apps' media sessions as (package, [PlaybackState] state). Only the host app can read them (it needs
 * DiPlay's notification listener), so it installs [reader]; without it, or without notification access,
 * [read] returns null. They are logged (who else plays when DiPlay loses focus) and confirm that another player
 * started before DiPlay pauses the iPhone for it.
 */
object OtherMediaSessions {
    @Volatile var reader: (() -> List<Pair<String, Int>>?)? = null

    /** A binder call into the system: callers keep it off audio-critical locks where they can. */
    fun read(): List<Pair<String, Int>>? = reader?.let { read -> runCatching { read() }.getOrNull() }

    /** The tail for a focus-loss line. Reads the sessions. */
    fun lossDetails(sessions: List<Pair<String, Int>>? = read()): String = "; other media sessions: ${describe(sessions)}"

    const val CAR_BLUETOOTH_PLAYER = "com.android.bluetooth"

    /**
     * Whether a music player other than the car's Bluetooth one plays: the app that took the sound really started
     * music. The car's Bluetooth player plays the same iPhone, so pausing the iPhone for it would stop both.
     */
    fun anotherPlayerPlays(sessions: List<Pair<String, Int>>?): Boolean =
        sessions.orEmpty().any { (pkg, state) -> pkg != CAR_BLUETOOTH_PLAYER && state == PlaybackState.STATE_PLAYING }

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
