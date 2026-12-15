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
 *
 * `logcat -t N` keeps the last N lines of the whole log before the tag filter: on the Monjaro (2026-12-15 drive)
 * the car's other logging left no key line in 300. So only the service's own lines are read, and only a press
 * from just before the mute counts; an older one was some earlier press.
 */
internal enum class MuteKey { KNOB, WHEEL_MUTE, UNKNOWN }

internal object GeelyMuteKey {
    const val LOG_TAG = "XSFInputServiceLog"
    private const val ADB_TIMEOUT_MILLIS = 1_500
    private const val DEADLINE_MILLIS = 2_000L
    private const val TAG_LINES = 40
    /** How long before the mute the press may be: the service logs the press, then mutes, within milliseconds. */
    internal const val PRESS_BEFORE_MUTE_MILLIS = 3_000L
    /** Both times come from the head unit's clock; this only absorbs delivery and rounding. */
    internal const val PRESS_AFTER_MUTE_MILLIS = 1_000L
    /** `logcat -v epoch`: seconds since 1970 with milliseconds, then the line. */
    private val PRESSED = Regex("^\\s*(\\d+)\\.(\\d{3})\\s.*onKeyPressed: (\\w+)", RegexOption.MULTILINE)
    private val KNOB_NAMES = setOf("ECarXMuteAction", "91")
    private val WHEEL_MUTE_NAMES = setOf("ECarXRMuteAction", "200164")

    /** The key and the name the service logged for it, or why it is unknown. */
    data class Found(val key: MuteKey, val detail: String)

    /** The press that muted at [mutedAtMillis]. Blocking, at most about [DEADLINE_MILLIS]; never asks for ADB approval. */
    fun lastPressed(context: Context, mutedAtMillis: Long): Found {
        val adb = LocalAdb(AdbKeys.load(context))
        val task = FutureTask {
            adb.use {
                val access = it.connect(mayAsk = false)
                if (access != LocalAdb.Access.READY) return@FutureTask Found(MuteKey.UNKNOWN, "ADB access=$access")
                fromLog(it.shell("logcat -d -v epoch -s $LOG_TAG:V | tail -n $TAG_LINES", ADB_TIMEOUT_MILLIS),
                    mutedAtMillis)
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

    /**
     * The last key the input service logged as pressed, when that was just before [mutedAtMillis]; a mute key is
     * the one that muted. The detail says how old the press was, or how many of the service's lines came.
     */
    internal fun fromLog(text: String?, mutedAtMillis: Long): Found {
        if (text == null) return Found(MuteKey.UNKNOWN, "no log")
        val last = PRESSED.findAll(text).lastOrNull()
            ?: return Found(MuteKey.UNKNOWN, "no key in ${text.lineSequence().count { LOG_TAG in it }} service lines")
        val (seconds, millis, name) = last.destructured
        val ageMillis = mutedAtMillis - (seconds.toLong() * 1000 + millis.toLong())
        if (ageMillis > PRESS_BEFORE_MUTE_MILLIS || ageMillis < -PRESS_AFTER_MUTE_MILLIS) {
            return Found(MuteKey.UNKNOWN, "last key $name ${ageMillis}ms before the mute")
        }
        val key = when (name) {
            in KNOB_NAMES -> MuteKey.KNOB
            in WHEEL_MUTE_NAMES -> MuteKey.WHEEL_MUTE
            else -> MuteKey.UNKNOWN
        }
        return Found(key, "$name ${ageMillis}ms before the mute")
    }
}
