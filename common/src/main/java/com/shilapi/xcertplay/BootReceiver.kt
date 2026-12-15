package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.shilapi.xcertplay.telecom.PhoneAudioRoute

/** Starts the CarPlay host after boot when the user has enabled the startup option. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        DetailedLog.init(context)
        // Starts the watcher for other apps' calls when that setting is on, even without opening DiPlay.
        PhoneAudioRoute.attach(context)
        // The car's Bluetooth music for the CarPlay iPhone, if a session cut short by the power left it off.
        GeelyBluetoothMusic.restoreAtBoot(context)
        val launchEnabled = AirPlayPersistence.loadAutoStartOnBoot(context)
        StartupDiagnosticSnapshot.received(context, launchEnabled)
        if (!launchEnabled) return
        if (EarlyStart.enabled(context)) {
            if (EarlyStart.launchedThisBoot(context)) {
                EarlyStart.log(context, "fallback skipped, already launched")
                StartupDiagnosticSnapshot.earlyStartLaunched(context)
                return
            }
            EarlyStart.log(context, "fallback boot_completed")
        }
        // Early start's listener can connect later in this boot (access granted, process restarted after Exit):
        // it must not open DiPlay again.
        if (launchDiPlayAtBoot(context)) EarlyStart.markLaunched(context)
    }
}

private const val TAG = "xcertplay-boot"

/**
 * Opens DiPlay as the startup option does, from [BootReceiver] or [EarlyStartListener]; false when Android
 * refused. Shaped like the launcher icon's intent: a USB authenticator or iPhone plugged in can open CarPlay
 * before this, and DiPlayActivity then returns to that session instead of showing Home over it.
 */
internal fun launchDiPlayAtBoot(context: Context): Boolean {
    val launch = Intent(context, DiPlayActivity::class.java).apply {
        action = Intent.ACTION_MAIN
        addCategory(Intent.CATEGORY_LAUNCHER)
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )
    }
    return try {
        context.startActivity(launch)
        StartupDiagnosticSnapshot.launchResult(context)
        true
    } catch (error: RuntimeException) {
        StartupDiagnosticSnapshot.launchResult(context, error)
        Log.w(TAG, "Boot auto-start could not launch DiPlayActivity", error)
        false
    }
}
