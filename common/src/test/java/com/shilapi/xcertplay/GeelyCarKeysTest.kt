package com.shilapi.xcertplay

import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.hud.CarPlayCallState
import com.shilapi.xcertplay.hud.CarPlayCalls
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowSystemClock

/** The Monjaro's wheel presses as its input service reports them: flags in Settings.Global and broadcasts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class GeelyCarKeysTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val controller = mock(CarPlayController::class.java)
    private val sent = mutableListOf<Int>()
    private val keys = GeelyCarKeys.Presses(
        music = { index, _ -> sent += index },
        iphonePlayedLast = { playedLast },
        carPhoneConnected = { carPhone },
        otherCall = { otherCall },
        videoOpen = { video },
    )
    private var playedLast = true
    private var carPhone = false
    private var otherCall = false
    private var video = false

    @Before fun setUp() {
        ShadowBuild.setModel("KX11")
        `when`(controller.activeAirPlaySessionToken()).thenReturn(Any())
        AirPlayPersistence.saveCarBluetoothMode(app, CarBluetoothMode.CALLS_OFF)
    }

    @After fun tearDown() {
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(10))
        CarPlayCalls.end()
        CarOutputSettings.setCarPlayCallControls(app, false)
        AirPlayPersistence.saveCarBluetoothMode(app, CarBluetoothMode.MUSIC_OFF)
    }

    /** iAP2 call status: 2 ringing, 4 active, 0 ended. */
    private fun call(status: Int) = CarPlayCalls.onFrame(Iap2Messages.buildRaw(CarPlayCallState.CALL_STATE_UPDATE) {
        u8(2, status); string(4, "call")
    })

    private fun roller(at: Long) {
        keys.onSetting(app, controller, "handle_play_pause", "1", at)
        keys.onSetting(app, controller, "handle_play_pause", "0", at + 80)
    }

    @Test fun theRollerPausesAndPlaysTheIphone() {
        `when`(controller.iphonePlaying()).thenReturn(true)
        roller(10_000)
        `when`(controller.iphonePlaying()).thenReturn(false)
        roller(20_000)
        assertEquals(listOf(CarPlayMediaButton.PAUSE, CarPlayMediaButton.PLAY), sent)
    }

    // The iPhone reports a pause 0.4–1.4 s after it: a second press meanwhile plays again.
    @Test fun aQuickSecondPressUndoesTheFirst() {
        `when`(controller.iphonePlaying()).thenReturn(true)
        roller(10_000)
        roller(10_500)
        assertEquals(listOf(CarPlayMediaButton.PAUSE, CarPlayMediaButton.PLAY), sent)
    }

    // The radio or Yandex Music played last: the press is for it.
    @Test fun theRollerDoesNotStartTheIphoneOverAnotherPlayer() {
        playedLast = false
        `when`(controller.iphonePlaying()).thenReturn(false)
        roller(10_000)
        assertTrue(sent.isEmpty())
    }

    @Test fun theRollerDrivesTheCarsVideoPlayer() {
        video = true
        playedLast = false
        roller(10_000)
        assertEquals(listOf(CarPlayMediaButton.PLAY_PAUSE), sent)
    }

    @Test fun theRollerLeavesMusicAloneWhileAnotherCallRuns() {
        otherCall = true
        `when`(controller.iphonePlaying()).thenReturn(true)
        roller(10_000)
        assertTrue(sent.isEmpty())
    }

    @Test fun theRollerAnswersACarPlayCallAndTouchesNoMusic() {
        `when`(controller.iphonePlaying()).thenReturn(true)
        call(2)
        roller(10_000)
        verify(controller).answerCall()
        call(4)
        roller(20_000)
        verify(controller).answerCall()
        verify(controller, never()).endCall()
        assertTrue(sent.isEmpty())
    }

    // The car sets the flag and then sends its media key for the same press: one answer.
    @Test fun nextAnswersOnceThoughItComesTwice() {
        call(2)
        keys.onSetting(app, controller, "handle_next_action", "1", 10_000)
        keys.onSetting(app, controller, "handle_next_action", "-1", 10_100)
        assertTrue(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_NEXT, controller))
        verify(controller, times(1)).answerCall()
    }

    @Test fun previousDeclines() {
        call(2)
        keys.onSetting(app, controller, "handle_prev_action", "1", 10_000)
        verify(controller).endCall()
        verify(controller, never()).answerCall()
    }

    // The iPhone may report the call gone within the 100 ms before the car's media key: the music must not skip back.
    @Test fun theKeyOfThePressThatDeclinedSkipsNoTrack() {
        call(2)
        keys.onSetting(app, controller, "handle_prev_action", "1", 10_000)
        call(0)
        assertTrue(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PREVIOUS, controller))
        ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        assertFalse(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PREVIOUS, controller))
    }

    // A second press right after the declined call is for the music.
    @Test fun aNewPressAfterTheDeclineSkipsTheTrack() {
        call(2)
        keys.onSetting(app, controller, "handle_prev_action", "1", 10_000)
        call(0)
        assertTrue(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PREVIOUS, controller))
        keys.onSetting(app, controller, "handle_prev_action", "0", 10_100)
        keys.onSetting(app, controller, "handle_prev_action", "1", 11_000)
        assertFalse(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_PREVIOUS, controller))
    }

    // The mode's own keys are for the Geely wheel; elsewhere they need the switch.
    @Test fun anotherCarsKeysAreNotTakenByTheMode() {
        ShadowBuild.setModel("Pixel")
        call(2)
        assertFalse(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_NEXT, controller))
        verify(controller, never()).answerCall()
    }

    // Outside a call the car sends next and previous as media keys; the flag alone skips nothing.
    @Test fun nextWithoutACallIsLeftToTheMediaKey() {
        keys.onSetting(app, controller, "handle_next_action", "1", 10_000)
        assertTrue(sent.isEmpty())
        assertFalse(CarPlayCallKeys.onWheelMediaKey(app, KeyEvent.KEYCODE_MEDIA_NEXT, controller))
    }

    @Test fun inTheOtherModesTheWheelKeysNeedTheirSwitch() {
        AirPlayPersistence.saveCarBluetoothMode(app, CarBluetoothMode.MUSIC_OFF)
        `when`(controller.iphonePlaying()).thenReturn(true)
        call(2)
        roller(10_000)
        verify(controller, never()).answerCall()
        assertTrue("a call never pauses music through the roller", sent.isEmpty())
        CarOutputSettings.setCarPlayCallControls(app, true)
        roller(20_000)
        verify(controller).answerCall()
    }

    // While Android counts a call, the input service broadcasts the presses instead of setting the flags.
    @Test fun theInCallBroadcastsAnswerAndEnd() {
        call(2)
        keys.onCallBroadcast(app, controller, "ecarx.intent.action.ECARX_KEY_BLEPLAYPAUSE_EVENT", long = false, nowMillis = 10_000)
        verify(controller).answerCall()
        call(4)
        keys.onCallBroadcast(app, controller, "ecarx.intent.action.ECARX_KEY_BLEPLAYPAUSE_EVENT", long = true, nowMillis = 20_000)
        verify(controller).endCall()
    }

    // The car's own phone is connected: it answers these keys itself.
    @Test fun theInCallBroadcastsAreLeftToAConnectedCarPhone() {
        carPhone = true
        call(2)
        keys.onCallBroadcast(app, controller, "ecarx.intent.action.ECARX_KEY_BLEPLAYPAUSE_EVENT", long = false, nowMillis = 10_000)
        keys.onCallBroadcast(app, controller, "ecarx.intent.action.ECARX_KEY_BLELEFTMOVE_EVENT", long = false, nowMillis = 10_000)
        verify(controller, never()).answerCall()
        verify(controller, never()).endCall()
        verify(controller, never()).sendMediaButton(anyInt())
    }

    @Test fun aFlagReadTooLateStillCountsOnce() {
        val flag = CarFlagPress()
        assertTrue(flag.onChange("1", 1_000))
        assertFalse(flag.onChange("0", 1_080))
        // 2026-12-15 20:07:24: both notifications read 0, 1 ms apart.
        assertFalse(flag.onChange("0", 9_000))
        assertTrue(flag.onChange("0", 9_001))
        assertTrue(flag.onChange("1", 20_000))
        assertFalse(flag.onChange("-1", 20_050))
    }

    // Another app writing the same reset, or a notification sent twice, is not a press.
    @Test fun strayNotificationsAreNoPress() {
        val flag = CarFlagPress()
        assertTrue(flag.onChange("1", 1_000))
        assertFalse(flag.onChange("1", 1_001))
        assertFalse(flag.onChange("0", 1_080))
        assertFalse(flag.onChange("0", 1_081))
        assertFalse(flag.onChange("0", 9_000))
        assertTrue(flag.onChange("1", 20_000))
    }

    // Watching began between the car's 1 and 0.
    @Test fun aFirstZeroIsNoPress() {
        assertFalse(CarFlagPress().onChange("0", 1_000))
    }

    @Test fun nothingPlayedOnTheIphoneMeansNothingToResume() {
        assertNull(RollerPlayPause().onPress(playing = false, iphonePlayedLast = false, nowMillis = 1_000))
    }
}
