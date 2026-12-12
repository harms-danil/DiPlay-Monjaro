package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.airplay.CarPlayMediaButton

/**
 * Experiment mconfig_commands: CarPlay commands that MConfig+ (plus.monjaro) sends with its action
 * «Отправить намерение (broadcast)», bound there to a wheel key, a gesture or a car button. The intent's action is
 * the command; the package `com.shihab.diplay` is optional and no extras are needed. `cp.siri` is the action the
 * G3.2 DiPlay build understands, so an MConfig+ setup made for it keeps working.
 *
 * Android 9 cannot tell which app sent a broadcast, so only harmless commands are accepted: each does what a key
 * on the wheel or the screen could do. The receiver is registered only while a CarPlay session runs and the switch
 * is on; every command is logged, and one repeated within [REPEAT_MILLIS] is ignored.
 */
internal object MConfigCommands {
    private const val TAG = "DiPlay-MConfig"
    const val SIRI = "cp.siri"
    const val PLAY_PAUSE = "cp.play_pause"
    const val MUTE = "cp.mute"
    const val MAP = "cp.map"
    val ALL = listOf(SIRI, PLAY_PAUSE, MUTE, MAP)
    internal const val REPEAT_MILLIS = 300L

    private const val PREFS = "diplay_mconfig_commands"
    private const val ENABLED = "enabled"

    private var context: Context? = null
    @Volatile private var receiver: BroadcastReceiver? = null
    private var sessionRunning = false
    private val lastAt = HashMap<String, Long>()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    /** Saves the switch and, during a session, starts or stops listening at once. Main thread. */
    @Synchronized
    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
        if (sessionRunning) refresh(context.applicationContext)
    }

    /** A CarPlay session started. Main thread. */
    @Synchronized
    fun sessionStarted(context: Context) {
        sessionRunning = true
        refresh(context.applicationContext)
    }

    /** The CarPlay session ended. Main thread. */
    @Synchronized
    fun sessionEnded() {
        sessionRunning = false
        unregister()
    }

    val listening: Boolean get() = receiver != null

    @Synchronized
    private fun refresh(app: Context) {
        if (!sessionRunning || !enabled(app)) return unregister()
        if (receiver != null) return
        val next = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                handle(context.applicationContext, intent.action ?: return)
            }
        }
        val filter = IntentFilter().apply { ALL.forEach(::addAction) }
        runCatching { ContextCompat.registerReceiver(app, next, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onSuccess {
                receiver = next
                context = app
                ExperimentLog.event(app, ExperimentKeys.MCONFIG_COMMANDS, "listening: ${ALL.joinToString(", ")}")
            }
            .onFailure { ExperimentLog.event(app, ExperimentKeys.MCONFIG_COMMANDS, "error: ${ExperimentLog.errorName(it)}") }
    }

    @Synchronized
    private fun unregister() {
        val current = receiver ?: return
        val app = context
        receiver = null
        context = null
        lastAt.clear()
        runCatching { app?.unregisterReceiver(current) }
        app?.let { ExperimentLog.event(it, ExperimentKeys.MCONFIG_COMMANDS, "stopped listening") }
    }

    /** False for a command that repeats [REPEAT_MILLIS] after the same one: MConfig+ may send a key twice. */
    @Synchronized
    internal fun accept(action: String, nowMillis: Long): Boolean {
        val previous = lastAt[action]
        lastAt[action] = nowMillis
        return previous == null || nowMillis - previous >= REPEAT_MILLIS
    }

    /** Runs [action] and returns the log words. Main thread. */
    internal fun handle(app: Context, action: String, nowMillis: Long = SystemClock.elapsedRealtime()): String {
        val result = when {
            action !in ALL -> "refused: unknown command"
            !accept(action, nowMillis) -> "ignored: repeated within $REPEAT_MILLIS ms"
            else -> run(app, action)
        }
        Log.i(TAG, "$action → $result")
        ExperimentLog.event(app, ExperimentKeys.MCONFIG_COMMANDS, "$action → $result")
        return result
    }

    private fun run(app: Context, action: String): String = when (action) {
        SIRI -> if (CarPlayMediaKeys.onExternalSiriKey()) "applied: Siri" else "refused: no CarPlay session for Siri"
        PLAY_PAUSE -> if (CarPlayMediaKeys.onCommandMediaKey(CarPlayMediaButton.PLAY_PAUSE, "mconfig")) {
            "applied: play/pause"
        } else {
            "refused: no CarPlay session for play/pause"
        }
        // The car's music volume is muted or restored; the volume knob watch then pauses or resumes the iPhone.
        MUTE -> app.getSystemService(AudioManager::class.java)?.let { audio ->
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
            "applied: music " + if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) "muted" else "unmuted"
        } ?: "error: no audio service"
        MAP -> {
            GeelyClusterMap.toggle()
            "applied: cluster map toggled"
        }
        else -> "refused: unknown command"
    }
}
