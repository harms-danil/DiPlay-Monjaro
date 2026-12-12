package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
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
 */
internal object GeelyVolumeKnob {
    /** Hidden AudioManager broadcasts, sent since Android 6. */
    private const val STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
    private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    private const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    private const val EXTRA_MUTED = "android.media.EXTRA_STREAM_VOLUME_MUTED"
    private const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    private const val EXTRA_PREVIOUS = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"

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
                    if (stream == AudioManager.STREAM_MUSIC) onMusicMute(muted)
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
        controller = next
        pause = MuteMusicPause()
        if (appContext != null) return
        runCatching {
            app.registerReceiver(receiver, IntentFilter().apply {
                addAction(STREAM_MUTE_CHANGED)
                addAction(VOLUME_CHANGED)
            })
            appContext = app
        }.onFailure { WheelKeyLog.note("volume knob: watch failed ${it.javaClass.simpleName}") }
    }

    @Synchronized
    fun stop() {
        controller = null
        appContext?.let { runCatching { it.unregisterReceiver(receiver) } }
        appContext = null
    }

    @Synchronized
    private fun onMusicMute(muted: Boolean) {
        val target = controller ?: return
        val button = when (pause.onMute(muted, target.iphonePlaying())) {
            MuteMusicPause.Action.PAUSE -> CarPlayMediaButton.PAUSE
            MuteMusicPause.Action.PLAY -> CarPlayMediaButton.PLAY
            null -> return
        }
        val sent = target.sendMediaButton(button)
        if (sent) MediaPauseWitness.commandSent("volume knob ${if (muted) "mute" else "unmute"} -> CarPlay $button")
        WheelKeyLog.note("volume knob: ${if (muted) "mute paused" else "unmute played"} CarPlay sent=$sent")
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
