package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.CarPlayCallKeyPolicy.WheelPress
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit

/**
 * The Monjaro's wheel presses, as its input service (`ecarx.xsf.inputservice`, KX11 firmware 20.24.10) reports them
 * while a CarPlay session runs. No key event comes for a short press:
 *
 * - The roller's press sets the global setting `handle_play_pause` to 1, and the car's media centre sets it back
 *   within about 100 ms. The media centre only takes audio focus from DiPlay (2026-12-17–22: DiPlay went silent
 *   while the iPhone played on), so DiPlay pauses and plays the iPhone itself ([RollerPlayPause]). A long press
 *   comes as a play/pause media key.
 * - Next and previous set `handle_next_action` / `handle_prev_action`; the media centre then sends DiPlay's media
 *   session the media key. Here they only answer or decline a CarPlay call ([CarPlayCallKeys]).
 * - While Android counts a phone call (the car's Bluetooth phone), the service broadcasts the presses instead, for
 *   the car's phone. They answer a CarPlay call only when the car's phone is not connected.
 * - The mute key and the volume knob's press mute Android's music stream; the car tells them apart nowhere. A mute
 *   only mutes: CarPlay plays on, as the car's own player does (owner, 2026-12-22). Through 1.6.5 DiPlay asked the
 *   head unit's log over ADB which key it was, got no answer in 1.5 s, and paused CarPlay for both.
 *
 * Every signal goes to the wheel-key log and the session log, so a drive shows a key that did something unexpected.
 */
internal object GeelyCarKeys {
    /** Hidden AudioManager broadcasts, sent since Android 6. */
    private const val STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    private const val EXTRA_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED"
    private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    private const val EXTRA_PREVIOUS = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
    /** What the car's input service broadcasts for the knob's press and the wheel's mute key. */
    private const val CAR_MUSIC_PAUSE = "ecarx.intent.music.app.pause"
    private const val CAR_MUSIC_RESUME = "ecarx.intent.music.app.resume"
    /** The same keys during a call; the car's Bluetooth phone mutes the microphone. */
    private const val CAR_CALL_MUTE = "ecarx.intent.action.ECARX_KEY_MUTE_EVENT"
    private const val EXTRA_ACTION_TYPE = "ecarx.extra.ECARX_KEY_ACTION_TYPE"
    /** The wheel's presses during a call the car's Android knows of, and a wheel's own call key at any time. */
    private val CAR_CALL_PRESSES = mapOf(
        "ecarx.intent.action.ECARX_KEY_BLEPLAYPAUSE_EVENT" to WheelPress.ROLLER,
        "ecarx.intent.action.ECARX_KEY_RCALL_EVENT" to WheelPress.ROLLER,
        "ecarx.intent.action.ECARX_KEY_BLERIGHTMOVE_EVENT" to WheelPress.NEXT,
        "ecarx.intent.action.ECARX_KEY_BLELEFTMOVE_EVENT" to WheelPress.PREVIOUS,
    )
    private const val ROLLER_FLAG = "handle_play_pause"
    private const val NEXT_FLAG = "handle_next_action"
    private const val PREVIOUS_FLAG = "handle_prev_action"
    /** Set to 1 by the KX11 input service for the wheel's short presses, instead of a key event. */
    internal val CAR_KEY_SETTINGS = listOf(NEXT_FLAG, PREVIOUS_FLAG, ROLLER_FLAG,
        "handle_voice_action", "handle_alice_action")
    /** A play/pause this soon after the roller's short press is the car's media centre passing the same press on. */
    private const val SAME_PRESS_MILLIS = 1_000L

    private val LONG_ROLLER_BUILDS = listOf("kx11", "ex11")

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var controller: CarPlayController? = null
    private var presses = newPresses()

    /**
     * Whether a play/pause key is the roller's long press: only this input service, on the KX11 and EX11, is known to
     * send a short one its own way. On another car the key may be any press and must not hang up.
     */
    val longRollerIsPlayPause: Boolean get() = synchronized(this) { appContext != null } &&
        listOf(Build.PRODUCT, Build.DEVICE, Build.MODEL, Build.BOARD).any { id ->
            id != null && LONG_ROLLER_BUILDS.any { it in id.lowercase() }
        }

    /** Whether the roller's short press was just handled. */
    fun rollerJustPressed(): Boolean =
        synchronized(this) { presses }.rollerJustPressed(SystemClock.elapsedRealtime())

