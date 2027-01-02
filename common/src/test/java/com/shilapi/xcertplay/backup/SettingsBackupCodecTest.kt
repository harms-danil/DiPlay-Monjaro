package com.shilapi.xcertplay.backup

import android.content.Context
import com.shilapi.xcertplay.AirPlayPersistence
import com.shilapi.xcertplay.CarPlayPicture
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.shilapi.xcertplay.network.CarHotspotSettings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsBackupCodecTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Test
    fun navigationPromptAudioFocusTravelsWithTheAudioFocusSettings() {
        AirPlayPersistence.saveNavigationPromptAudioFocus(context, true)
        val document = JSONObject(String(SettingsBackupCodec.export(context, "0.2.22")))
        val airplay = document.getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertTrue(airplay.getBoolean("navigation_prompt_audio_focus"))
    }

    @Test
    fun theRetiredMusicCardNeitherLeavesNorComesBackWithABackup() {
        prefs("xcertplay_airplay").edit().putBoolean("cluster_music_enabled", true)
            .putBoolean("cluster_map_enabled", true).apply()
        val airplay = JSONObject(String(SettingsBackupCodec.export(context, "1.5.0")))
            .getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertFalse(airplay.has("cluster_music_enabled"))
        assertTrue(airplay.getBoolean("cluster_map_enabled"))

        prefs("xcertplay_airplay").edit().putBoolean("cluster_music_enabled", false).apply()
        val old = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"cluster_music_enabled": true}
            }}
        """.trimIndent()
        SettingsBackupCodec.import(context, old.toByteArray())
        assertFalse(prefs("xcertplay_airplay").getBoolean("cluster_music_enabled", false))
    }

    @Test
    fun exportOmitsSensitiveAndNavigationKeys() {
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 60)
            .putInt("black_corner_radius_dp", 24)
            .putString("identity_private", "secret")
            .putString("manual_hotspot_passphrase", "wifi-pass")
            .putStringSet("pairing_ids", setOf("pair-1"))
            .putString("pairing.0F7A", "a1b2")
            .putString("manual_hotspot_ssid", "car-ap")
            .putString("mfi_target", "REMOTE")
            .putBoolean("cluster_map_enabled", true)
            .apply()
        prefs("diplay").edit()
            .putBoolean("auto_connect", true)
            .putString("page", "settings")
            .putString("phone_name", "iphone-of-owner")
            .apply()
        prefs("carplay_picture").edit().putInt("brightness", 80).apply()
        val document = JSONObject(String(SettingsBackupCodec.export(context, "0.2.17")))
        assertEquals(SettingsBackupCodec.FORMAT, document.getString("format"))
        assertEquals(SettingsBackupCodec.VERSION, document.getInt("version"))
        val airplay = document.getJSONObject("settings").getJSONObject("xcertplay_airplay")
        assertEquals(60, airplay.getInt("display_fps"))
        assertEquals(24, airplay.getInt("black_corner_radius_dp"))
        assertTrue(airplay.getBoolean("cluster_map_enabled"))
        assertFalse(airplay.has("manual_hotspot_ssid"))
        assertFalse(airplay.has("pairing.0F7A"))
        assertFalse(airplay.has("mfi_target"))
        assertFalse(airplay.has("identity_private"))
        assertFalse(airplay.has("manual_hotspot_passphrase"))
        assertFalse(airplay.has("pairing_ids"))
        val diplay = document.getJSONObject("settings").getJSONObject("diplay")
        assertTrue(diplay.getBoolean("auto_connect"))
        assertFalse(diplay.has("page"))
        assertFalse(diplay.has("phone_name"))
        assertEquals(80, document.getJSONObject("settings").getJSONObject("carplay_picture").getInt("brightness"))
        assertFalse(document.getJSONObject("settings").has("diplay_car_hotspot"))
    }

    @Test
    fun importAppliesKnownKeysAndSkipsUnknownOrForbidden() {
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"display_fps": 48, "brand_new_key": 7, "manual_hotspot_passphrase": "x",
                "pairing.attacker": "00ff"},
              "diplay": {"auto_connect": true, "page": "about"},
              "carplay_picture": {"brightness": 66}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(false, outcome.invalid)
        assertEquals(3, outcome.applied)
        assertEquals(4, outcome.skipped)
        assertEquals(48, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertFalse(prefs("xcertplay_airplay").contains("manual_hotspot_passphrase"))
        // Only listed settings travel: an imported file cannot add an iPhone pairing key or any unknown key.
        assertFalse(prefs("xcertplay_airplay").contains("pairing.attacker"))
        assertFalse(prefs("xcertplay_airplay").contains("brand_new_key"))
        assertEquals(true, prefs("diplay").getBoolean("auto_connect", false))
        assertFalse(prefs("diplay").contains("page"))
        assertEquals(66, prefs("carplay_picture").getInt("brightness", 0))
    }

    // Each of these is saved under a name the list did not have, so an export left it behind: the
    // resolution percentage (the list had only its older key) and settings added after the list.
    @Test
    fun aFreshUnitGetsBackTheResolutionAndTheNewerSettings() {
        AirPlayPersistence.saveDisplayScalePercent(context, 85)
        AirPlayPersistence.saveAmbientDelaySeconds(context, 10)
        AirPlayPersistence.saveNavigationAudioAttenuationDb(context, -8)
        AirPlayPersistence.saveCallSpeakerphone(context, true)
        AirPlayPersistence.saveLauncherBubble(context, true)
        AirPlayPersistence.saveLauncherBubbleSize(context, 16)
        val document = SettingsBackupCodec.export(context, "0.2.21")
        prefs("xcertplay_airplay").edit().clear().commit()

        assertFalse(SettingsBackupCodec.import(context, document).invalid)

        assertEquals(85, AirPlayPersistence.loadDisplayScalePercent(context))
        assertEquals(10, AirPlayPersistence.loadAmbientDelaySeconds(context))
        assertEquals(-8, AirPlayPersistence.loadNavigationAudioAttenuationDb(context))
        assertTrue(AirPlayPersistence.loadCallSpeakerphone(context))
        assertTrue(AirPlayPersistence.loadLauncherBubble(context))
        assertEquals(16, AirPlayPersistence.loadLauncherBubbleSize(context))
    }

    @Test
    fun importedPictureAndHotspotFilesTakeOnlyTheirOwnKeys() {
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "carplay_picture": {"brightness": 10, "contrast": 120, "saturation": 90, "warmth": -5, "planted_key": "x"},
              "diplay_car_hotspot": {"auto_enable": true, "config_write": true, "planted_key": true}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(6, outcome.applied)
        assertEquals(2, outcome.skipped)
        assertEquals(10, prefs("carplay_picture").getInt("brightness", 0))
        assertEquals(120, prefs("carplay_picture").getInt("contrast", 0))
        assertEquals(90, prefs("carplay_picture").getInt("saturation", 0))
        assertEquals(-5, prefs("carplay_picture").getInt("warmth", 0))
        assertTrue(prefs("diplay_car_hotspot").getBoolean("auto_enable", false))
        assertTrue(prefs("diplay_car_hotspot").getBoolean("config_write", false))
        assertFalse(prefs("carplay_picture").contains("planted_key"))
        assertFalse(prefs("diplay_car_hotspot").contains("planted_key"))
    }

    @Test
    fun anImportedPictureValueOfAnotherTypeNeverReachesTheReaderOfThatKey() {
        // On a fresh install the key does not exist yet, so nothing tells the codec its type. The reader calls getInt.
        for (wrong in listOf("\"x\"", "1.5", "99999999999", "true")) {
            prefs("carplay_picture").edit().clear().commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"carplay_picture": {"brightness": $wrong}}}""".toByteArray())
            CarPlayPicture.value(prefs("carplay_picture"), "brightness") // ClassCastException when a String, Float or Long was stored
        }
    }

    @Test
    fun anImportedHotspotValueOfAnotherTypeNeverReachesTheReaderOfThatKey() {
        for (wrong in listOf("\"yes\"", "1", "1.5")) {
            prefs("diplay_car_hotspot").edit().clear().commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"diplay_car_hotspot": {"auto_enable": $wrong, "config_write": $wrong}}}""".toByteArray())
            CarHotspotSettings.enabled(context) // ClassCastException when a String, Int or Float was stored
            CarHotspotSettings.configWrite(context)
        }
    }

    @Test
    fun exportKeepsUnlistedKeysOfPictureAndHotspotFilesOut() {
        prefs("carplay_picture").edit().putInt("brightness", 5).putString("stray", "x").apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", true).putString("stray", "x").apply()
        val settings = JSONObject(String(SettingsBackupCodec.export(context, "0.2.22"))).getJSONObject("settings")
        assertEquals(5, settings.getJSONObject("carplay_picture").getInt("brightness"))
        assertTrue(settings.getJSONObject("diplay_car_hotspot").getBoolean("auto_enable"))
        assertFalse(settings.getJSONObject("carplay_picture").has("stray"))
        assertFalse(settings.getJSONObject("diplay_car_hotspot").has("stray"))
    }

    @Test
    fun importRejectsForeignOrNewerDocuments() {
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"other\",\"version\":1,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":99,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "not json".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{}".toByteArray()).invalid)
    }

    @Test
    fun importMatchesTypesAgainstStoredValues() {
        prefs("xcertplay_airplay").edit().putInt("display_fps", 60).putBoolean("hevc_enabled", false).apply()
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"display_fps": "48", "hevc_enabled": true, "display_scale_tenths": 85}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(2, outcome.applied)
        assertEquals(1, outcome.skipped)
        assertEquals(60, prefs("xcertplay_airplay").getInt("display_fps", 0))
        assertEquals(true, prefs("xcertplay_airplay").getBoolean("hevc_enabled", true))
        assertEquals(85, prefs("xcertplay_airplay").getInt("display_scale_tenths", 0))
    }

    @Test
    fun importRejectsMissingOrUnsupportedVersions() {
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":0,\"settings\":{}}".toByteArray()).invalid)
        assertTrue(SettingsBackupCodec.import(context, "{\"format\":\"diplay-settings\",\"version\":-1,\"settings\":{}}".toByteArray()).invalid)
    }

    @Test
    fun importRejectsOutOfRangeOrFractionalNumbers() {
        prefs("xcertplay_airplay").edit()
            .putLong("cluster_test_counter", 5L)
            .putFloat("ui_scale_percent", 1f)
            .putInt("display_fps", 60)
            .apply()
        val document = """
            {"format": "diplay-settings", "version": 1, "settings": {
              "xcertplay_airplay": {"cluster_test_counter": 1.5, "ui_scale_percent": 1e300, "display_fps": 3000000000}
            }}
        """.trimIndent()
        val outcome = SettingsBackupCodec.import(context, document.toByteArray())
        assertEquals(0, outcome.applied)
        assertEquals(3, outcome.skipped)
        assertEquals(5L, prefs("xcertplay_airplay").getLong("cluster_test_counter", 0L))
        assertEquals(1f, prefs("xcertplay_airplay").getFloat("ui_scale_percent", 0f))
        assertEquals(60, prefs("xcertplay_airplay").getInt("display_fps", 0))
    }

    @Test
    fun exportImportRoundTripRestoresValues() {
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 60)
            .putBoolean("temporary_system_bars", true)
            .putBoolean("hevc_enabled", true)
            .putString("manual_hotspot_ssid", "car-ap")
            .putFloat("ui_scale_percent", 100f)
            .apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", true).apply()
        val document = SettingsBackupCodec.export(context, "0.2.17")
        prefs("xcertplay_airplay").edit()
            .putInt("display_fps", 30)
            .putBoolean("temporary_system_bars", false)
            .putBoolean("hevc_enabled", false)
            .putString("manual_hotspot_ssid", "changed")
            .putFloat("ui_scale_percent", 120f)
            .apply()
        prefs("diplay_car_hotspot").edit().putBoolean("auto_enable", false).apply()
        val outcome = SettingsBackupCodec.import(context, document)
        assertEquals(false, outcome.invalid)
        val airplay = prefs("xcertplay_airplay")
        assertEquals(60, airplay.getInt("display_fps", 0))
        assertTrue(airplay.getBoolean("temporary_system_bars", false))
        assertEquals(true, airplay.getBoolean("hevc_enabled", false))
        // The car's hotspot name is not part of a backup.
        assertEquals("changed", airplay.getString("manual_hotspot_ssid", ""))
        assertEquals(100f, airplay.getFloat("ui_scale_percent", 0f))
        assertEquals(true, prefs("diplay_car_hotspot").getBoolean("auto_enable", false))
        assertFalse(airplay.contains("identity_private"))
    }

    // 2026-12-15: the HUD choice and the map windows' places travel; the cluster's own state does not.
    @Test
    fun theDashboardAndHudMapSettingsTravel() {
        prefs("geely_cluster_map").edit().clear().putBoolean("hud_mode", true).putBoolean("hud_always", true)
            .putBoolean("hud_key_moves", true)
            .putInt("hud_y", 762).putString("hud_content", "MAP").putBoolean("dim_held", true)
            .putBoolean("dials", true).putBoolean("hud_grid", false).putInt("dials_w", 480).putInt("dials_top", 140)
            .putInt("dials_height", 456)
            .putInt("dials_zoom", 80)
            .putString("hud_look", "ROUTE").putInt("hud_cut", 60).putInt("hud_zoom", 150).putInt("hud_bright", 180)
            .putInt("hud_look_x", 1).putInt("hud_look_y", 2).putInt("hud_look_w", 3).putInt("hud_look_h", 4).commit()
        prefs("geely_hud_info").edit().clear().putInt("x", 352).putInt("y", 780).putInt("w", 260).putInt("h", 78).putInt("rs", 10).commit()
        val document = JSONObject(SettingsBackupCodec.export(context, "test").toString(Charsets.UTF_8))
        val saved = document.getJSONObject("settings").getJSONObject("geely_cluster_map")
        assertTrue(saved.getBoolean("hud_always"))
        assertTrue(saved.getBoolean("hud_key_moves"))
        assertEquals(762, saved.getInt("hud_y"))
        assertFalse(saved.has("dim_held"))
        assertTrue(saved.getBoolean("dials"))
        assertFalse(saved.getBoolean("hud_grid"))
        assertEquals("ROUTE", saved.getString("hud_look"))
        listOf("dials_w", "dials_top", "dials_height", "dials_zoom", "hud_cut", "hud_zoom", "hud_bright", "hud_look_x", "hud_look_y",
            "hud_look_w", "hud_look_h")
            .forEach { assertTrue(it, saved.has(it)) }
        val readout = document.getJSONObject("settings").getJSONObject("geely_hud_info")
        assertEquals("the place the finger gave it", listOf(352, 780, 260, 78), listOf("x", "y", "w", "h").map(readout::getInt))
        assertFalse("measured on one car", readout.has("rs"))

        // All of it comes back: a type that the list has wrong would lose the setting without a word.
        val sent = listOf("geely_cluster_map", "geely_hud_info").associateWith { prefs(it).all - "dim_held" - "rs" }
        sent.keys.forEach { prefs(it).edit().clear().commit() }
        SettingsBackupCodec.import(context, document.toString().toByteArray())
        assertEquals(sent, sent.keys.associateWith { prefs(it).all })
        sent.keys.forEach { prefs(it).edit().clear().commit() }

        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {"geely_cluster_map":
            {"hud_mode": true, "hud_auto": "yes", "hud_y": 762.0, "hud_content": 3, "dim_held": true}}}""".toByteArray())
        val restored = prefs("geely_cluster_map")
        assertTrue(restored.getBoolean("hud_mode", false))
        assertEquals(762, restored.getInt("hud_y", 0))
        // A wrong type would throw in the reader: it is skipped instead.
        assertFalse(restored.contains("hud_auto"))
        assertFalse(restored.contains("hud_content"))
        assertFalse(restored.contains("dim_held"))
    }

    // The car's Bluetooth mode travels as text; DiPlay's record of the priorities it turned off never does.
    @Test
    fun theCarBluetoothModeTravelsButNotTheRecordOfThePriorities() {
        listOf("xcertplay_airplay", "diplay_car_music_priority").forEach { prefs(it).edit().clear().commit() }
        prefs("xcertplay_airplay").edit().putString("car_bluetooth_mode", "music_off_calls_in_carplay").commit()
        prefs("diplay_car_music_priority").edit().putInt("previous_44:A7:F4:3D:E9:17", 100).commit()
        val export = SettingsBackupCodec.export(context, "test").toString(Charsets.UTF_8)
        val settings = JSONObject(export).getJSONObject("settings")
        assertEquals("music_off_calls_in_carplay", settings.getJSONObject("xcertplay_airplay").getString("car_bluetooth_mode"))
        assertFalse(settings.has("diplay_car_music_priority"))
        assertFalse(export.contains("44:A7"))

        prefs("xcertplay_airplay").edit().clear().commit()
        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {
            "xcertplay_airplay": {"car_bluetooth_mode": true}}}""".toByteArray())
        assertFalse(prefs("xcertplay_airplay").contains("car_bluetooth_mode"))
        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {
            "xcertplay_airplay": {"car_bluetooth_mode": "undo_pause"}}}""".toByteArray())
        assertEquals("undo_pause", prefs("xcertplay_airplay").getString("car_bluetooth_mode", null))
    }

    // 2026-12-15: the driver's other choices travel too, typed, so a wrong value cannot make a reader throw.
    @Test
    fun theDriversOtherChoicesTravelTyped() {
        listOf("xcertplay_airplay", "diplay", "diplay_wheel_map_zoom", "diplay_car_hotspot",
            "diplay_side_panel", "diplay_navigation_wheel").forEach { prefs(it).edit().clear().commit() }
        prefs("xcertplay_airplay").edit().putBoolean("car_phone_calls_only", false).putString("oem_label", "Monjaro")
            .putString("safe_area_1760x656", "1,2,3,4").putBoolean("safe_area_draw_outside", false).commit()
        prefs("diplay").edit().putInt("interface_size", 125).commit()
        prefs("diplay_wheel_map_zoom").edit().putBoolean("joystick", true).putString("key_ZOOM_IN", "1|2|x").commit()
        prefs("diplay_car_hotspot").edit().putBoolean("rejoin_wifi", true).putBoolean("rejoin_last_joined", true).commit()
        prefs("diplay_navigation_wheel").edit().putBoolean("enabled", true).putBoolean("authorized", true).commit()
        val settings = JSONObject(SettingsBackupCodec.export(context, "test").toString(Charsets.UTF_8)).getJSONObject("settings")
        assertFalse(settings.getJSONObject("xcertplay_airplay").getBoolean("car_phone_calls_only"))
        // Retired in 1.13.1.
        assertFalse(settings.getJSONObject("xcertplay_airplay").has("safe_area_1760x656"))
        assertFalse(settings.getJSONObject("xcertplay_airplay").has("safe_area_draw_outside"))
        assertEquals(125, settings.getJSONObject("diplay").getInt("interface_size"))
        assertEquals("1|2|x", settings.getJSONObject("diplay_wheel_map_zoom").getString("key_ZOOM_IN"))
        assertTrue(settings.getJSONObject("diplay_car_hotspot").getBoolean("rejoin_wifi"))
        // The car's own state and a permission it gave stay out.
        assertFalse(settings.getJSONObject("diplay_car_hotspot").has("rejoin_last_joined"))
        assertFalse(settings.getJSONObject("diplay_navigation_wheel").has("authorized"))

        listOf("xcertplay_airplay", "diplay", "diplay_wheel_map_zoom", "diplay_side_panel")
            .forEach { prefs(it).edit().clear().commit() }
        SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {
            "xcertplay_airplay": {"car_phone_calls_only": "no", "oem_label": 5, "safe_area_1760x656": "1,2,3,4", "safe_area_draw_outside": true},
            "diplay": {"interface_size": 150, "app_language": true, "picture_controls": true},
            "diplay_wheel_map_zoom": {"joystick": true, "siri_trigger_delay": "x", "key_ZOOM_IN": "1|2|x", "key_ZOOM_OUT": 7, "attempt": 3},
            "diplay_screen_gestures": {"enabled": true, "slot.two_down": "home"},
            "diplay_side_panel": {"carplay_sixths": 2.0}}}""".toByteArray())
        assertFalse(prefs("xcertplay_airplay").contains("car_phone_calls_only"))
        assertFalse(prefs("xcertplay_airplay").contains("oem_label"))
        assertFalse(prefs("xcertplay_airplay").contains("safe_area_1760x656"))
        assertFalse(prefs("xcertplay_airplay").contains("safe_area_draw_outside"))
        assertEquals(150, prefs("diplay").getInt("interface_size", 0))
        assertFalse(prefs("diplay").contains("app_language"))
        assertFalse(prefs("diplay").contains("picture_controls"))
        assertTrue(prefs("diplay_wheel_map_zoom").getBoolean("joystick", false))
        assertFalse(prefs("diplay_wheel_map_zoom").contains("siri_trigger_delay"))
        assertEquals("1|2|x", prefs("diplay_wheel_map_zoom").getString("key_ZOOM_IN", null))
        assertFalse(prefs("diplay_wheel_map_zoom").contains("key_ZOOM_OUT"))
        assertFalse(prefs("diplay_wheel_map_zoom").contains("attempt"))
        // The gestures experiment left in 1.13.0: an old backup must not bring it back.
        assertTrue(prefs("diplay_screen_gestures").all.isEmpty())
        assertEquals(2, prefs("diplay_side_panel").getInt("carplay_sixths", 0))
    }

    // Until 1.16 the map between the dials had another shape: the top edge and the height saved for it stay out.
    @Test
    fun aPlaceBetweenTheDialsFromBefore116StaysOut() {
        prefs("geely_cluster_map").edit().clear().commit()
        val outcome = SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "app": "1.15.0", "settings": {
            "geely_cluster_map": {"dials": true, "dials_w": 520, "dials_y": 104, "dials_h": 520}}}""".toByteArray())
        assertEquals(mapOf("dials" to true, "dials_w" to 520), prefs("geely_cluster_map").all)
        assertEquals(2 to 2, outcome.applied to outcome.skipped)
    }

    @Test
    fun theHudMapsOldDefaultsStayOutOfAnOldBackupOnly() {
        fun restored(app: String, factor: Int, marker: Int): Map<String, *> {
            prefs("geely_cluster_map").edit().clear().commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "app": "$app", "settings": {
                "geely_cluster_map": {"hud_k": $factor, "hud_mx": $marker}}}""".toByteArray())
            return prefs("geely_cluster_map").all
        }
        assertTrue(restored("1.12.0", 4, 30).isEmpty())
        assertTrue(restored("0.2.22", 4, 30).isEmpty())
        assertEquals(mapOf("hud_k" to 5, "hud_mx" to 45), restored("1.12.0", 5, 45))
        assertEquals("chosen since", mapOf("hud_k" to 4, "hud_mx" to 30), restored("1.13.0", 4, 30))
    }

    /** A mode out of a backup is the driver's choice: closing CarPlay's map from the menu must not take it back. */
    @Test
    fun aRestoredHudModeIsNoLongerTheMenusMove() {
        fun restore(values: String) {
            prefs("geely_cluster_map").edit().clear().putBoolean("hud_mode", true).putBoolean("hud_mode_by_menu", true).commit()
            SettingsBackupCodec.import(context, """{"format": "diplay-settings", "version": 1, "settings": {
                "geely_cluster_map": {$values}}}""".toByteArray())
        }
        restore("\"hud_mode\": true")
        assertFalse(prefs("geely_cluster_map").contains("hud_mode_by_menu"))
        restore("\"hud_k\": 5")
        assertTrue("the backup says nothing of the mode", prefs("geely_cluster_map").getBoolean("hud_mode_by_menu", false))
    }
}
