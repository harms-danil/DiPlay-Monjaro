package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Which key muted the Monjaro's music: the volume knob's press or the wheel's mute key.
 *
 * The car's input service (`ecarx.xsf.inputservice`, KX11 firmware 20.24.10) handles both the same way.
 * It mutes Android's music stream and broadcasts `ecarx.intent.music.app.pause` (`resume` on the next press),
 * with nothing that names the key. Its own logcat does name it: `onKeyPressed: ECarXMuteAction` for the
 * knob (key 91) and `ECarXRMuteAction` for the wheel's mute key (200164). DiPlay reads that line over the
 * head unit's ADB, when it is already approved, and only when a mute would pause CarPlay.
 */
internal enum class MuteKey { KNOB, WHEEL_MUTE, UNKNOWN }

internal object GeelyMuteKey {
    const val LOG_TAG = "XSFInputServiceLog"
    private const val ADB_TIMEOUT_MILLIS = 1_500
    private const val DEADLINE_MILLIS = 2_000L
    private const val LOG_LINES = 300
    private val PRESSED = Regex("onKeyPressed: (\\w+)")
    private val KNOB_NAMES = setOf("ECarXMuteAction", "91")
    private val WHEEL_MUTE_NAMES = setOf("ECarXRMuteAction", "200164")

    /** The key and the name the service logged for it, or why it is unknown. */
    data class Found(val key: MuteKey, val detail: String)

    /** Blocking, at most about [DEADLINE_MILLIS]; never asks for ADB approval. */
    fun lastPressed(context: Context): Found {
        val adb = LocalAdb(AdbKeys.load(context))
        val task = FutureTask {
            adb.use {
                val access = it.connect(mayAsk = false)
                if (access != LocalAdb.Access.READY) return@FutureTask Found(MuteKey.UNKNOWN, "ADB access=$access")
                fromLog(it.shell("logcat -d -t $LOG_LINES -s $LOG_TAG:D", ADB_TIMEOUT_MILLIS))
            }
        }
        Thread(task, "diplay-mute-key").apply { isDaemon = true }.start()
        return try {
            task.get(DEADLINE_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.TimeoutException) {
            runCatching { adb.cancelPendingOperations() }
            Found(MuteKey.UNKNOWN, "no answer in $DEADLINE_MILLIS ms")
        } catch (failed: java.util.concurrent.ExecutionException) {
            Found(MuteKey.UNKNOWN, ExperimentLog.errorName(failed.cause ?: failed))
        }
    }

    /** The last key the input service logged as pressed; a mute key is the one that muted. */
    internal fun fromLog(text: String?): Found {
        if (text == null) return Found(MuteKey.UNKNOWN, "no log")
        val name = PRESSED.findAll(text).lastOrNull()?.groupValues?.get(1)
            ?: return Found(MuteKey.UNKNOWN, "no key in the log")
        val key = when (name) {
            in KNOB_NAMES -> MuteKey.KNOB
            in WHEEL_MUTE_NAMES -> MuteKey.WHEEL_MUTE
            else -> MuteKey.UNKNOWN
        }
        return Found(key, name)
    }
}
