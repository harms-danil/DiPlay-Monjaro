package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.network.WifiSingleChannel

/**
 * exp wifi_single_channel is on by default: it removed the stutter on the Monjaro (2026-12-12). Once per
 * install, DiPlay checks the head unit and makes the change itself when the check offers it (a stock 0,
 * root, no verity), exactly as the "Use one channel" button does. "Restore original" is the driver's no:
 * after it DiPlay never makes the change by itself again.
 */
internal object WifiSingleChannelDefault {
    private const val PREFS = "diplay_wifi_single_channel"
    private const val KEY_DONE = "default_done"
    private const val KEY_DRIVER_RESTORED = "driver_restored"
    private const val KEY_RETRY_BOOT = "retry_boot"
    private const val KEY_TRIED = "default_tried"

    enum class Decision { ENABLE, LEAVE, RETRY_LATER }

    /**
     * One change of /vendor at a time in the whole process: the automatic attempt and the driver's buttons, from any
     * DiPlay window, all remount it, so two runs must never interleave.
     */
    val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The check after the attempt, and whether this attempt made the change. */
    data class Outcome(val check: WifiSingleChannel.Check, val enabled: Boolean)

    /** What the one automatic attempt does after [check]: only a stock value is changed. */
    internal fun decide(check: WifiSingleChannel.Check, driverRestored: Boolean, triedBefore: Boolean = false): Decision = when {
        driverRestored -> Decision.LEAVE
        // A stock value beside DiPlay's backup, and DiPlay never tried the change by itself: the driver pressed
        // "Restore original", maybe in 1.1.0, before DiPlay kept that. After a failed automatic try, the backup
        // is DiPlay's own and the change is tried again.
        check.state == WifiSingleChannel.State.OFF && check.backup && !triedBefore -> Decision.LEAVE
        // No ADB approval or root yet: the driver may still give them, so try again on a later start.
        check.state == WifiSingleChannel.State.UNAVAILABLE -> Decision.RETRY_LATER
        check.state == WifiSingleChannel.State.OFF -> Decision.ENABLE
        else -> Decision.LEAVE
    }

    /**
     * The QCA6174 configuration is on this head unit. Without it the check would only ask ADB for nothing,
     * so other head units are never probed.
     */
    fun applies(exists: (String) -> Boolean = { java.io.File(it).exists() }): Boolean =
        WifiSingleChannel.FILES.any(exists)

    /** Not done, not refused by the driver, and not already waiting for ADB or root since this boot. */
    fun pending(context: Context): Boolean {
        val prefs = prefs(context)
        return !prefs.getBoolean(KEY_DONE, false) && !prefs.getBoolean(KEY_DRIVER_RESTORED, false) &&
            prefs.getLong(KEY_RETRY_BOOT, Long.MIN_VALUE) != bootId(context)
    }

    /** The same for every start of DiPlay until the head unit restarts: Android's boot counter, else the boot minute. */
    private fun bootId(context: Context): Long {
        val count = runCatching {
            android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        return if (count >= 0) count.toLong()
            else -((System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()) / 60_000L) - 1
    }

    fun driverRestored(context: Context) {
        prefs(context).edit().putBoolean(KEY_DRIVER_RESTORED, true).apply()
    }

    /** Blocking; run off the main thread. Null when nothing ran. */
    fun applyOnce(context: Context): Outcome? {
        if (!pending(context) || !applies()) return null
        val key = ExperimentKeys.WIFI_SINGLE_CHANNEL
        val log: (String) -> Unit = { ExperimentLog.event(context, key, "default: $it") }
        val check = WifiSingleChannel.check(context, log)
        val driverRestored = prefs(context).getBoolean(KEY_DRIVER_RESTORED, false)
        val triedBefore = prefs(context).getBoolean(KEY_TRIED, false)
        return when (decide(check, driverRestored, triedBefore)) {
            Decision.RETRY_LATER -> {
                // ADB answered but is not approved, or the shell has no root: neither comes between two starts of
                // DiPlay, so wait for the next boot. A connection that failed (adbd not up yet) is tried next start.
                if (check.adbAccess == com.shilapi.xcertplay.adb.LocalAdb.Access.NOT_APPROVED ||
                    check.adbAccess == com.shilapi.xcertplay.adb.LocalAdb.Access.READY) {
                    prefs(context).edit().putLong(KEY_RETRY_BOOT, bootId(context)).apply()
                }
                ExperimentLog.event(context, key, "default: refused: no ADB access or root yet")
                Outcome(check, enabled = false)
            }
            Decision.LEAVE -> {
                prefs(context).edit().putBoolean(KEY_DONE, true).apply()
                ExperimentLog.event(context, key, "default: left as ${check.state}")
                Outcome(check, enabled = false)
            }
            Decision.ENABLE -> {
                // Before the change: a backup left by a failed try is then DiPlay's own, not the driver's restore.
                prefs(context).edit().putBoolean(KEY_TRIED, true).commit()
                val result = WifiSingleChannel.enable(context, log)
                // A failed change is checked again on a later start; that check leaves anything but a stock value.
                if (result.state == WifiSingleChannel.State.ON) prefs(context).edit().putBoolean(KEY_DONE, true).apply()
                ExperimentLog.action(context, key, "default enable → ${result.state}" + if (result.backup) " backup" else "")
                Outcome(result, enabled = result.state == WifiSingleChannel.State.ON)
            }
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
