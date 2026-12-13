package com.shilapi.xcertplay

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import com.shilapi.xcertplay.ExperimentKeys as Key
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.media.MtkDecoderTuning
import com.shilapi.xcertplay.network.CarHotspotSettings
import com.shilapi.xcertplay.setup.CarMake
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** The groups of the Experiments page, in page order. */
internal enum class ExperimentGroup { CONNECTION, DISPLAY, AUDIO, DASHBOARD, WHEEL }

/**
 * An experimental feature. The Experiments page, its "Enabled" count, "Turn off all" and the diagnostic
 * report are all built from [Experiments.all]; see AGENTS.md for when a feature belongs here.
 *
 * [state] is null for an action (check, apply, restore) whose effect DiPlay cannot read back: such a feature
 * is not counted and "Turn off all" leaves it alone. [turnOff] only saves "off"; the page applies what the
 * change needs, such as the reconnect bar. [available] is false where the feature cannot run on this head
 * unit; the page does not show it then.
 */
internal class Experiment(
    val key: String,
    val title: Int,
    val group: ExperimentGroup,
    val state: ((Context) -> Boolean)?,
    /** Saves on or off, nothing else; null for an action. */
    val save: ((Context, Boolean) -> Unit)? = null,
    val available: (Context) -> Boolean = { true },
) {
    val turnOff: ((Context) -> Unit)? = save?.let { set -> { context: Context -> set(context, false) } }
}

internal object Experiments {
    private val mtkDecoders = ConcurrentHashMap<String, Boolean>()

    private fun mtkDecoderPresent(context: Context): Boolean {
        val hevc = AirPlayPersistence.loadHevcEnabled(context)
        if (hevc && AirPlayPersistence.loadHevcSoftwareDecoderEnabled(context)) return false
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        return mtkDecoders.getOrPut(mime) { runCatching { MtkDecoderTuning.selectedDecoderName(mime) != null }.getOrDefault(false) }
    }

    private fun clusterMap(context: Context) = AirPlayPersistence.loadClusterMapEnabled(context)

    private fun carHotspot(context: Context) =
        AirPlayPersistence.loadWirelessHotspotMode(context) == com.shilapi.xcertplay.orchestration.WirelessHotspotMode.MANUAL

    private fun switch(
        key: String, title: Int, group: ExperimentGroup, load: (Context) -> Boolean, save: (Context, Boolean) -> Unit,
        available: (Context) -> Boolean = { true },
    ) = Experiment(key, title, group, load, save, available)

