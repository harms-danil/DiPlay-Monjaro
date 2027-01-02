package com.shilapi.xcertplay.backup

import android.content.Context
import android.content.SharedPreferences.Editor
import com.shilapi.xcertplay.CarPlayPicture
import com.shilapi.xcertplay.GeelyClusterMap
import org.json.JSONArray
import org.json.JSONObject

data class SettingsImportOutcome(val applied: Int, val skipped: Int, val invalid: Boolean)

/** Reads and writes the settings documents exchanged through the backup web page. */
object SettingsBackupCodec {
    const val FORMAT = "diplay-settings"
    const val VERSION = 1

    /**
     * The settings of the main file that travel, by name. That file also holds the iPhones' pairing keys
     * (`pairing.<id>`), lockdown records, the authentication target and the car's hotspot name and
     * passphrase. An imported file must never set those: a pairing key from someone else's file would make
     * DiPlay trust their device. So a key travels only once it is listed here; car-specific values (the
     * detected screen size, the car's hotspot) and consents (sharing the map with other apps) stay out too.
     */
    private val AIRPLAY_KEYS = setOf(
        "display_scale_tenths", "ui_scale_percent", "hevc_enabled", "hevc_software_decoder",
        // The resolution percentage; display_scale_tenths is its older key, still read when this one is missing.
        "display_scale_percent",
        "advanced_audio_channel_mapping", "audio_focus_enabled", "audio_focus_auto_yield",
        "navigation_prompt_audio_focus", "disable_media_key_audio_focus", "media_audio_channel", "navigation_audio_channel",
        "navigation_stream_type", "wireless_enabled", "wireless_hotspot_mode", "wifi_p2p_preferred_channel", "wifi_direct_scan_pause",
        "navigation_audio_attenuation_db",
        "manual_hotspot_security", "app_appearance",
        "ambient_lux_threshold", "display_fps", "media_buffer_ms", "wired_media_buffer_ms", "main_buffered_audio",
        "ambient_delay_seconds",
        "speech_without_8_16_khz", "call_echo_cancellation", "call_voice_filter",
        "call_speakerphone",
        "direct_video_output", "low_latency_decoder", "fps_counter",
        "center_map_overlay", "center_map_auto_hide",
        "settings_gesture_fingers", "display_width_physical_mm",
        "hide_top_bar", "hide_bottom_bar",
        "temporary_system_bars",
        "main_display_disable_safe_area",
        "black_corner_radius_dp",
        "adapt_pip_resolution", "auto_start_on_boot", "bt_suspend_during_carplay",
        "launcher_bubble", "launcher_bubble_size",
        "bt_suspend_delay_seconds", "location_reporting_enabled", "external_controller", "usb_charging_current",
    )
    /**
     * Settings added to the backup after 1.6.2 (2026-12-15: a check found them missing), typed: the file may hold
     * none of them yet, and a value of another type would make its reader throw.
     */
    private val AIRPLAY_TYPES = mapOf(
        "car_phone_calls_only" to KeyType.BOOLEAN, "call_at_call_rate" to KeyType.BOOLEAN,
        "voice_loss_concealment" to KeyType.BOOLEAN, "oem_label" to KeyType.STRING,
        // The mode of the car's Bluetooth during CarPlay; bt_suspend_during_carplay above still wins over it.
        "car_bluetooth_mode" to KeyType.STRING,
    )

