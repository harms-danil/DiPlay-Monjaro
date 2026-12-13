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
 *
 * Reading them is a binder call into the system, so it runs on a thread of its own and never on the thread
 * that brings the iPhone's playback report.
 */
internal object MediaPauseWitness {
    @Volatile private var lastCommand: String? = null
    @Volatile private var lastCommandAt = 0L

    /** DiPlay sent [command] to the iPhone (play, pause, next…, and where it came from). */
    fun commandSent(command: String, nowMillis: Long = SystemClock.elapsedRealtime()) {
        lastCommand = command
        lastCommandAt = nowMillis
    }

    /** A playing change is rare; a burst past this many waiting lines drops the oldest. */
    private const val MAX_PENDING = 8
    private val worker = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.ArrayBlockingQueue(MAX_PENDING),
        { Thread(it, "diplay-media-witness").apply { isDaemon = true } },
        java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())

    /** Reads the other apps' sessions; tests replace it. */
    @Volatile internal var readSessions: (Context) -> List<Pair<String, Int>>? = ::sessions

    /**
     * Returns at once: the sessions are read and the line written on [worker]. The line says when the change came,
     * because a CarPlay window's session log stamps a line with the time it writes it.
     */
    fun onIphonePlaying(context: Context, playing: Boolean, nowMillis: Long = SystemClock.elapsedRealtime()) {
        val command = lastCommand
        val ageMillis = nowMillis - lastCommandAt
        val wallMillis = System.currentTimeMillis()
        val app = context.applicationContext ?: context
        runCatching {
            worker.execute {
                val sessions = runCatching { readSessions(app) }.getOrNull()
                SessionLogLines.append(app, line(playing, command, ageMillis, sessions, changedAtMillis = wallMillis), wallMillis)
            }
        }
    }

    /** Waits, at most 2 s, for the lines on their way to the session log: in tests. */
    internal fun awaitIdle() {
        val done = java.util.concurrent.CountDownLatch(1)
        runCatching { worker.execute { done.countDown() } }
        done.await(2, java.util.concurrent.TimeUnit.SECONDS)
    }

    internal fun line(
        playing: Boolean,
        command: String?,
        commandAgeMillis: Long,
        sessions: List<Pair<String, Int>>?,
        changedAtMillis: Long? = null,
    ): String =
        buildString {
            append(if (playing) "iPhone music playing" else "iPhone music paused")
            changedAtMillis?.let {
                append(" at ")
                append(java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date(it)))
            }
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