    val all: List<Experiment> = listOf(
        // Works on the car's own hotspot, the only mode that uses its saved details.
        switch(Key.HOTSPOT_IMPORT, R.string.settings_car_hotspot_config_title, ExperimentGroup.CONNECTION,
            CarHotspotSettings::configWrite, CarHotspotSettings::setConfigWrite,
            available = { carHotspot(it) && com.shilapi.xcertplay.network.CarHotspotConfigWrite.supported() }),
        Experiment(Key.WIFI_SINGLE_CHANNEL, R.string.settings_wifi_single_channel_title, ExperimentGroup.CONNECTION,
            state = null),
        Experiment(Key.BOOT_REPAIR, R.string.boot_start_repair, ExperimentGroup.CONNECTION, state = null),

        switch(Key.SCREEN_GESTURES, R.string.settings_screen_gestures_title, ExperimentGroup.DISPLAY,
            ScreenGestureSettings::enabled, ScreenGestureSettings::setEnabled),
        switch(Key.SMOOTH_VIDEO, R.string.smooth_video, ExperimentGroup.DISPLAY,
            AirPlayPersistence::loadSmoothVideo, AirPlayPersistence::saveSmoothVideo),
        switch(Key.DIRECT_VIDEO_OUTPUT, R.string.settings_direct_video_output, ExperimentGroup.DISPLAY,
            AirPlayPersistence::loadDirectVideoOutput, AirPlayPersistence::saveDirectVideoOutput),
        switch(Key.LOW_LATENCY_DECODER, R.string.settings_low_latency_decoder, ExperimentGroup.DISPLAY,
            AirPlayPersistence::loadLowLatencyDecoder, AirPlayPersistence::saveLowLatencyDecoder),
        switch(Key.MTK_DECODER, R.string.settings_mtk_decoder_tuning, ExperimentGroup.DISPLAY,
            AirPlayPersistence::loadMtkDecoderTuning, AirPlayPersistence::saveMtkDecoderTuning,
            available = ::mtkDecoderPresent),

        switch(Key.BUFFERED_MUSIC, R.string.main_buffered_audio, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadMainBufferedAudio, AirPlayPersistence::saveMainBufferedAudio),
        switch(Key.SPEECH_WITHOUT_LOW_RATES, R.string.settings_speech_without_low_rates, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadSpeechWithout8And16Khz, AirPlayPersistence::saveSpeechWithout8And16Khz),
        switch(Key.CALL_AT_CALL_RATE, R.string.settings_call_at_call_rate, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadCallAtCallRate, AirPlayPersistence::saveCallAtCallRate),
        switch(Key.ECHO_CANCELLATION, R.string.call_echo_cancellation, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadCallEchoCancellation, AirPlayPersistence::saveCallEchoCancellation),
        switch(Key.VOICE_FILTER, R.string.call_voice_filter, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadCallVoiceFilter, AirPlayPersistence::saveCallVoiceFilter),
        switch(Key.VOICE_LOSS_CONCEALMENT, R.string.settings_voice_loss_concealment, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadVoiceLossConcealment, AirPlayPersistence::saveVoiceLossConcealment),
        switch(Key.PHONE_AUDIO_ROUTE, R.string.phone_audio_route, ExperimentGroup.AUDIO,
            CarOutputSettings::phoneAudioRoute, CarOutputSettings::setPhoneAudioRoute),
        switch(Key.PHONE_AUDIO_ROUTE_APPS, R.string.phone_audio_route_apps, ExperimentGroup.AUDIO,
            CarOutputSettings::phoneAudioRouteApps, CarOutputSettings::setPhoneAudioRouteApps),
        switch(Key.MEDIA_KEY_FOCUS_OFF, R.string.settings_disable_media_key_audio_focus, ExperimentGroup.AUDIO,
            AirPlayPersistence::loadDisableMediaKeyAudioFocus, AirPlayPersistence::saveDisableMediaKeyAudioFocus),

        switch(Key.CLUSTER_MAP, R.string.carplay_map_on_instrument_cluster_experimental, ExperimentGroup.DASHBOARD,
            AirPlayPersistence::loadClusterMapEnabled, AirPlayPersistence::saveClusterMapEnabled),
        // The HUD takes the dashboard map's window and stream, so only with that map on and where it can open.
        switch(Key.HUD_MAP, R.string.settings_hud_map_mode, ExperimentGroup.DASHBOARD,
            GeelyClusterMap::hudMode, GeelyClusterMap::saveHudMode,
            available = { clusterMap(it) && GeelyClusterMap.available(it) }),
        switch(Key.CLUSTER_MUSIC, R.string.settings_cluster_music, ExperimentGroup.DASHBOARD,
            ClusterMusicSettings::enabled, ClusterMusicSettings::saveEnabled, available = ::clusterMap),
        switch(Key.CALL_CARD, R.string.settings_call_card_title, ExperimentGroup.DASHBOARD,
            CallCardSettings::enabled, CallCardSettings::setEnabled, available = ::clusterMap),

        switch(Key.MCONFIG_COMMANDS, R.string.settings_mconfig_commands_title, ExperimentGroup.WHEEL,
            MConfigCommands::enabled, MConfigCommands::setEnabled),
        // The key reaches apps as ECARX's input service broadcast, so only where ECARX's car SDK is.
        switch(Key.VOICE_KEY_SIRI, R.string.settings_voice_key_siri_title, ExperimentGroup.WHEEL,
            VoiceKeySiri::enabled, VoiceKeySiri::setEnabled, available = { EcarxWheelSpeed.present() }),
        switch(Key.NAVIGATION_WHEEL_VOLUME, R.string.settings_navigation_wheel_volume, ExperimentGroup.WHEEL,
            NavigationWheelSettings::enabled, NavigationWheelSettings::setEnabled),
        switch(Key.EXTERNAL_CONTROLLER, R.string.settings_external_controller, ExperimentGroup.WHEEL,
            AirPlayPersistence::loadExternalController, AirPlayPersistence::saveExternalController),
        switch(Key.CALL_KEYS, R.string.carplay_call_controls_experimental, ExperimentGroup.WHEEL,
            CarOutputSettings::carPlayCallControls, CarOutputSettings::setCarPlayCallControls),
    )

    fun byKey(key: String): Experiment = all.first { it.key == key }

    /** What the Experiments page shows on this head unit, in page order. */
    fun shown(context: Context, make: CarMake): List<Experiment> {
        val hidden = SettingsInformationArchitecture.hiddenExperiments(make)
        return all.filter { it.key !in hidden && runCatching { it.available(context) }.getOrDefault(false) }
    }

