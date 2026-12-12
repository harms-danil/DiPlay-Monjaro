package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Experiment voice_key_siri: the steering wheel's voice key opens Siri on ECARX head units (Geely Monjaro,
 * KX11). There the key reaches apps as ECARX's input service broadcasts `ecarx.intent.action.vr_pressed` and
 * `vr_released`, which the stock CarPlay turns into Siri. Whether the firmware still sends them while DiPlay,
 * not the stock CarPlay, runs is what this experiment finds out: every press and release is logged. The
 * stock voice assistant may answer the same press; DiPlay does not stop it.
 *
 * The receiver lives only while a CarPlay session runs and the switch is on, as [MConfigCommands] does.
 */
internal object VoiceKeySiri {
    private const val TAG = "DiPlay-VoiceKey"
    const val PRESSED = "ecarx.intent.action.vr_pressed"
    const val RELEASED = "ecarx.intent.action.vr_released"
    internal const val REPEAT_MILLIS = 300L

    private const val PREFS = "diplay_voice_key_siri"
    private const val ENABLED = "enabled"

    private var context: Context? = null
    @Volatile private var receiver: BroadcastReceiver? = null
    private var sessionRunning = false
    private var lastPressAt: Long? = null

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
        val filter = IntentFilter().apply {
            addAction(PRESSED)
            addAction(RELEASED)
        }
        runCatching { ContextCompat.registerReceiver(app, next, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onSuccess {
                receiver = next
                context = app
                ExperimentLog.event(app, ExperimentKeys.VOICE_KEY_SIRI, "listening: $PRESSED, $RELEASED")
            }
            .onFailure { ExperimentLog.event(app, ExperimentKeys.VOICE_KEY_SIRI, "error: ${ExperimentLog.errorName(it)}") }
    }

    @Synchronized
    private fun unregister() {
        val current = receiver ?: return
        val app = context
        receiver = null
        context = null
        lastPressAt = null
        runCatching { app?.unregisterReceiver(current) }
        app?.let { ExperimentLog.event(it, ExperimentKeys.VOICE_KEY_SIRI, "stopped listening") }
    }

    /** False for a press [REPEAT_MILLIS] after the previous one: the input service may send a key twice. */
    @Synchronized
    private fun acceptPress(nowMillis: Long): Boolean {
        val previous = lastPressAt
        lastPressAt = nowMillis
        return previous == null || nowMillis - previous >= REPEAT_MILLIS
    }

    /** Acts on [action] and returns the log words. Main thread. */
    internal fun handle(app: Context, action: String, nowMillis: Long = SystemClock.elapsedRealtime()): String {
        val result = when (action) {
            PRESSED -> when {
                !acceptPress(nowMillis) -> "ignored: repeated within $REPEAT_MILLIS ms"
                CarPlayMediaKeys.onExternalSiriKey() -> "applied: Siri"
                else -> "refused: no CarPlay session for Siri"
            }
            RELEASED -> "released"
            else -> "refused: unknown action"
        }
        val word = when (action) {
            PRESSED -> "pressed"
            RELEASED -> "released"
            else -> "other"
        }
        Log.i(TAG, "$word → $result")
        ExperimentLog.event(app, ExperimentKeys.VOICE_KEY_SIRI, if (result == "released") "released" else "$word → $result")
        return result
    }
}
