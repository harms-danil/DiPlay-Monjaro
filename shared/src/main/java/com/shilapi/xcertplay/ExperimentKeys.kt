package com.shilapi.xcertplay

/**
 * The names of DiPlay's experimental features. One name per feature on the Experiments page, in the
 * diagnostic report and in every `exp <key>: …` log line, so a report can be searched for one feature.
 *
 * A feature promoted out of Experiments keeps its name for its run-time `exp <key>: …` lines, so reports from
 * before and after the promotion search alike: [DIRECT_VIDEO_OUTPUT], [LOW_LATENCY_DECODER], [BUFFERED_MUSIC],
 * [CLUSTER_MAP] and [HUD_MAP] (1.4.0).
 */
object ExperimentKeys {
    const val HOTSPOT_IMPORT = "hotspot_import"
    const val SCREEN_GESTURES = "screen_gestures"
    const val MCONFIG_COMMANDS = "mconfig_commands"
    const val VOICE_KEY_SIRI = "voice_key_siri"
    const val WIFI_SINGLE_CHANNEL = "wifi_single_channel"
    const val BOOT_REPAIR = "boot_repair"
    const val DIRECT_VIDEO_OUTPUT = "direct_video_output"
    const val LOW_LATENCY_DECODER = "low_latency_decoder"
    const val MTK_DECODER = "mtk_decoder"
    const val BUFFERED_MUSIC = "buffered_music"
    const val SPEECH_WITHOUT_LOW_RATES = "speech_without_low_rates"
    const val CALL_AT_CALL_RATE = "call_at_call_rate"
    const val ECHO_CANCELLATION = "echo_cancellation"
    const val VOICE_FILTER = "voice_filter"
    const val PHONE_AUDIO_ROUTE = "phone_audio_route"
    const val PHONE_AUDIO_ROUTE_APPS = "phone_audio_route_apps"
    const val MEDIA_KEY_FOCUS_OFF = "media_key_focus_off"
    const val CLUSTER_MAP = "cluster_map"
    const val CLUSTER_MUSIC = "cluster_music"
    const val CALL_CARD = "call_card"
    const val HUD_MAP = "hud_map"
    const val NAVIGATION_WHEEL_VOLUME = "navigation_wheel_volume"
    const val EXTERNAL_CONTROLLER = "external_controller"
    const val CALL_KEYS = "call_keys"
    const val VOICE_LOSS_CONCEALMENT = "voice_loss_concealment"

    /** The log line for [event] of the feature [key]: `exp <key>: <event>`. */
    fun line(key: String, event: String): String = "exp $key: $event"

    /**
     * Set by `common` when DiPlay starts: writes a whole `exp <key>: …` line into the session log and counts it
     * for the session summary. Shared code without a diagnostic callback of its own reports through [event].
     */
    @Volatile var sink: ((String) -> Unit)? = null

    /** Set by `common`: counts an event for the session summary without writing a line. */
    @Volatile var counter: ((key: String, event: String) -> Unit)? = null

    /** An event too frequent to write each time: the session summary counts it all the same. */
    fun count(key: String, event: String) {
        runCatching { counter?.invoke(key, event) }
    }

    /** Set by `common`: whether the detailed log is on, so [detail] lines are wanted. */
    @Volatile var detailedLogOn: () -> Boolean = { false }

    /** What the feature did: applied, refused, fallback or error. Dropped before `common` sets [sink]. */
    fun event(key: String, event: String) {
        runCatching { sink?.invoke(line(key, event)) }
    }

    /** A finer step, written only while the detailed log is on. */
    fun detail(key: String, event: String) {
        if (runCatching { detailedLogOn() }.getOrDefault(false)) event(key, event)
    }
}