    /** Families of layout settings with many keys and nothing sensitive in them. */
    private val AIRPLAY_PREFIXES = listOf("cluster_", "carplay_night_")
    private val DIPLAY_KEYS = setOf(
        "auto_connect",
        "connect_on_phone_bluetooth",
        "default_connection_mode",
        "settings_force_full_layout",
    )
    // The language is kept here on Android 12 and older (the head units); newer Android keeps it itself.
    private val DIPLAY_TYPES = mapOf("interface_size" to KeyType.INT, "app_language" to KeyType.STRING)
    private val PICTURE_KEYS = CarPlayPicture.keys.toSet()
    // The driver's choices only. "ignore_off_report" records what one car's firmware reports, so it stays out.
    private val CAR_HOTSPOT_KEYS = setOf("auto_enable", "config_write", "disable_on_exit", "block_forwarding", "rejoin_wifi")
    /**
     * The dashboard and HUD map: when the HUD map opens and where both windows sit (2026-12-15: they did not
     * travel, and a restored DiPlay lost the HUD). "dim_held" records the cluster's state, not a choice, so it stays out.
     */
    private val CLUSTER_MAP_TYPES = mapOf(
        "hud_mode" to KeyType.BOOLEAN, "hud_auto" to KeyType.BOOLEAN, "hud_always" to KeyType.BOOLEAN,
        "hud_key_moves" to KeyType.BOOLEAN, "dials" to KeyType.BOOLEAN, "hud_grid" to KeyType.BOOLEAN,
        "hud_content" to KeyType.STRING, "hud_look" to KeyType.STRING,
    // "dials_y" and "dials_h" of a backup from before 1.16 stay out: they placed a map of another shape.
    ) + listOf("x", "y", "w", "h", "dials_w", "dials_top", "dials_height", "dials_zoom", "hud_x", "hud_y", "hud_w", "hud_h",
        "hud_k", "hud_mx", "hud_my", "hud_sa", "hud_cut", "hud_zoom", "hud_bright", "hud_look_x", "hud_look_y", "hud_look_w",
        "hud_look_h")
        .associateWith { KeyType.INT }
    private val FILES = mapOf(
        // The music card left in 1.5.0 with no switch to turn it off: an old backup must not bring it back.
        "xcertplay_airplay" to Policy.Allow(AIRPLAY_KEYS + AIRPLAY_TYPES.keys, AIRPLAY_PREFIXES,
            types = AIRPLAY_TYPES, excludedPrefixes = listOf("cluster_music_")),
        "diplay" to Policy.Allow(DIPLAY_KEYS + DIPLAY_TYPES.keys, types = DIPLAY_TYPES),
        // These readers call getInt and getBoolean, which throw on any other stored type. A key that is not stored yet
        // has no type to compare with, so the type is declared here.
        "carplay_picture" to Policy.Allow(PICTURE_KEYS, types = PICTURE_KEYS.associateWith { KeyType.INT }),
        "diplay_car_hotspot" to Policy.Allow(CAR_HOTSPOT_KEYS, types = CAR_HOTSPOT_KEYS.associateWith { KeyType.BOOLEAN }),
        "diplay_turn_hints" to Policy.Allow(setOf("mode")),
        "geely_cluster_map" to Policy.Allow(CLUSTER_MAP_TYPES.keys, types = CLUSTER_MAP_TYPES),
        // What shows on the HUD and where; the range's unit is set over ADB for one car.
        "geely_hud_info" to typed("on" to KeyType.BOOLEAN, "temperature" to KeyType.BOOLEAN, "range" to KeyType.BOOLEAN,
            "x" to KeyType.INT, "y" to KeyType.INT, "w" to KeyType.INT, "h" to KeyType.INT),
        // The steering wheel keys: zoom, joystick, Siri and what each key was taught to be ("key_<ROLE>").
        "diplay_wheel_map_zoom" to typed(
            "enabled" to KeyType.BOOLEAN, "behaviour" to KeyType.STRING, "joystick" to KeyType.BOOLEAN,
            "joystick_auto_off" to KeyType.BOOLEAN, "media_play_pause" to KeyType.BOOLEAN, "siri_key" to KeyType.BOOLEAN,
            "siri_double_press" to KeyType.BOOLEAN, "siri_double_press_interval" to KeyType.INT,
            "siri_trigger_delay" to KeyType.INT, prefixTypes = mapOf("key_" to KeyType.STRING),
        ),
        "diplay_call_music" to typed("pause_during_call" to KeyType.BOOLEAN),
        // The switch only: the window sizes it keeps are the car's.
        "diplay_split_screen" to typed("enabled" to KeyType.BOOLEAN),
        "diplay_byd_outputs" to typed(
            "video_while_parked" to KeyType.BOOLEAN, "phone_audio_route_experimental" to KeyType.BOOLEAN,
            "phone_audio_route_apps_experimental" to KeyType.BOOLEAN, "carplay_call_controls_experimental" to KeyType.BOOLEAN,
        ),
        "diplay_carplay_dock" to typed("dock" to KeyType.STRING),
        "diplay_early_start" to typed("enabled" to KeyType.BOOLEAN),
        // The switch only: the rest is the last release found.
        "diplay_update_availability" to typed("background_checks" to KeyType.BOOLEAN),
        "diplay_mconfig_commands" to typed("enabled" to KeyType.BOOLEAN),
        // The switch only: "authorized" records a permission the car gave, not a choice.
        "diplay_navigation_wheel" to typed("enabled" to KeyType.BOOLEAN),
        "diplay_side_panel" to typed("carplay_sixths" to KeyType.INT),
    )

