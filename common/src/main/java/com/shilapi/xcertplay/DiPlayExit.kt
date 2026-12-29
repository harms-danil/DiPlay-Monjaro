package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.hud.BluetoothSuspend
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.network.CarHotspotStatus
import com.shilapi.xcertplay.network.CarHotspotTethering
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.io.File

/**
 * The home screen's Exit button: what is left to undo after the CarPlay session has stopped, before the
 * process ends. The car hotspot is turned off when the driver keeps "Turn the car hotspot off after
 * leaving DiPlay" on ([CarHotspotSettings.disableOnExit]) and DiPlay uses the car hotspot for CarPlay.
 */
internal object DiPlayExit {
    private const val TAG = "DiPlay-Exit"

    private const val PREFS = "diplay_exit"
    private const val KEY_LAST = "last"
    private const val HOTSPOT_SETTLE_MILLIS = 3_000L
    private const val HOTSPOT_RECHECK_MILLIS = 1_000L

    /** Blocking; call off the main thread, after the session stopped. */
    fun release(context: Context) {
        val app = context.applicationContext ?: context
        val notes = mutableListOf<String>()
        val log: (String) -> Unit = { Log.i(TAG, it); notes += it }
        // Before the state is read: a car hotspot restart for a retry must not switch it back on afterwards.
        CarHotspotTethering.exitRequested = true
        val hotspot = when {
            !turnsCarHotspotOff(app) -> "kept (switch off or CarPlay not over the car hotspot)"
            CarHotspotStatus.isEnabled(app) != true -> "already off (state=${CarHotspotStatus.isEnabled(app)})"
            else -> {
                val accepted = CarHotspotTethering.disable(app, log)
                // The head unit may turn its hotspot straight back on; the report says which.
                "stop accepted=$accepted ${settledHotspotState(app)}"
            }
        }
        // "Pause the car's Bluetooth during CarPlay" turns it back on from a worker thread after the session;
        // wait for that here, or ending the process could leave the car's Bluetooth off.
        val bluetooth = if (BluetoothSuspend.isSuspendedByUs(app)) {
            "back on=${BluetoothSuspend.resumeAndWait(app, BluetoothAdapter.getDefaultAdapter())}"
        } else "untouched"
        // The car's Bluetooth music for the CarPlay iPhone, turned off for the session: back before the process ends,
        // or it would wait for the next boot.
        val music = GeelyBluetoothMusic.restoreAndWait(app)
        runCatching {
            DiPlaySessionService.awaitStarted()
            DiPlaySessionService.stop(app, DiPlaySessionService.latestStart())
        }
        val cleared = listOfNotNull(app.cacheDir, app.externalCacheDir).sumOf { clear(it) }
        val failure = notes.lastOrNull { "unavailable" in it || "failed" in it || "rejected" in it }
        val summary = "hotspot $hotspot; car Bluetooth $bluetooth; car Bluetooth music $music; cache entries cleared=$cleared" +
            (failure?.let { "; ${it.take(240)}" } ?: "")
        Log.i(TAG, summary)
        // commit(): the process ends right after this returns.
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST, "${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                .format(java.util.Date())} $summary").commit()
    }

    /** The diagnostic report's line about the last Exit, which ends the process and so its own log. */
    fun report(context: Context): String =
        "Last Exit: " + (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST, null) ?: "never")

    /** Whether the hotspot went off, and whether it was on again a second later (the head unit's own keeper). */
    private fun settledHotspotState(context: Context): String {
        val started = android.os.SystemClock.elapsedRealtime()
        while (android.os.SystemClock.elapsedRealtime() - started < HOTSPOT_SETTLE_MILLIS) {
            if (CarHotspotStatus.isEnabled(context) == false) {
                val offAfter = android.os.SystemClock.elapsedRealtime() - started
                android.os.SystemClock.sleep(HOTSPOT_RECHECK_MILLIS)
                return "off after ${offAfter} ms, on again ${HOTSPOT_RECHECK_MILLIS} ms later=${CarHotspotStatus.isEnabled(context)}"
            }
            android.os.SystemClock.sleep(200)
        }
        return "still on=${CarHotspotStatus.isEnabled(context)} after ${HOTSPOT_SETTLE_MILLIS} ms"
    }

    /** Whether Exit turns the car hotspot off: the switch is on and CarPlay runs over the car hotspot. */
    fun turnsCarHotspotOff(context: Context): Boolean = CarHotspotSettings.disableOnExit(context) &&
        AirPlayPersistence.loadWirelessHotspotMode(context) == WirelessHotspotMode.MANUAL

    /** Deletes what [directory] holds and keeps the directory itself; returns how many entries went. */
    internal fun clear(directory: File): Int =
        directory.listFiles()?.count { it.deleteRecursively() } ?: 0
}
