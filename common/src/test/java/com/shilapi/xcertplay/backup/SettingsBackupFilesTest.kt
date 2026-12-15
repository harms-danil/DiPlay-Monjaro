package com.shilapi.xcertplay.backup

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every settings file in the code either travels in a backup or is left out here with its reason
 * (2026-12-15: a check found most of the driver's choices missing from backups). A new file fails this test
 * until someone decides; a new key in a file that travels still needs its own line in [SettingsBackupCodec].
 */
class SettingsBackupFilesTest {
    private val leftOut = mapOf(
        "diplay_experiments" to "when each experiment changed; the switches live in their own files",
        "diplay_retired_settings" to "one-time migrations of this install",
        "diplay_last_problem" to "the last connection problem",
        "diplay_startup_diagnostics" to "diagnostics",
        "diplay_display_diagnostics" to "diagnostics",
        "diplay_phone_wake_diagnostics" to "diagnostics",
        "diplay_detailed_log" to "diagnostics, cached in memory",
        "diplay_phone_wake" to "the paired phone's address and name",
        "diplay_wifi_single_channel" to "a one-time default",
        "diplay_wifi_scan_pause" to "the car's Wi-Fi state",
        "diplay_wireless" to "the car's network state",
        "diplay_bt_suspend" to "the car's Bluetooth state",
        "diplay_car_music_priority" to "the iPhone's address and the car's Bluetooth state",
        "diplay_car_calls_priority" to "the iPhone's address and the car's Bluetooth state",
        "diplay_exit" to "the last exit",
        "wheel_key_restore" to "the accessibility service's restore attempts",
        "carplay_wifi_p2p" to "the car's Wi-Fi Direct state",
        "carplay_wifi_p2p_success" to "the car's Wi-Fi Direct state",
        "geely_hud_info" to "set over ADB only",
        "diplay_call_card" to "retired with the cluster call card",
        "diplay_launcher_bubble" to "where the driver dragged the bubble on this screen",
        "diplay_center_map" to "where the driver dragged the map on this screen",
    )

    @Test fun everySettingsFileTravelsOrIsLeftOutOnPurpose() {
        val name = Regex("""const val [A-Z_]*(?:PREFS|PREFERENCES) = "([a-z0-9_]+)"|getSharedPreferences\("([a-z0-9_]+)"""")
        val roots = listOf("src/main/java", "../shared/src/main/java").map(::File).filter { it.isDirectory }
        assertTrue("run from the common module", roots.size == 2)
        val files = roots.flatMap { root -> root.walk().filter { it.extension == "kt" }.toList() }
            .flatMap { file -> name.findAll(file.readText()).map { it.groupValues[1].ifEmpty { it.groupValues[2] } } }
            .toSet()
        assertTrue(files.toString(), "xcertplay_airplay" in files && "diplay_wheel_map_zoom" in files)
        val undecided = files - SettingsBackupCodec.fileNames - leftOut.keys
        assertTrue("Settings files neither in the backup nor left out: $undecided", undecided.isEmpty())
        val stale = leftOut.keys - files
        assertTrue("Left out but gone from the code: $stale", stale.isEmpty())
    }
}
