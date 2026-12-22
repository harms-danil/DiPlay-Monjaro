package com.shilapi.xcertplay

import android.media.AudioManager
import android.media.session.PlaybackState
import android.os.Looper
import android.view.Surface
import com.shilapi.xcertplay.compat.AudioFocusRequestCompat
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import com.shilapi.xcertplay.media.OwnFocusRequests
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25, 28, 33], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayMediaFocusForwardingTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val controllers = mutableListOf<CarPlayController>()
    private val sinks = mutableListOf<AndroidMediaSink>()
    private val realSessions = MediaPauseWitness.readSessions

    @Before fun enableFocusAndGrantRequests() {
        AirPlayPersistence.saveDisableMediaKeyAudioFocus(app, false)
        shadowOf(app.getSystemService(AudioManager::class.java))
            .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    @After fun cleanup() {
        // onIphonePlaying writes its line in the background: let it land before the next test sets its sink.
        MediaPauseWitness.awaitIdle()
        controllers.forEach(CarPlayMediaKeys::detach)
        sinks.forEach(AndroidMediaSink::close)
        CarPlayBackgroundSession.clear()
        AirPlayPersistence.saveDisableMediaKeyAudioFocus(app, false)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun currentMediaKeyFocusReachesMatchingSinkOutsideOwnerLocks() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        doAnswer {
            assertFalse(Thread.holdsLock(CarPlayMediaKeys))
            assertFalse(Thread.holdsLock(CarPlayBackgroundSession))
            it.callRealMethod()
        }.`when`(sink).onMediaAudioFocusChanged(anyInt())
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun oldControllerAndOldRequestCallbacksCannotAffectReplacementSink() {
        val firstController = mock(CarPlayController::class.java).also(controllers::add)
        val firstSink = spy(AndroidMediaSink()).also(sinks::add)
        val oldListener = start(firstController, firstSink)
        val secondController = mock(CarPlayController::class.java).also(controllers::add)
        val secondSink = spy(AndroidMediaSink()).also(sinks::add)
        val currentListener = start(secondController, secondSink)
        oldListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(firstSink, never()).onMediaAudioFocusChanged(anyInt())
        verify(secondSink, never()).onMediaAudioFocusChanged(anyInt())
        currentListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(secondSink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        CarPlayMediaKeys.detach(secondController)
        val replacement = start(secondController, secondSink)
        clearInvocations(secondSink)
        currentListener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(secondSink, never()).onMediaAudioFocusChanged(anyInt())
        replacement.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(secondSink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun backgroundSessionMismatchIsNotForwarded() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        CarPlayBackgroundSession.clear()
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(sink, never()).onMediaAudioFocusChanged(anyInt())
    }

    @Test fun immediateStartGrantIsForwardedWithoutWaitingForPlatformGainCallback() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        start(controller, sink, clearInitialGrant = false)
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun immediateRegrantRestoresFocusButRejectedRequestDoesNot() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        clearInvocations(sink)
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        CarPlayMediaKeys.onMediaAudioChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        CarPlayMediaKeys.onMediaAudioChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun explicitIphonePlaybackResumeRetriesFocusAfterUnreturnedTransientCallLoss() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        clearInvocations(sink)
        // Some Android car firmwares never send AUDIOFOCUS_GAIN after a Bluetooth call.
        // The iPhone's *new* playing event is an appropriate point to retry focus.
        CarPlayMediaKeys::class.java.getDeclaredMethod("onIphonePlaying",
            CarPlayController::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(CarPlayMediaKeys, controller, true)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    // 2026-12-15: the music started last plays. Another player taking focus for good pauses the playing iPhone,
    // and the iPhone playing again takes focus back at once (1.4.0 left focus to the car's Bluetooth player, which
    // kept the car's music playing over CarPlay and never stopped its pauses).
    @Test fun anotherPlayerTakingFocusPausesTheIphoneAndItsNextPlayTakesFocusBack() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        `when`(controller.sendMediaButton(anyInt())).thenReturn(true)
        val listener = start(controller, focusTakenSink(), clearInitialGrant = false)
        MediaPauseWitness.readSessions = { listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING) }
        try {
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            shadowOf(Looper.getMainLooper()).idle()
            verify(controller).sendMediaButton(CarPlayMediaButton.PAUSE)
            assertFalse(ReflectionHelpers.getField<Boolean>(CarPlayMediaKeys, "focusHeld"))
            assertFalse("the wheel's play belongs to the other player", CarPlayMediaKeys.iphonePlayedLast())

            playing(controller)
            assertTrue(ReflectionHelpers.getField<Boolean>(CarPlayMediaKeys, "focusHeld"))
            assertTrue(CarPlayMediaKeys.iphonePlayedLast())
        } finally {
            MediaPauseWitness.readSessions = realSessions
        }
    }

    // A car sound that takes focus without playing music, the car's Bluetooth player (it plays the same iPhone),
    // or sessions DiPlay cannot read: the iPhone plays on, also after the second look a second later.
    @Test fun noOtherPlayerPlayingPausesNothing() {
        for (sessions in listOf(emptyList(), listOf("com.android.bluetooth" to PlaybackState.STATE_PLAYING), null)) {
            val controller = mock(CarPlayController::class.java).also(controllers::add)
            val listener = start(controller, focusTakenSink(), clearInitialGrant = false)
            MediaPauseWitness.readSessions = { sessions }
            try {
                listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.TAKEN_RECHECK_MILLIS + 100))
                verify(controller, never()).sendMediaButton(anyInt())
            } finally {
                MediaPauseWitness.readSessions = realSessions
            }
        }
    }

    // A radio may say it plays a moment after it takes focus: the second look pauses the iPhone then.
    @Test fun aPlayerThatSaysSoASecondLaterPausesTheIphone() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val listener = start(controller, focusTakenSink(), clearInitialGrant = false)
        var sessions = emptyList<Pair<String, Int>>()
        MediaPauseWitness.readSessions = { sessions }
        try {
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            shadowOf(Looper.getMainLooper()).idle()
            verify(controller, never()).sendMediaButton(anyInt())
            sessions = listOf("com.ecarx.radio" to PlaybackState.STATE_PLAYING)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.TAKEN_RECHECK_MILLIS))
            verify(controller).sendMediaButton(CarPlayMediaButton.PAUSE)
        } finally {
            MediaPauseWitness.readSessions = realSessions
        }
    }

    // A paused iPhone stays paused: nothing is sent.
    @Test fun aPausedIphoneGetsNoPause() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val listener = start(controller, focusTakenSink(), clearInitialGrant = false)
        playing(controller)
        assertTrue(CarPlayMediaKeys.iphonePlayedLast())
        CarPlayMediaKeys.onMediaAudioChanged(false)
        shadowOf(Looper.getMainLooper()).idle()
        MediaPauseWitness.readSessions = { listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING) }
        try {
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.TAKEN_RECHECK_MILLIS + 100))
            verify(controller, never()).sendMediaButton(anyInt())
            assertFalse("the other player played last", CarPlayMediaKeys.iphonePlayedLast())
        } finally {
            MediaPauseWitness.readSessions = realSessions
        }
    }

    // DiPlay's audio focus is off by default: the sink then reports nothing, yet the wheel's play must not start the
    // iPhone over the player that took the sound.
    @Test fun withTheSinksFocusOffAnotherPlayerIsStillTheLastToPlay() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = AndroidMediaSink(context = app, audioFocusEnabled = false).also(sinks::add)
        val listener = start(controller, sink, clearInitialGrant = false)
        playing(controller)
        CarPlayMediaKeys.onMediaAudioChanged(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(CarPlayMediaKeys.iphonePlayedLast())
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(CarPlayMediaKeys.iphonePlayedLast())
    }

    // The radio takes the sound before the iPhone reports its pause, and shows no session: the second look tells.
    @Test fun aLatePauseReportStillMakesTheRadioTheLastToPlay() {
        for (paused in listOf(true, false)) {
            val controller = mock(CarPlayController::class.java).also(controllers::add)
            val sink = AndroidMediaSink(context = app, audioFocusEnabled = false).also(sinks::add)
            val listener = start(controller, sink, clearInitialGrant = false)
            playing(controller)
            MediaPauseWitness.readSessions = { emptyList() }
            try {
                listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
                assertTrue(CarPlayMediaKeys.iphonePlayedLast())
                if (paused) CarPlayMediaKeys.onMediaAudioChanged(false)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.KEYS_RECHECK_MILLIS + 100))
                assertEquals("paused=$paused", !paused, CarPlayMediaKeys.iphonePlayedLast())
            } finally {
                MediaPauseWitness.readSessions = realSessions
            }
        }
    }

    // 2026-12-17 17:31:46: Siri's own sound looked like another app; the iPhone paused for it still played last.
    @Test fun aPauseForSiriKeepsTheIphoneLast() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(focusTakenSink())
        doReturn(true).`when`(sink).speaks()
        val listener = start(controller, sink, clearInitialGrant = false)
        playing(controller)
        CarPlayMediaKeys.onMediaAudioChanged(false)
        shadowOf(Looper.getMainLooper()).idle()
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        CarPlayMediaKeys.onMediaFocusTaken(sink)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.TAKEN_RECHECK_MILLIS + 100))
        assertTrue(CarPlayMediaKeys.iphonePlayedLast())
    }

    // DiPlay's own hand-over: the sink asked after the media keys, so their loss went to it. Nothing is paused.
    @Test fun aLossToDiPlaysOwnSinkPausesNothing() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val listener = start(controller, focusTakenSink(), clearInitialGrant = false)
        OwnFocusRequests.request(OwnFocusRequests.Requester.SINK) { true }
        MediaPauseWitness.readSessions = { listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING) }
        try {
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(CarPlayMediaKeys.TAKEN_RECHECK_MILLIS + 100))
            verify(controller, never()).sendMediaButton(anyInt())
        } finally {
            MediaPauseWitness.readSessions = realSessions
        }
    }

    /** A sink with audio focus that tells the media keys when another app took focus, as the host builds it. */
    private fun focusTakenSink() = AndroidMediaSink(context = app, audioFocusEnabled = true,
        onMediaFocusTaken = CarPlayMediaKeys::onMediaFocusTaken).also(sinks::add)

    private fun playing(controller: CarPlayController) {
        CarPlayMediaKeys::class.java.getDeclaredMethod("onIphonePlaying",
            CarPlayController::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(CarPlayMediaKeys, controller, true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun refusedResumedPlaybackFocusDoesNotUnmuteUntilAndroidGrantsIt() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        clearInvocations(sink)
        CarPlayMediaKeys::class.java.getDeclaredMethod("onIphonePlaying",
            CarPlayController::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(CarPlayMediaKeys, controller, true)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
        // A later platform gain still restores audio; a rejected retry must not fake one.
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun transientFocusLossDoesNotRetryUntilIphoneActuallyResumesPlaying() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        clearInvocations(sink)
        CarPlayMediaKeys.onMediaAudioChanged(true) // AudioTrack is still present during the call.
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
        // Android's own return notification remains sufficient without a new play event.
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
        clearInvocations(sink)
        CarPlayMediaKeys::class.java.getDeclaredMethod("onIphonePlaying",
            CarPlayController::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(CarPlayMediaKeys, controller, true)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun queuedRealLossInvalidatesEarlierImmediateGrantBeforeItCanRestoreAudio() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        clearInvocations(sink)
        // Deliver a real loss ahead of the synthetic grant by processing it while the successful
        // request dispatch is still pending on the main handler.
        CarPlayMediaKeys::class.java.getDeclaredMethod("regainFocusLocked").apply { isAccessible = true }
            .let { method -> synchronized(CarPlayMediaKeys) { method.invoke(CarPlayMediaKeys) } }
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    @Test fun queuedImmediateGrantCannotRestoreAReleasedRequest() {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        val sink = spy(AndroidMediaSink()).also(sinks::add)
        val listener = start(controller, sink)
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        clearInvocations(sink)
        CarPlayMediaKeys::class.java.getDeclaredMethod("regainFocusLocked").apply { isAccessible = true }
            .let { method -> synchronized(CarPlayMediaKeys) { method.invoke(CarPlayMediaKeys) } }
        CarPlayMediaKeys.detach(controller)
        shadowOf(Looper.getMainLooper()).idle()
        verify(sink, never()).onMediaAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN)
    }

    private fun start(controller: CarPlayController, sink: AndroidMediaSink,
        clearInitialGrant: Boolean = true): AudioManager.OnAudioFocusChangeListener {
        `when`(controller.nowPlayingSnapshot()).thenReturn(CarPlayNowPlaying())
        CarPlayBackgroundSession.store(controller, sink, 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) {}
        CarPlayMediaKeys.attach(app, controller)
        CarPlayMediaKeys.onMediaAudioChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        if (clearInitialGrant) clearInvocations(sink)
        val request = ReflectionHelpers.getField<AudioFocusRequestCompat>(CarPlayMediaKeys, "focusRequest")
        return ReflectionHelpers.getField(request, "listener")
    }
}