    private fun newPresses() = Presses(
        music = { index, source -> CarPlayMediaKeys.onExternalMediaKey(index, source) },
        iphonePlayedLast = { CarPlayMediaKeys.iphonePlayedLast() },
        carPhoneConnected = { CarPhoneAudioWatch.linkConnected() },
        otherCall = { inCall(it) },
        videoOpen = { CarPlayVideo.activity != null },
    )

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra(EXTRA_STREAM, -1)
            val long = intent.getIntExtra(EXTRA_ACTION_TYPE, 0) == 1
            when (val action = intent.action) {
                STREAM_MUTE_CHANGED ->
                    WheelKeyLog.note("volume knob: stream $stream muted=${intent.getBooleanExtra(EXTRA_MUTED, false)}")
                CAR_MUSIC_PAUSE, CAR_MUSIC_RESUME -> log(context, "car key: music " +
                    (if (action == CAR_MUSIC_PAUSE) "pause" else "resume") +
                    " muteButton=${intent.getIntExtra("muteButton", -1)} muteVolume=${intent.getIntExtra("muteVolume", -1)}")
                CAR_CALL_MUTE -> log(context, "car key: mute in a call, ${half(long)}")
                in CAR_CALL_PRESSES -> {
                    val (target, handler) = synchronized(this@GeelyCarKeys) { controller to presses }
                    handler.onCallBroadcast(context, target ?: return, action!!, long, SystemClock.elapsedRealtime())
                }
                VOLUME_CHANGED -> {
                    if (stream != AudioManager.STREAM_MUSIC) return
                    val value = intent.getIntExtra(EXTRA_VALUE, -1)
                    val previous = intent.getIntExtra(EXTRA_PREVIOUS, -1)
                    if ((value == 0) != (previous == 0)) WheelKeyLog.note("volume knob: music volume $previous -> $value")
                }
            }
        }
    }

    @Synchronized
    fun start(context: Context, next: CarPlayController) {
        if (!GeelyHeadUnit.detected && !GeelyEcarxHeadUnit.detected(context)) return
        val app = context.applicationContext ?: context
        if (controller !== next) presses = newPresses()
        controller = next
        if (appContext != null) return
        runCatching {
            app.registerReceiver(receiver, IntentFilter().apply {
                addAction(STREAM_MUTE_CHANGED)
                addAction(VOLUME_CHANGED)
                addAction(CAR_MUSIC_PAUSE)
                addAction(CAR_MUSIC_RESUME)
                addAction(CAR_CALL_MUTE)
                CAR_CALL_PRESSES.keys.forEach(::addAction)
                // Some of the car's broadcasts carry this category; a filter without it would not match them.
                addCategory(Intent.CATEGORY_DEFAULT)
            })
            CAR_KEY_SETTINGS.forEach { name ->
                runCatching { app.contentResolver.registerContentObserver(Settings.Global.getUriFor(name), false, settingsObserver) }
            }
            appContext = app
        }.onFailure { WheelKeyLog.note("car keys: watch failed ${it.javaClass.simpleName}") }
    }

    @Synchronized
    fun stop() {
        controller = null
        appContext?.let {
            runCatching { it.unregisterReceiver(receiver) }
            runCatching { it.contentResolver.unregisterContentObserver(settingsObserver) }
        }
        appContext = null
    }

    private val settingsObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
            val name = uri?.lastPathSegment ?: return
            if (name !in CAR_KEY_SETTINGS) return
            val (app, target, handler) = synchronized(this@GeelyCarKeys) { Triple(appContext, controller, presses) }
            if (app == null || target == null) return
            val value = runCatching { Settings.Global.getString(app.contentResolver, name) }.getOrNull()
            handler.onSetting(app, target, name, value, SystemClock.elapsedRealtime())
        }
    }

    private fun half(long: Boolean) = if (long) "long press" else "short press"

    /** To the report's wheel-key lines and to the session log, which the detailed log keeps. */
    private fun log(context: Context, text: String) {
        WheelKeyLog.note(text)
        runCatching { SessionLogLines.append(context, "Wheel keys: $text") }
    }

    /** What one session's presses do. Main thread. */
    internal class Presses(
        /** Sends a [CarPlayMediaButton] with the source for the log. */
        private val music: (index: Int, source: String) -> Unit,
        private val iphonePlayedLast: () -> Boolean,
        private val carPhoneConnected: () -> Boolean,
        /** Whether any call runs, another phone's or app's too. */
        private val otherCall: (Context) -> Boolean,
        /** Whether the car's own video player is on screen; the roller then drives it. */
        private val videoOpen: () -> Boolean = { false },
    ) {
        private val flags = mapOf(ROLLER_FLAG to CarFlagPress(), NEXT_FLAG to CarFlagPress(), PREVIOUS_FLAG to CarFlagPress())
        private val playPause = RollerPlayPause()
        @Volatile private var rollerAtMillis: Long? = null

        fun rollerJustPressed(nowMillis: Long): Boolean = rollerAtMillis?.let { nowMillis - it in 0 until SAME_PRESS_MILLIS } == true

        /** The setting [name] changed; it holds [value] now. */
        fun onSetting(context: Context, controller: CarPlayController, name: String, value: String?, nowMillis: Long) {
            log(context, "car key: setting $name=$value")
            if (flags[name]?.onChange(value, nowMillis) != true) return
            when (name) {
                ROLLER_FLAG -> onRoller(context, controller, nowMillis)
                NEXT_FLAG -> onSkip(context, controller, WheelPress.NEXT)
                PREVIOUS_FLAG -> onSkip(context, controller, WheelPress.PREVIOUS)
            }
        }

        /** Without a call the track changes by the media key the car sends next. */
        private fun onSkip(context: Context, controller: CarPlayController, press: WheelPress) {
            if (!CarPlayCallKeys.onWheelPress(context, press, controller)) CarPlayCallKeys.onNewMusicPress()
        }

        private fun onRoller(context: Context, controller: CarPlayController, nowMillis: Long) {
            if (CarPlayCallKeys.onWheelPress(context, WheelPress.ROLLER, controller)) {
                rollerAtMillis = nowMillis
                return
            }
            if (NavigationOutputs.carPlayCall() != null || otherCall(context)) {
                log(context, "wheel roller: a call runs, music left alone")
                return
            }
            if (videoOpen()) {
                rollerAtMillis = nowMillis
                music(CarPlayMediaButton.PLAY_PAUSE, "wheel roller")
                return
            }
            val playing = controller.iphonePlaying()
            val button = playPause.onPress(playing, iphonePlayedLast(), nowMillis)
            if (button == null) {
                log(context, "wheel roller: the iPhone did not play last, left to the car")
                return
            }
            rollerAtMillis = nowMillis
            music(button, "wheel roller")
            log(context, "wheel roller: CarPlay ${if (button == CarPlayMediaButton.PAUSE) "pause" else "play"} playing=$playing")
        }

        /** One of the broadcasts the car sends instead of the settings while Android counts a call. */
        fun onCallBroadcast(context: Context, controller: CarPlayController, action: String, long: Boolean, nowMillis: Long) {
            val short = CAR_CALL_PRESSES[action] ?: return
            val carPhone = carPhoneConnected()
            log(context, "car key: ${action.substringAfterLast('.')} ${half(long)} carPhone=$carPhone")
            if (carPhone) return
            val press = if (long && short == WheelPress.ROLLER) WheelPress.ROLLER_LONG else short
            if (CarPlayCallKeys.onWheelPress(context, press, controller) && press == WheelPress.ROLLER) rollerAtMillis = nowMillis
        }
    }
}