    /** The settings files a backup carries; SettingsBackupFilesTest checks every other one is left out on purpose. */
    internal val fileNames: Set<String> get() = FILES.keys

    private fun typed(vararg types: Pair<String, KeyType>, prefixTypes: Map<String, KeyType> = emptyMap()) =
        Policy.Allow(types.map { it.first }.toSet(), prefixTypes.keys.toList(), types.toMap(), prefixTypes = prefixTypes)

    private enum class KeyType { BOOLEAN, INT, STRING }

    private sealed interface Policy {
        fun includes(key: String): Boolean
        fun typeOf(key: String): KeyType?

        data class Allow(
            val keys: Set<String>,
            val prefixes: List<String> = emptyList(),
            val types: Map<String, KeyType> = emptyMap(),
            val excludedPrefixes: List<String> = emptyList(),
            /** Types of keys allowed by a prefix only; a key listed by name keeps [types] or the stored type. */
            val prefixTypes: Map<String, KeyType> = emptyMap(),
        ) : Policy {
            override fun includes(key: String) =
                (key in keys || prefixes.any(key::startsWith)) && excludedPrefixes.none(key::startsWith)
            override fun typeOf(key: String) = types[key]
                ?: if (key in keys) null else prefixTypes.entries.firstOrNull { key.startsWith(it.key) }?.value
        }
    }

    /**
     * One `<file>.<key>=<value>` line per stored setting that travels, by file and key: what the detailed log
     * records when a CarPlay session starts. The allow list keeps pairing keys and the hotspot's details out.
     */
    fun snapshot(context: Context): List<String> = FILES.flatMap { (name, policy) ->
        context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            .filterKeys { policy.includes(it) }
            .filterValues { it != null && it !is ByteArray }
            .toSortedMap()
            .map { (key, value) -> "$name.$key=$value" }
    }

    fun export(context: Context, appVersion: String): ByteArray {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("app", appVersion)
        root.put("exportedAt", System.currentTimeMillis())
        val files = JSONObject()
        for ((name, policy) in FILES) {
            val values = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
                .filterKeys { policy.includes(it) }
                .filterValues { it !is ByteArray }
                .mapValues { it.value!! }
            if (values.isEmpty()) continue
            val file = JSONObject()
            for ((key, value) in values) file.put(key, jsonValue(value))
            files.put(name, file)
        }
        root.put("settings", files)
        return root.toString(2).toByteArray(Charsets.UTF_8)
    }