    /** Reads each switch first: only the ones that are on pay for the availability check (decoder lists and the like). */
    fun enabled(context: Context, make: CarMake): List<Experiment> {
        val hidden = SettingsInformationArchitecture.hiddenExperiments(make)
        return all.filter { it.key !in hidden && isOn(context, it) && runCatching { it.available(context) }.getOrDefault(false) }
    }

    fun isOn(context: Context, experiment: Experiment): Boolean =
        runCatching { experiment.state?.invoke(context) }.getOrNull() == true

    /** The report block: each feature's state on this car, and when the driver last changed it. */
    fun report(context: Context, make: CarMake, nowMillis: Long = System.currentTimeMillis()): List<String> {
        val hidden = SettingsInformationArchitecture.hiddenExperiments(make)
        val shown = shown(context, make)
        val lines = mutableListOf("enabled ${shown.count { isOn(context, it) }} of ${shown.count { it.state != null }} " +
            "switches shown on this car (${make.name})")
        for (experiment in all) {
            val where = when {
                experiment.key in hidden -> "hidden on ${make.name}"
                experiment !in shown -> "unavailable here"
                else -> null
            }
            val state = when {
                experiment.state == null -> "action" + (ExperimentLog.lastAction(context, experiment.key)?.let { ", last $it" } ?: "")
                isOn(context, experiment) -> "on"
                else -> "off"
            }
            val changed = ExperimentLog.changedAt(context, experiment.key)
                ?.let { "changed ${ExperimentLog.reportTime(it)} (${(nowMillis - it).coerceAtLeast(0) / 60_000} min ago)" }
                ?: "never changed"
            lines += listOfNotNull(experiment.key + ": " + state, where, changed).joinToString(", ")
        }
        return lines
    }
}

/**
 * `exp <key>: …` lines in the session log. While a CarPlay window runs they go into its log; otherwise
 * they are added to the last session's log file, so a report shows switches made between sessions too.
 * The time of each switch is kept apart, for the report's summary.
 */
internal object ExperimentLog {
    private const val PREFS = "diplay_experiments"
    private const val CHANGED = "changed."
    private const val LAST_ACTION = "action."

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun word(on: Boolean) = if (on) "on" else "off"

    /** The driver switched [key] to [on]. [reason] says what else did it, such as "turn off all". */
    fun toggled(context: Context, key: String, on: Boolean, reason: String? = null,
        nowMillis: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(CHANGED + key, nowMillis).apply()
        write(context, Key.line(key, "${word(!on)} → ${word(on)}" + (reason?.let { " ($it)" } ?: "")), nowMillis)
    }

    /** An action of a feature without an on/off state, such as "apply ok"; the report shows the last one. */
    fun action(context: Context, key: String, result: String, nowMillis: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(CHANGED + key, nowMillis)
            .putString(LAST_ACTION + key, "$result at ${reportTime(nowMillis)}").apply()
        write(context, Key.line(key, result), nowMillis)
    }

    /** What the feature did while it ran: applied, refused, fallback or error. */
    fun event(context: Context, key: String, event: String, nowMillis: Long = System.currentTimeMillis()) {
        count(key, event)
        write(context, Key.line(key, event), nowMillis)
    }

    /**
     * A step too frequent or too fine for every session log (each key press, each format the iPhone opened):
     * written only while the detailed log is on ([DetailedLog]). Off, it costs one cached read.
     */
    fun detail(context: Context, key: String, event: String, nowMillis: Long = System.currentTimeMillis()) {
        if (!DetailedLog.enabled(context)) return
        event(context, key, event, nowMillis)
    }

    /** As [detail], for a hot path (each key press): [event] builds its text only while the detailed log is on. */
    inline fun detail(context: Context, key: String, event: () -> String) {
        if (DetailedLog.enabled(context)) event(context, key, event())
    }

    /**
     * A step of the car hotspot import for its `exp` line. A shell's reply and an exception's message stay out:
     * they may quote what the car saved; an exception's class stays. The report drops every line that names a
     * password or passphrase, so the step calls it the Wi-Fi key instead.
     */
    fun hotspotImportStep(line: String): String {
        val text = line.removePrefix("car hotspot config: ")
        val failed = FAILED.find(text)
        val step = if (failed == null) text else {
            val rest = text.substring(failed.range.last + 1).trimStart(':', ' ')
            val error = ERROR_CLASS.find(rest)?.value?.takeIf { DiagnosticRedactor.redact(it) != null }
            text.substring(0, failed.range.last + 1) + (error?.let { " ($it)" } ?: "")
        }
        return step.replace(PASS_WORD, "Wi-Fi key")
    }

    private val FAILED = Regex("\\bfailed\\b")
    private val ERROR_CLASS = Regex("^[A-Z][A-Za-z0-9]*(Exception|Error)\\b")
    private val PASS_WORD = Regex("(?i)pass(word|phrase)")