/**
 * Counts presses of a setting the car sets to 1 and back within about 100 ms. The value is read after the
 * notification, so a busy moment reads the reset for both (2026-12-15 20:07:24: 0 and 0, 1 ms apart); that is one
 * press. A single reset without its 1 is none: a press that is not there would pause music by itself.
 */
internal class CarFlagPress {
    private var pressedAtMillis: Long? = null
    /** The reset of a counted press is still to come; at the start it may be that of a press from before the watch. */
    private var awaitingReset = true
    private var loneResetAtMillis: Long? = null

    /** The setting changed and now holds [value]; true for a press. */
    fun onChange(value: String?, nowMillis: Long): Boolean {
        if (value == "1") {
            val repeated = awaitingReset && pressedAtMillis?.let { nowMillis - it < PRESS_MILLIS } == true
            pressedAtMillis = nowMillis
            awaitingReset = true
            loneResetAtMillis = null
            return !repeated
        }
        if (awaitingReset) {
            awaitingReset = false
            return false
        }
        val pair = loneResetAtMillis?.let { nowMillis - it < PRESS_MILLIS } == true
        loneResetAtMillis = if (pair) null else nowMillis
        return pair
    }

    private companion object {
        const val PRESS_MILLIS = 300L
    }
}

/**
 * Pause or play for the roller's press. The iPhone reports the change 0.4–1.4 s later (2026-12-17–22), so until then
 * a second press goes by the command sent, not by the old state. It plays only what the iPhone played last: over the
 * radio or another player the press is theirs.
 */
internal class RollerPlayPause {
    private var last: Int? = null
    private var lastAtMillis = 0L

    fun onPress(playing: Boolean, iphonePlayedLast: Boolean, nowMillis: Long): Int? {
        val recent = last?.takeIf { nowMillis - lastAtMillis < SETTLE_MILLIS }
        val plays = if (recent != null) recent == CarPlayMediaButton.PLAY else playing
        val button = when {
            plays -> CarPlayMediaButton.PAUSE
            recent != null || iphonePlayedLast -> CarPlayMediaButton.PLAY
            else -> return null
        }
        last = button
        lastAtMillis = nowMillis
        return button
    }

    private companion object {
        const val SETTLE_MILLIS = 2_000L
    }
}
