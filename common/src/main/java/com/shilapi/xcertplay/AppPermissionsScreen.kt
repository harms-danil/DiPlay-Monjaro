package com.shilapi.xcertplay

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.shilapi.xcertplay.host.R

/**
 * DiPlay's own permissions screen. The Monjaro has none under the standard action (2026-12-15: "App permissions"
 * only showed a note to look in the car's Settings), so the AOSP screens are tried by name, and where none
 * opens DiPlay asks for the missing permissions itself.
 */
internal object AppPermissionsScreen {
    /** Every screen that may show DiPlay's permissions, the standard one first. */
    fun intents(packageName: String): List<Intent> {
        val data = Uri.parse("package:$packageName")
        return listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, data)) + AOSP_SCREENS.map {
            Intent(Intent.ACTION_VIEW, data).setComponent(it).putExtra("package", packageName)
        }
    }

    /** Opens the first screen that answers; false when the head unit has none. */
    fun open(context: Context): Boolean = intents(context.packageName).any { intent ->
        runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /** The runtime permissions DiPlay uses on this Android version that are not granted yet. */
    fun missing(context: Context): List<String> = runtime(Build.VERSION.SDK_INT)
        .filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    /** What the driver reads for each missing permission: precise and approximate location are one name. */
    fun names(missing: List<String>): List<Int> = missing.map { permission ->
        when (permission) {
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION ->
                R.string.settings_app_permission_location
            Manifest.permission.RECORD_AUDIO -> R.string.settings_app_permission_microphone
            Manifest.permission.BLUETOOTH_CONNECT -> R.string.settings_app_permission_nearby
            else -> R.string.settings_app_permission_notifications
        }
    }.distinct()

    internal fun runtime(sdk: Int): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.RECORD_AUDIO)
        if (sdk >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (sdk >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val AOSP_SCREENS = listOf(
        ComponentName("com.android.settings", "com.android.settings.Settings\$AppInfoDashboardActivity"),
        ComponentName("com.android.settings", "com.android.settings.applications.InstalledAppDetailsTop"),
        ComponentName("com.android.settings", "com.android.settings.applications.InstalledAppDetails"),
    )
}
