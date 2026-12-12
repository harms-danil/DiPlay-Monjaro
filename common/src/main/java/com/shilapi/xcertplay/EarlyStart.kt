package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.shilapi.xcertplay.host.R

/**
 * Early start: DiPlay opens right after the head unit boots, before `BOOT_COMPLETED` reaches it. Out of
 * Experiments since 1.2.0: its switch shows under "Open after the car starts" while that is on.
 * Android binds a notification listener that has access as soon as the system is up, while the boot
 * broadcast still waits behind every other app's receivers. [EarlyStartListener] reads no notifications;
 * it only opens DiPlay, and only when "Start on boot" is on, within [WINDOW_MILLIS] of the boot and once
 * per boot. [BootReceiver] then leaves that boot alone.
 */
object EarlyStart {
    private const val PREFS = "diplay_early_start"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAUNCHED_BOOT = "launched_boot"
    /** A listener bound later than this (access given mid-drive, DiPlay updated) is not a boot. */
    internal const val WINDOW_MILLIS = 180_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    internal fun shouldLaunch(enabled: Boolean, autoStart: Boolean, sinceBootMillis: Long, launchedThisBoot: Boolean): Boolean =
        enabled && autoStart && !launchedThisBoot && sinceBootMillis in 0..WINDOW_MILLIS

    /**
     * This boot's name: Android's boot count, or without one the boot time to the minute. The wall clock
     * may be set after boot, so the count comes first.
     */
    fun bootId(context: Context): String {
        val count = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)
        if (count >= 0) return "count:$count"
        return "boot:" + (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000L
    }

    fun markLaunched(context: Context) {
        prefs(context).edit().putString(KEY_LAUNCHED_BOOT, bootId(context)).apply()
    }

    fun launchedThisBoot(context: Context): Boolean = prefs(context).getString(KEY_LAUNCHED_BOOT, null) == bootId(context)

    /** Whether the driver gave DiPlay notification access, which lets Android bind [EarlyStartListener]. */
    fun hasAccess(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun listener(context: Context): ComponentName = ComponentName(context, EarlyStartListener::class.java)

    /** One session log line, as `exp early_start:` lines read before 1.2.0. */
    fun log(context: Context, event: String) = SessionLogLines.append(context, "Early start: $event")

    /** The switch's long description; it names the boot setting it works with as Settings shows it. */
    fun description(context: Context): String =
        context.getString(R.string.settings_early_start_description, context.getString(R.string.open_after_the_car_starts))

    /** The listener is bound: open DiPlay if this is a boot that should start it. */
    internal fun onListenerConnected(context: Context, sinceBootMillis: Long = SystemClock.elapsedRealtime()) {
        if (!shouldLaunch(enabled(context), AirPlayPersistence.loadAutoStartOnBoot(context), sinceBootMillis,
                launchedThisBoot(context))) return
        val launched = launchDiPlayAtBoot(context)
        if (launched) markLaunched(context)
        log(context,
            if (launched) "applied: launch ${sinceBootMillis / 1000} s after boot" else "error: launch failed, boot_completed will try")
    }
}

/** Bound by Android once DiPlay has notification access; see [EarlyStart]. Reads no notifications. */
class EarlyStartListener : NotificationListenerService() {
    override fun onListenerConnected() {
        DetailedLog.init(this)
        EarlyStart.onListenerConnected(applicationContext)
    }
}
