package com.shilapi.xcertplay.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.PlaybackState
import android.os.Looper
import com.shilapi.xcertplay.media.OwnFocusRequests.Requester.MEDIA_KEYS
import com.shilapi.xcertplay.media.OwnFocusRequests.Requester.SINK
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

/** "The music started last plays" (owner, 2026-12-15): another app taking focus for good is told from DiPlay's own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, shadows = [AudioFocusAutoYieldTest.VolumeTrackingAudioTrack::class])
class MediaFocusTakenTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val tracks = mutableListOf<AudioTrack>()
    private var taken = 0
    private val lines = mutableListOf<String>()

    @Before fun setUp() {
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes.clear()
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        OwnFocusRequests.resetForTest()
        OtherMediaSessions.reader = null
    }

    @After fun cleanup() {
        tracks.forEach(AudioTrack::release)
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes.clear()
        OwnFocusRequests.resetForTest()
        OtherMediaSessions.reader = null
    }

    @Test fun aLossIsAHandOverExactlyWhenDiPlaysOtherRequestAskedLater() {
        assertTrue(OwnFocusRequests.takenByAnotherApp(SINK, AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(OwnFocusRequests.request(SINK) { true })
        assertTrue(OwnFocusRequests.handOver(MEDIA_KEYS))
        assertFalse(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(OwnFocusRequests.takenByAnotherApp(SINK, AudioManager.AUDIOFOCUS_LOSS))
        // However long the callback takes: the order decides, not the time.
        assertTrue(OwnFocusRequests.request(MEDIA_KEYS) { true })
        assertTrue(OwnFocusRequests.handOver(SINK))
        assertTrue(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS))
        // A refused request took no focus from anyone: its stamp goes back.
        assertFalse(OwnFocusRequests.request(SINK) { false })
        assertTrue(OwnFocusRequests.handOver(SINK))
        assertTrue(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS))
        // Calls, Siri and navigation prompts take it for a while: never another app for good.
        assertFalse(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertFalse(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(OwnFocusRequests.takenByAnotherApp(MEDIA_KEYS, AudioManager.AUDIOFOCUS_GAIN))
    }

    // 2026-12-15 12:56:03: the sink asks, the media keys lose to it (−1), the iPhone plays, the media keys ask
    // again and the sink loses to them (−1), then their gain is forwarded (+1). Nothing of this pauses the iPhone.
    @Test fun theTripleAtEachTrackStartIsDiPlaysOwnHandOver() {
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        val coordinator = coordinator()
        val media = track()
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        OwnFocusRequests.request(MEDIA_KEYS) { true } // the media keys' regain on "iPhone music playing"
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(0, taken)
        assertEquals(2, lines.count { it.contains("focus change=-1") && it.contains("(DiPlay's own hand-over)") })
        assertTrue(lines.none { it.contains("another app took the sound") })
        coordinator.release(media)
        coordinator.close()
    }

    // 13:41:41: the forwarded gain came 2 ms before the sink's loss. The order of the callbacks changes nothing.
    @Test fun theGainBeforeTheLossIsAHandOverToo() {
        val coordinator = coordinator()
        val media = track()
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, taken)
        coordinator.release(media)
        coordinator.close()
    }

    // 13:45:11: the car's Yandex Music started and the media keys lost focus while no stream was open.
    @Test fun anotherAppTakingTheMediaKeysFocusCountsEvenWithoutAStream() {
        OtherMediaSessions.reader = { listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING) }
        val coordinator = coordinator()
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, taken)
        assertTrue(lines.first(), lines.first().startsWith("Audio: focus change=-1 dropped") &&
            lines.first().endsWith("activeTracks=0; other media sessions: ru.yandex.music=playing"))
        assertEquals(1, lines.count { it.startsWith("Audio: another app took the sound for good") })
        coordinator.close()
    }

    // A permanent loss plays on at full volume, a hand-over as well (DiPlay's other request holds focus then);
    // only the foreign one is reported.
    @Test fun aPermanentLossUndoesAMuteAndOnlyAForeignOneIsReported() {
        val coordinator = coordinator()
        val media = track()
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(listOf(0f, 1f), volumes(media))
        assertEquals(0, taken)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, taken)
        coordinator.release(media)
        coordinator.close()
    }

    @Test fun aClosedReplacedOrFocusOffCoordinatorPausesNothing() {
        val coordinator = coordinator()
        val media = track()
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        val old = coordinator.listener
        coordinator.release(media)
        old.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, taken)
        coordinator.close()
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, taken)
        // With audio focus off DiPlay ignores the car's focus: the media keys' loss pauses nothing.
        val off = AudioFocusCoordinator(context, false, true, { lines += it }, { taken++ })
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        off.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, taken)
        off.close()
    }

    // A refused request is retried; the retry that gets focus is DiPlay's own request like the first one.
    @Test fun aGrantedRetryCountsAsDiPlaysOwnRequest() {
        val coordinator = coordinator()
        val media = track()
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        coordinator.acquire(media, AudioChannel.MEDIA, attributes)
        shadowOf(manager).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertEquals(1, lines.count { it.startsWith("Audio: focus retry 1 granted=1") })
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, taken)
        coordinator.release(media)
        coordinator.close()
    }

    // 1.4.0 left focus to a playing car Bluetooth player; that kept the car's music over CarPlay and never
    // stopped its pauses. Music now always asks for focus.
    @Test fun musicAsksForFocusWhileTheCarBluetoothPlayerPlays() {
        OtherMediaSessions.reader = { listOf("com.android.bluetooth" to PlaybackState.STATE_PLAYING) }
        val coordinator = coordinator()
        val first = track(); val second = track()
        coordinator.acquire(first, AudioChannel.MEDIA, attributes)
        coordinator.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        coordinator.release(first)
        lines.clear()
        coordinator.acquire(second, AudioChannel.MEDIA, attributes)
        assertEquals(1, lines.count { it.startsWith("Audio: focus requested channel=MEDIA") })
        coordinator.release(second)
        coordinator.close()
    }

    // A call's transient request, given back later with a plain gain, leaves the order alone: the media keys'
    // next loss to another app still counts.
    @Test fun aCallsRequestDoesNotHideTheNextForeignLoss() {
        val coordinator = coordinator()
        OwnFocusRequests.request(MEDIA_KEYS) { true }
        val call = track()
        coordinator.acquire(call, AudioChannel.PHONE, AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
        coordinator.release(call)
        coordinator.onExternalFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, taken)
        coordinator.close()
    }

    @Test fun onlyAnotherPlayerThanTheCarsBluetoothOneCounts() {
        assertTrue(OtherMediaSessions.anotherPlayerPlays(listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING)))
        assertFalse(OtherMediaSessions.anotherPlayerPlays(listOf("com.android.bluetooth" to PlaybackState.STATE_PLAYING,
            "ru.yandex.music" to PlaybackState.STATE_PAUSED)))
        assertFalse(OtherMediaSessions.anotherPlayerPlays(emptyList()))
        assertFalse(OtherMediaSessions.anotherPlayerPlays(null))
    }

    @Test fun lossLinesNameTheOtherSessions() {
        assertEquals("; other media sessions: com.android.bluetooth=playing, ru.yandex.music=paused",
            OtherMediaSessions.lossDetails(listOf("com.android.bluetooth" to PlaybackState.STATE_PLAYING,
                "ru.yandex.music" to PlaybackState.STATE_PAUSED)))
        assertEquals("; other media sessions: unreadable (no notification access)", OtherMediaSessions.lossDetails(null))
        assertEquals("; other media sessions: none", OtherMediaSessions.lossDetails(emptyList()))
    }

    private fun coordinator() = AudioFocusCoordinator(context, true, true, { lines += it }, { taken++ })

    private fun volumes(track: AudioTrack): List<Float> =
        AudioFocusAutoYieldTest.VolumeTrackingAudioTrack.volumes[track].orEmpty()

    private fun track(): AudioTrack = AudioTrack.Builder().setAudioAttributes(attributes)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(4096).build().also(tracks::add)
}
