package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.PlaybackState
import android.os.Looper
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.shilapi.xcertplay.media.CarBluetoothFocusYield.Requester

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, shadows = [AudioFocusAutoYieldTest.VolumeTrackingAudioTrack::class])
class CarBluetoothFocusYieldTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val tracks = mutableListOf<AudioTrack>()
    private val bluetoothPlaying = listOf(
        CarBluetoothFocusYield.CAR_BLUETOOTH_PLAYER to PlaybackState.STATE_PLAYING,
        "ru.yandex.music" to PlaybackState.STATE_PAUSED,
    )
    private val bluetoothPaused = listOf(CarBluetoothFocusYield.CAR_BLUETOOTH_PLAYER to PlaybackState.STATE_PAUSED)

    @Before fun grant() {
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes.clear()
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }
    @After fun cleanup() {
        tracks.forEach(AudioTrack::release)
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes.clear()
    }

    @Test fun onlyAPermanentLossWhileTheCarsBluetoothPlayerPlaysKeepsDiPlayAway() {
        assertTrue(CarBluetoothFocusYield.mayTakeMediaFocus(lostPermanently = false, sessions = bluetoothPlaying))
        assertFalse(CarBluetoothFocusYield.mayTakeMediaFocus(lostPermanently = true, sessions = bluetoothPlaying))
        assertTrue(CarBluetoothFocusYield.mayTakeMediaFocus(lostPermanently = true, sessions = bluetoothPaused))
        // Another app playing, or sessions DiPlay cannot read, change nothing.
        assertTrue(CarBluetoothFocusYield.mayTakeMediaFocus(true, listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING)))
        assertTrue(CarBluetoothFocusYield.mayTakeMediaFocus(true, null))
    }

    @Test fun aPermanentLossLastsUntilAGainAndTransientChangesKeepIt() {
        assertTrue(CarBluetoothFocusYield.lostAfter(false, AudioManager.AUDIOFOCUS_LOSS, otherHolds = false))
        assertTrue(CarBluetoothFocusYield.lostAfter(true, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, otherHolds = false))
        assertTrue(CarBluetoothFocusYield.lostAfter(true, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, otherHolds = false))
        assertFalse(CarBluetoothFocusYield.lostAfter(false, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, otherHolds = false))
        assertFalse(CarBluetoothFocusYield.lostAfter(true, AudioManager.AUDIOFOCUS_GAIN, otherHolds = false))
        // One DiPlay request taking focus from the other is no loss for DiPlay.
        assertFalse(CarBluetoothFocusYield.lostAfter(false, AudioManager.AUDIOFOCUS_LOSS, otherHolds = true))
    }

    // Review finding: the sink's grant, then the media keys' queued LOSS, marked DiPlay as having lost focus.
    @Test fun focusMovingBetweenDiPlaysTwoRequestsIsNotALoss() {
        val yield = CarBluetoothFocusYield(readSessions = { bluetoothPlaying })
        yield.onFocusChange(Requester.MEDIA_KEYS, AudioManager.AUDIOFOCUS_GAIN)
        yield.onGranted(Requester.SINK)
        yield.onFocusChange(Requester.MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(yield.mayTakeMediaFocus("media keys"))
        // And the other way round: the media keys take it from the sink.
        yield.onFocusChange(Requester.MEDIA_KEYS, AudioManager.AUDIOFOCUS_GAIN)
        yield.onFocusChange(Requester.SINK, AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(yield.mayTakeMediaFocus("music stream"))
        // Only when neither holds it is DiPlay's focus lost.
        yield.onFocusChange(Requester.MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(yield.mayTakeMediaFocus("music stream"))
    }

    @Test fun lossLinesNameTheOtherSessions() {
        assertEquals("; other media sessions: com.android.bluetooth=playing, ru.yandex.music=paused",
            CarBluetoothFocusYield(readSessions = { bluetoothPlaying }).lossDetails())
        assertEquals("; other media sessions: unreadable (no notification access)",
            CarBluetoothFocusYield(readSessions = { null }).lossDetails())
    }

    @Test fun sessionsAreReadOnlyAfterALossAndEachHandOverIsLoggedOnce() {
        var reads = 0
        var sessions: List<Pair<String, Int>> = bluetoothPlaying
        val lines = mutableListOf<String>()
        val yield = CarBluetoothFocusYield(readSessions = { reads++; sessions }, report = { lines += it })
        assertTrue(yield.mayTakeMediaFocus("media keys"))
        assertEquals(0, reads)
        assertEquals(null, yield.sessionsIfLost())
        yield.onFocusChange(Requester.MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(yield.mayTakeMediaFocus("media keys"))
        assertFalse(yield.mayTakeMediaFocus("music stream"))
        assertEquals(1, lines.count { it.startsWith("Audio: focus left to the car's Bluetooth player") })
        sessions = bluetoothPaused
        assertTrue(yield.mayTakeMediaFocus("music stream"))
        sessions = bluetoothPlaying
        yield.onGranted(Requester.SINK)
        assertTrue(yield.mayTakeMediaFocus("media keys"))
        assertEquals(1, lines.size)
        // A later episode in the same session is logged again.
        yield.onFocusChange(Requester.SINK, AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(yield.mayTakeMediaFocus("music stream"))
        assertEquals(2, lines.size)
    }

    // The 2026-12-13 sequence: music starts, DiPlay loses focus for good while the car's Bluetooth player plays.
    // The next stream does not take focus back; once that player stops, DiPlay asks again by itself.
    @Test fun coordinatorLeavesFocusToThePlayingCarBluetoothPlayerAndTakesItBackWhenItStops() {
        var sessions: List<Pair<String, Int>> = bluetoothPlaying
        val lines = mutableListOf<String>()
        val coordinator = AudioFocusCoordinator(context, true, true, { lines += it },
            CarBluetoothFocusYield(readSessions = { sessions }, report = { lines += it }))
        val first = track(); val second = track()
        coordinator.acquire(first, AudioChannel.MEDIA, attributes)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(lines.last(), lines.last().endsWith(
            "focus change=-1 activeTracks=1; other media sessions: com.android.bluetooth=playing, ru.yandex.music=paused"))
        coordinator.release(first)
        lines.clear()

        coordinator.acquire(second, AudioChannel.MEDIA, attributes)
        assertTrue(lines.none { it.startsWith("Audio: focus requested") })
        assertEquals(1, lines.count { it.startsWith("Audio: focus left to the car's Bluetooth player") })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(4_000))
        assertTrue(lines.none { it.startsWith("Audio: focus requested") })

        sessions = bluetoothPaused
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
        assertEquals(1, lines.count { it.startsWith("Audio: focus requested channel=MEDIA") })
        coordinator.release(second)
        coordinator.close()
    }

    // The media-key request losing focus counts as well: the sink then does not re-grab for a new stream.
    @Test fun aForwardedMediaKeyLossAlsoKeepsTheNextStreamAway() {
        val lines = mutableListOf<String>()
        val coordinator = AudioFocusCoordinator(context, true, true, { lines += it },
            CarBluetoothFocusYield(readSessions = { bluetoothPlaying }, report = { lines += it }))
        val first = track()
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(coordinator.mayTakeMediaFocus("media keys"))
        coordinator.acquire(first, AudioChannel.MEDIA, attributes)
        assertTrue(lines.none { it.startsWith("Audio: focus requested") })
        // A gain (the media keys' grant forwarded) ends it.
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(coordinator.mayTakeMediaFocus("media keys"))
        coordinator.release(first)
        coordinator.close()
    }

    // Review finding: a mute or duck from before the loss stayed, as no gain comes while DiPlay leaves focus.
    @Test fun aPermanentLossRestoresFullVolumeButAHandOverToTheMediaKeysDoesNot() {
        val coordinator = AudioFocusCoordinator(context, true, true, {},
            CarBluetoothFocusYield(readSessions = { bluetoothPlaying }))
        val media = track()
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        // The media keys losing focus while the sink's request still holds it changes nothing.
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf(0f), volumes(media))
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf(0f, 1f), volumes(media))
        assertFalse(coordinator.mayTakeMediaFocus("media keys"))
        coordinator.release(media)
        coordinator.close()
    }

    @Test fun leavingFocusToTheCarBluetoothPlayerUndoesADuck() {
        val coordinator = AudioFocusCoordinator(context, true, true, {},
            CarBluetoothFocusYield(readSessions = { bluetoothPlaying }))
        val media = track(); val phone = track()
        coordinator.acquire(phone, AudioChannel.PHONE, attributes)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        // Music starting now leaves focus to the playing car player and is not left ducked.
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        assertTrue(volumes(media).all { it == 1f })
        coordinator.release(media); coordinator.release(phone)
        coordinator.close()
    }

    // Review finding: a refused media request retried without asking, and a granted retry could take focus
    // from the car's Bluetooth player.
    @Test fun aRefusedMediaRequestDoesNotRetryWhileTheCarBluetoothPlayerPlays() {
        var sessions: List<Pair<String, Int>> = bluetoothPaused
        val lines = mutableListOf<String>()
        val coordinator = AudioFocusCoordinator(context, true, true, { lines += it },
            CarBluetoothFocusYield(readSessions = { sessions }, report = { lines += it }))
        val media = track()
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        assertEquals(1, lines.count { it.startsWith("Audio: focus requested channel=MEDIA") && it.contains("granted=0") })
        sessions = bluetoothPlaying
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertTrue(lines.none { it.startsWith("Audio: focus retry") })
        assertEquals(1, lines.count { it.startsWith("Audio: focus left to the car's Bluetooth player") })
        sessions = bluetoothPaused
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
        assertEquals(1, lines.count { it.startsWith("Audio: focus requested channel=MEDIA") && it.contains("granted=1") })
        coordinator.release(media)
        coordinator.close()
    }

    @Test fun callsStillTakeFocus() {
        val lines = mutableListOf<String>()
        val coordinator = AudioFocusCoordinator(context, true, true, { lines += it },
            CarBluetoothFocusYield(readSessions = { bluetoothPlaying }))
        val phone = track()
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.acquire(phone, AudioChannel.PHONE, attributes)
        assertEquals(1, lines.count { it.startsWith("Audio: focus requested channel=PHONE") })
        coordinator.release(phone)
        coordinator.close()
    }

    private fun volumes(track: AudioTrack): List<Float> =
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes[track].orEmpty()

    private fun track(): AudioTrack = AudioTrack.Builder().setAudioAttributes(attributes)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(4096).build().also(tracks::add)
}
