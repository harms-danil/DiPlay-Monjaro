package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shilapi.xcertplay.hud.BydBluetoothSuspend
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

    /** Blocking; call off the main thread, after the session stopped. */
    fun release(context: Context) {
        val app = context.applicationContext ?: context
        val log: (String) -> Unit = { Log.i(TAG, it) }
        if (turnsCarHotspotOff(app) && CarHotspotStatus.isEnabled(app) == true) {
            log("car hotspot off on exit: ${CarHotspotTethering.disable(app, log)}")
        }
        // "Pause the car's Bluetooth during CarPlay" turns it back on from a worker thread after the session;
        // wait for that here, or ending the process could leave the car's Bluetooth off.
        if (BydBluetoothSuspend.isSuspendedByUs(app)) {
            log("car Bluetooth back on before exit: ${BydBluetoothSuspend.resumeAndWait(app, BluetoothAdapter.getDefaultAdapter())}")
        }
        runCatching { app.stopService(Intent(app, DiPlaySessionService::class.java)) }
        val cleared = listOfNotNull(app.cacheDir, app.externalCacheDir).sumOf { clear(it) }
        log("cache cleared on exit: $cleared entries")
    }

    /** Whether Exit turns the car hotspot off: the switch is on and CarPlay runs over the car hotspot. */
    fun turnsCarHotspotOff(context: Context): Boolean = CarHotspotSettings.disableOnExit(context) &&
        AirPlayPersistence.loadWirelessHotspotMode(context) == WirelessHotspotMode.MANUAL

    /** Deletes what [directory] holds and keeps the directory itself; returns how many entries went. */
    internal fun clear(directory: File): Int =
        directory.listFiles()?.count { it.deleteRecursively() } ?: 0
}
