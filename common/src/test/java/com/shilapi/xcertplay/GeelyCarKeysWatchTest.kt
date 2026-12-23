package com.shilapi.xcertplay

import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.CarPlayCallState
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.hud.CarPlayCalls
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/** The car's settings and broadcasts reach the iPhone through the watch a CarPlay session starts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GeelyCarKeysWatchTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val controller = mock(CarPlayController::class.java)

    @Before fun setUp() {
        ShadowBuild.setModel("KX11")
        `when`(controller.nowPlayingSnapshot()).thenReturn(CarPlayNowPlaying())
        `when`(controller.activeAirPlaySessionToken()).thenReturn(Any())
        `when`(controller.sendMediaButton(anyInt())).thenReturn(true)
        `when`(controller.iphonePlaying()).thenReturn(true)
        CarOutputSettings.setCarPlayCallControls(app, true)
        CarPlayMediaKeys.attach(app, controller)
        // The first reset seen may belong to a press from before the watch.
        flag("handle_play_pause", 0)
    }

    @After fun tearDown() {
        CarPlayMediaKeys.detach(controller)
        CarPlayCalls.end()
        CarOutputSettings.setCarPlayCallControls(app, false)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun flag(name: String, value: Int) {
        Settings.Global.putInt(app.contentResolver, name, value)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun ringing() = CarPlayCalls.onFrame(Iap2Messages.buildRaw(CarPlayCallState.CALL_STATE_UPDATE) {
        u8(2, 2); string(4, "call")
    })

    @Test fun theRollersFlagPausesTheIphone() {
        flag("handle_play_pause", 1)
        verify(controller).sendMediaButton(CarPlayMediaButton.PAUSE)
    }

    @Test fun aMuteLeavesTheIphonePlaying() {
        app.sendBroadcast(Intent("ecarx.intent.music.app.pause").putExtra("muteButton", 1))
        app.sendBroadcast(Intent("android.media.STREAM_MUTE_CHANGED_ACTION")
            .putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", 3).putExtra("android.media.EXTRA_STREAM_VOLUME_MUTED", true))
        shadowOf(Looper.getMainLooper()).idle()
        verify(controller, never()).sendMediaButton(anyInt())
    }

    @Test fun theInCallBroadcastAnswers() {
        ringing()
        app.sendBroadcast(Intent("ecarx.intent.action.ECARX_KEY_BLEPLAYPAUSE_EVENT"))
        shadowOf(Looper.getMainLooper()).idle()
        verify(controller).answerCall()
    }

    // The roller's long press comes as a play/pause key: it declines, and without a call it stays a music key.
    @Test fun theRollersLongPressDeclines() {
        assertFalse(CarPlayCallKeys.onKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true, controller))
        ringing()
        assertTrue(CarPlayCallKeys.onKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true, controller))
        assertTrue(CarPlayCallKeys.onKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false, controller))
        verify(controller).endCall()
    }

    // The media centre passing the short press on as a key must not hang up what it just answered.
    @Test fun theShortPressPassedOnAsAKeyDoesNotHangUp() {
        ringing()
        flag("handle_play_pause", 1)
        assertTrue(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, controller))
        verify(controller).answerCall()
        verify(controller, never()).endCall()
    }

    // On another ECARX car the key may be a short press: it hangs up nothing.
    @Test fun aPlayPauseKeyOnAnotherEcarxCarEndsNoCall() {
        ShadowBuild.setModel("Lynk 05")
        ringing()
        assertFalse(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, controller))
        CarPlayCallKeys.onKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true, controller)
        CarPlayCallKeys.onKey(app, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, false, controller)
        verify(controller, never()).endCall()
    }
}
