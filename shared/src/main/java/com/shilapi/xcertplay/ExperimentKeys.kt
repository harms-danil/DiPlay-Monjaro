package com.shilapi.xcertplay

/**
 * The names of DiPlay's experimental features. One name per feature on the Experiments page, in the
 * diagnostic report and in every `exp <key>: …` log line, so a report can be searched for one feature.
 */
object ExperimentKeys {
    const val HOTSPOT_JOIN = "hotspot_join"
    const val HOTSPOT_IMPORT = "hotspot_import"
    const val HOTSPOT_ROOT_READ = "hotspot_root_read"
    const val SCREEN_GESTURES = "screen_gestures"
    const val MCONFIG_COMMANDS = "mconfig_commands"
    const val VOICE_KEY_SIRI = "voice_key_siri"
    const val WIFI_SINGLE_CHANNEL = "wifi_single_channel"
    const val BOOT_REPAIR = "boot_repair"
    const val EARLY_START = "early_start"
    const val HARMAN_FULLSCREEN = "harman_fullscreen"
    const val SAME_TASK = "same_task"
    const val SIDE_PANEL = "side_panel"
    const val SMOOTH_VIDEO = "smooth_video"
    const val DIRECT_VIDEO_OUTPUT = "direct_video_output"
    const val LOW_LATENCY_DECODER = "low_latency_decoder"
    const val MTK_DECODER = "mtk_decoder"
    const val BUFFERED_MUSIC = "buffered_music"
    const val SPEECH_WITHOUT_LOW_RATES = "speech_without_low_rates"
    const val CALL_AT_CALL_RATE = "call_at_call_rate"
    const val CAR_BLUETOOTH_AUDIO = "car_bluetooth_audio"
    const val ECHO_CANCELLATION = "echo_cancellation"
    const val VOICE_FILTER = "voice_filter"
    const val PHONE_AUDIO_ROUTE = "phone_audio_route"
    const val PHONE_AUDIO_ROUTE_APPS = "phone_audio_route_apps"
    const val MEDIA_KEY_FOCUS_OFF = "media_key_focus_off"
    const val BYD_CALL_POPUP = "byd_call_popup"
    const val AMBIENT_LIGHTING = "ambient_lighting"
    const val CLUSTER_MAP = "cluster_map"
    const val CLUSTER_SPEEDOMETER = "cluster_speedometer"
    const val CLUSTER_MUSIC = "cluster_music"
    const val CALL_CARD = "call_card"
    const val ADB_CLUSTER = "adb_cluster"
    const val PLATFORM21_CLUSTER = "platform21_cluster"
    const val FCE_CLUSTER_GUIDANCE = "fce_cluster_guidance"
    const val NAVIGATION_WHEEL_VOLUME = "navigation_wheel_volume"
    const val EXTERNAL_CONTROLLER = "external_controller"
    const val CALL_KEYS = "call_keys"

    /** The log line for [event] of the feature [key]: `exp <key>: <event>`. */
    fun line(key: String, event: String): String = "exp $key: $event"
}
