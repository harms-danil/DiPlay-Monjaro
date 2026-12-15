package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit

/**
 * The volume knob's press on the Geely/ECARX wheel and head unit.
 *
 * On the Monjaro (2026-12-11) the wheel's next and previous keys reach DiPlay's media session, but the
 * press that pauses the car's own player reaches no media session at all. The car most likely mutes
 * music with it. While a CarPlay session runs, DiPlay therefore watches Android's music mute: a mute
 * pauses the iPhone, and the unmute plays again only what that mute paused ([MuteMusicPause]).
 * Every mute change, and music volume reaching or leaving zero, goes to the wheel-key log, so a report
 * shows what the press really does on a car where nothing happens.
 *
 * The car's input service mutes music the same way for the wheel's mute key, which should only mute: the song
 * plays on, as in the car's own player. Before a mute pauses the iPhone, [GeelyMuteKey] reads which key the
 * service logged; the wheel's mute key leaves CarPlay playing. Without ADB the key is unknown and the mute
 * pauses, as before.
 *
 * The car's own key signals go to the wheel-key log and the session log too: its pause, resume and in-call mute
 * broadcasts, and the global settings its KX11 input service sets for the wheel's short presses. A drive then
 * shows a key that did something unexpected.
 */
internal object GeelyVolumeKnob {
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
    /** Set to 1 by the KX11 input service for the wheel's short presses, instead of a key event. */
    internal val CAR_KEY_SETTINGS = listOf("handle_next_action", "handle_prev_action", "handle_play_pause",
        "handle_voice_action", "handle_alice_action")

    private val main = Handler(Looper.getMainLooper())
    /** Asks which key muted, in the order the mutes came. */
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "diplay-volume-knob").apply { isDaemon = true } }
    }

    private var appContext: Context? = null
    private var controller: CarPlayController? = null
    private var pause = MuteMusicPause()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra(EXTRA_STREAM, -1)
            when (intent.action) {
                STREAM_MUTE_CHANGED -> {
                    val muted = intent.getBooleanExtra(EXTRA_MUTED, false)
                    WheelKeyLog.note("volume knob: stream $stream muted=$muted")
                    if (stream == AudioManager.STREAM_MUSIC) musicMuted(context, muted)
                }
                CAR_MUSIC_PAUSE, CAR_MUSIC_RESUME -> log(context, "car key: music " +
                    (if (intent.action == CAR_MUSIC_PAUSE) "pause" else "resume") +
                    " muteButton=${intent.getIntExtra("muteButton", -1)} muteVolume=${intent.getIntExtra("muteVolume", -1)}")
                CAR_CALL_MUTE -> log(context, "car key: mute in a call, " +
                    if (intent.getIntExtra(EXTRA_ACTION_TYPE, 0) == 1) "long press" else "short press")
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
        controller = next
        pause = MuteMusicPause()
        if (appContext != null) return
        runCatching {
            app.registerReceiver(receiver, IntentFilter().apply {
                addAction(STREAM_MUTE_CHANGED)
                addAction(VOLUME_CHANGED)
                addAction(CAR_MUSIC_PAUSE)
                addAction(CAR_MUSIC_RESUME)
                addAction(CAR_CALL_MUTE)
                // The in-call mute carries this category; a filter without it would not match.
                addCategory(Intent.CATEGORY_DEFAULT)
            })
            CAR_KEY_SETTINGS.forEach { name ->
                runCatching { app.contentResolver.registerContentObserver(Settings.Global.getUriFor(name), false, settingsObserver) }
            }
            appContext = app
        }.onFailure { WheelKeyLog.note("volume knob: watch failed ${it.javaClass.simpleName}") }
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
            val app = appContext ?: return
            val name = uri?.lastPathSegment ?: return
            if (name !in CAR_KEY_SETTINGS) return
            log(app, "car key: setting $name=${runCatching { Settings.Global.getString(app.contentResolver, name) }.getOrNull()}")
        }
    }

    /** Main thread. A mute that would pause CarPlay first asks which key it was, off the main thread. */
    private fun musicMuted(context: Context, muted: Boolean) {
        val app = context.applicationContext ?: context
        val ask = muted && controller?.iphonePlaying() == true
        val mutedAtMillis = System.currentTimeMillis()
        worker.execute {
            val found = if (ask) GeelyMuteKey.lastPressed(app, mutedAtMillis) else null
            main.post { onMusicMute(app, muted, found) }
        }
    }

    @Synchronized
    private fun onMusicMute(context: Context, muted: Boolean, found: GeelyMuteKey.Found?) {
        val target = controller ?: return
        found?.let { log(context, "volume knob: mute by ${it.key} (${it.detail})") }
        val playing = target.iphonePlaying()
        if (muted && playing && found?.key == MuteKey.WHEEL_MUTE) {
            // The wheel's mute key only mutes: the song plays on, and its unmute plays nothing.
            pause.onMute(true, playing = false)
            log(context, "volume knob: wheel mute key, CarPlay keeps playing")
            return
        }
        val button = when (pause.onMute(muted, playing)) {
            MuteMusicPause.Action.PAUSE -> CarPlayMediaButton.PAUSE
            MuteMusicPause.Action.PLAY -> CarPlayMediaButton.PLAY
            null -> return
        }
        val sent = target.sendMediaButton(button)
        if (sent) MediaPauseWitness.commandSent("volume knob ${if (muted) "mute" else "unmute"} -> CarPlay $button")
        log(context, "volume knob: ${if (muted) "mute paused" else "unmute played"} CarPlay sent=$sent")
    }

    /** To the report's wheel-key lines and to the session log, which the detailed log keeps. */
    private fun log(context: Context, text: String) {
        WheelKeyLog.note(text)
        runCatching { SessionLogLines.append(context, "Wheel keys: $text") }
    }
}

/** A mute pauses playing music; the unmute plays only what that mute paused. */
internal class MuteMusicPause {
    enum class Action { PAUSE, PLAY }

    private var muted = false
    private var pausedByMute = false

    @Synchronized
    fun onMute(nowMuted: Boolean, playing: Boolean): Action? {
        if (nowMuted == muted) return null
        muted = nowMuted
        return if (nowMuted) {
            pausedByMute = playing
            if (playing) Action.PAUSE else null
        } else {
            val resume = pausedByMute && !playing
            pausedByMute = false
            if (resume) Action.PLAY else null
        }
    }
}
