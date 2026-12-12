package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock

/**
 * Who paused the iPhone? On the Monjaro (2026-12-12) CarPlay music paused about a second after each
 * play while the screensaver showed the track, and DiPlay had sent no pause. Each time the iPhone stops
 * or starts playing, the session log gets DiPlay's last media command and the other apps' media sessions
 * with their states (package and state only, no titles), so the next report shows which source acted.
 * The sessions are readable only while DiPlay has notification access ([EarlyStartListener]).
 */
internal object MediaPauseWitness {
    @Volatile private var lastCommand: String? = null
    @Volatile private var lastCommandAt = 0L

    /** DiPlay sent [command] to the iPhone (play, pause, next…, and where it came from). */
    fun commandSent(command: String, nowMillis: Long = SystemClock.elapsedRealtime()) {
        lastCommand = command
        lastCommandAt = nowMillis
    }

    fun onIphonePlaying(context: Context, playing: Boolean, nowMillis: Long = SystemClock.elapsedRealtime()) {
        val line = line(playing, lastCommand, nowMillis - lastCommandAt, sessions(context))
        SessionLogLines.append(context, line)
    }

    internal fun line(playing: Boolean, command: String?, commandAgeMillis: Long, sessions: List<Pair<String, Int>>?): String =
        buildString {
            append(if (playing) "iPhone music playing" else "iPhone music paused")
            append("; DiPlay's last command: ")
            append(if (command == null) "none" else "$command ${commandAgeMillis}ms ago")
            append("; other media sessions: ")
            append(when {
                sessions == null -> "unreadable (no notification access)"
                sessions.isEmpty() -> "none"
                else -> sessions.joinToString(", ") { (pkg, state) -> "$pkg=${stateName(state)}" }
            })
        }

    internal fun stateName(state: Int): String = when (state) {
        PlaybackState.STATE_PLAYING -> "playing"
        PlaybackState.STATE_PAUSED -> "paused"
        PlaybackState.STATE_STOPPED -> "stopped"
        PlaybackState.STATE_BUFFERING -> "buffering"
        PlaybackState.STATE_CONNECTING -> "connecting"
        PlaybackState.STATE_NONE -> "none"
        PlaybackState.STATE_ERROR -> "error"
        else -> "state$state"
    }

    /** Other apps' media sessions as (package, state), or null when Android does not let DiPlay read them. */
    private fun sessions(context: Context): List<Pair<String, Int>>? = runCatching {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        manager.getActiveSessions(ComponentName(context, EarlyStartListener::class.java))
            .filterNot { it.packageName == context.packageName }
            .map { it.packageName to (it.playbackState?.state ?: PlaybackState.STATE_NONE) }
    }.getOrNull()
}