    /** As [event], for a whole `exp <key>: …` line from code that cannot reach this object (the `shared` module). */
    fun eventLine(context: Context, line: String) {
        val match = EXP_LINE.matchEntire(line)
        if (match == null) write(context, line, System.currentTimeMillis())
        else event(context, match.groupValues[1], match.groupValues[2])
    }

    private val EXP_LINE = Regex("exp ([a-z_]+): (.*)", RegexOption.DOT_MATCHES_ALL)

    /** Events of this CarPlay window, per experiment: all, applied, refused, fallback, error. */
    private val sessionCounts = ConcurrentHashMap<String, IntArray>()
    /** The token [sessionStarted] gave the window whose session this is; null once it ended. */
    private val sessionOwner = java.util.concurrent.atomic.AtomicReference<Any?>(null)
    private val OUTCOMES = listOf("applied", "refused", "fallback", "error")

    /** An event counted for the session summary but not written: see [ExperimentKeys.count]. */
    fun countOnly(key: String, event: String) = count(key, event)

    private fun count(key: String, event: String) {
        val counts = sessionCounts.getOrPut(key) { IntArray(5) }
        synchronized(counts) {
            counts[0]++
            val kind = OUTCOMES.indexOfFirst { event.startsWith(it) }
            if (kind >= 0) counts[kind + 1]++
        }
    }

    /**
     * A CarPlay window opened. With the detailed log on: each experiment that is on and since when, then the
     * settings this session starts with, one line per key, from the backup's allow list (no pairing keys, no
     * hotspot details; the redactor drops what slips through). Returns the window's token for [sessionEnded].
     */
    fun sessionStarted(context: Context, make: CarMake): Any {
        val owner = Any()
        sessionCounts.clear()
        sessionOwner.set(owner)
        // A failing settings snapshot must not cost the window its summary: the token is already set.
        if (DetailedLog.enabled(context)) runCatching { writeSessionStart(context, make) }
        return owner
    }

    private fun writeSessionStart(context: Context, make: CarMake) {
        val now = System.currentTimeMillis()
        for (experiment in Experiments.enabled(context, make)) {
            val since = changedAt(context, experiment.key)?.let { "on since ${reportTime(it)}" } ?: "on, never switched"
            write(context, Key.line(experiment.key, since), now)
        }
        runCatching { com.shilapi.xcertplay.backup.SettingsBackupCodec.snapshot(context) }
            .getOrElse { listOf("unavailable: ${errorName(it)}") }
            .forEach { write(context, "settings $it", now) }
    }

    /**
     * The window that holds [owner], the token of its [sessionStarted], is closing: with the detailed log on, how
     * each experiment fared in it. Once per window, whichever end of the session comes first. An older window
     * that closes after a newer one opened holds a stale token and writes nothing: the session is the newer one's.
     */
    fun sessionEnded(context: Context, make: CarMake, owner: Any?) {
        if (owner == null || !sessionOwner.compareAndSet(owner, null)) return
        if (!DetailedLog.enabled(context)) return
        val now = System.currentTimeMillis()
        val keys = (Experiments.enabled(context, make).map { it.key } + sessionCounts.keys).distinct()
        for (key in keys) {
            val counts = sessionCounts[key]?.let { synchronized(it) { it.copyOf() } } ?: IntArray(5)
            write(context, Key.line(key, "session summary events=${counts[0]} applied=${counts[1]} " +
                "refused=${counts[2]} fallback=${counts[3]} errors=${counts[4]}"), now)
        }
    }

    fun changedAt(context: Context, key: String): Long? =
        prefs(context).getLong(CHANGED + key, -1L).takeIf { it >= 0 }

    fun lastAction(context: Context, key: String): String? = prefs(context).getString(LAST_ACTION + key, null)

    /** The line a CarPlay session log starts with: which experiments this session runs with. */
    fun activeLine(context: Context, make: CarMake): String =
        "exp active: " + Experiments.enabled(context, make).joinToString(", ") { it.key }.ifEmpty { "none" }

    /** An exception's class for an event line. A name the report would drop (BadTokenException) is described instead. */
    fun errorName(error: Throwable?): String {
        val name = error?.javaClass?.simpleName ?: return "unknown error"
        return when {
            DiagnosticRedactor.redact(name) != null -> name
            error is android.view.WindowManager.BadTokenException -> "WindowManager refused the window"
            else -> "an error the report does not name"
        }
    }

    internal fun reportTime(millis: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))

    private fun write(context: Context, line: String, nowMillis: Long) = SessionLogLines.append(context, line, nowMillis)
}