    fun import(context: Context, document: ByteArray): SettingsImportOutcome {
        val root = runCatching { JSONObject(document.toString(Charsets.UTF_8)) }.getOrNull()
            ?: return SettingsImportOutcome(0, 0, invalid = true)
        if (root.optString("format") != FORMAT || root.optInt("version", Int.MIN_VALUE) !in 1..VERSION) {
            return SettingsImportOutcome(0, 0, invalid = true)
        }
        val files = root.optJSONObject("settings")
            ?: return SettingsImportOutcome(0, 0, invalid = true)
        var applied = 0
        var skipped = 0
        for (name in files.keys()) {
            val policy = FILES[name]
            val file = files.optJSONObject(name)
            if (policy == null || file == null) {
                skipped += files.optJSONObject(name)?.length() ?: 1
                continue
            }
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val current = prefs.all
            val editor = prefs.edit()
            for (key in file.keys()) {
                val value = file.opt(key)
                if (!policy.includes(key) || value === JSONObject.NULL) {
                    skipped++
                    continue
                }
                val declared = policy.typeOf(key)
                val stored = if (declared != null) storeTyped(editor, key, value, declared) else when (val target = current[key]) {
                    is Boolean -> if (value is Boolean) { editor.putBoolean(key, value); true } else false
                    is Int -> integral(value)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.let { editor.putInt(key, it.toInt()); true } ?: false
                    is Long -> integral(value)?.let { editor.putLong(key, it); true } ?: false
                    is Float -> decimal(value)?.let { editor.putFloat(key, it); true } ?: false
                    is String -> if (value is String) { editor.putString(key, value); true } else false
                    is Set<*> -> stringSet(value)?.let { editor.putStringSet(key, it); true } ?: false
                    null -> inferred(editor, key, value)
                    else -> false
                }
                if (stored) applied++ else skipped++
            }
            // The restored HUD mode is a choice, not the menu's move: nothing takes the HUD back off after it.
            if (name == "geely_cluster_map" && file.has("hud_mode")) editor.remove(GeelyClusterMap.KEY_HUD_MODE_BY_MENU)
            editor.apply()
            if (name == "geely_cluster_map" && before113(root.optString("app"))) GeelyClusterMap.forgetOldHudDefaults(context)
        }
        return SettingsImportOutcome(applied, skipped, invalid = false)
    }

    /** Until 1.13 a backup could carry the HUD map's defaults of its time as if they were chosen. */
    private fun before113(appVersion: String): Boolean {
        val (major, minor) = Regex("""^(\d+)\.(\d+)""").find(appVersion)?.destructured ?: return true
        return major.toInt() < 1 || (major.toInt() == 1 && minor.toInt() < 13)
    }

    private fun storeTyped(editor: Editor, key: String, value: Any?, type: KeyType): Boolean = when (type) {
        KeyType.BOOLEAN -> if (value is Boolean) { editor.putBoolean(key, value); true } else false
        KeyType.INT -> integral(value)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.let { editor.putInt(key, it.toInt()); true } ?: false
        KeyType.STRING -> if (value is String) { editor.putString(key, value); true } else false
    }

    private fun inferred(editor: Editor, key: String, value: Any?): Boolean = when (value) {
        is Boolean -> { editor.putBoolean(key, value); true }
        is String -> { editor.putString(key, value); true }
        else -> {
            val integral = integral(value)
            when {
                integral != null && integral in Int.MIN_VALUE..Int.MAX_VALUE -> { editor.putInt(key, integral.toInt()); true }
                integral != null -> { editor.putLong(key, integral); true }
                else -> decimal(value)?.let { editor.putFloat(key, it); true } ?: false
            }
        }
    }

    private fun integral(value: Any?): Long? {
        val number = value as? Number ?: return null
        val double = number.toDouble()
        if (!double.isFinite() || double % 1.0 != 0.0 || double < Long.MIN_VALUE || double > Long.MAX_VALUE) return null
        return double.toLong()
    }

    private fun decimal(value: Any?): Float? {
        val number = value as? Number ?: return null
        val double = number.toDouble()
        if (!double.isFinite()) return null
        val float = double.toFloat()
        return float.takeIf { it.isFinite() }
    }

    private fun stringSet(value: Any?): Set<String>? {
        val array = value as? JSONArray ?: return null
        val result = LinkedHashSet<String>()
        for (index in 0 until array.length()) {
            val element = array.opt(index) as? String ?: return null
            result.add(element)
        }
        return result
    }

    private fun jsonValue(value: Any): Any = when (value) {
        is Set<*> -> JSONArray().apply { value.forEach { put(it.toString()) } }
        is Float -> value.toDouble()
        else -> value
    }
}
