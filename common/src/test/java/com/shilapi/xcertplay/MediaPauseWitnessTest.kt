package com.shilapi.xcertplay

import android.media.session.PlaybackState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class MediaPauseWitnessTest {
    private val realSessions = MediaPauseWitness.readSessions

    @After fun reset() {
        MediaPauseWitness.awaitIdle()
        CarPlayBackgroundSession.resetForTest()
        SessionLogLines.sink = null
        MediaPauseWitness.readSessions = realSessions
    }

    // The sessions are a binder call: the thread that brings the iPhone's report must not wait for it.
    @Test fun theSessionsAreReadOffTheCallersThread() {
        val readOn = java.util.concurrent.atomic.AtomicReference<String>()
        val release = java.util.concurrent.CountDownLatch(1)
        val written = java.util.concurrent.LinkedBlockingQueue<String>()
        MediaPauseWitness.readSessions = {
            readOn.set(Thread.currentThread().name)
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            listOf("ru.yandex.music" to PlaybackState.STATE_PLAYING)
        }
        SessionLogLines.sink = { written += it }
        MediaPauseWitness.commandSent("pause -> CarPlay 2", nowMillis = 1_000)

        val started = System.nanoTime()
        MediaPauseWitness.onIphonePlaying(org.robolectric.RuntimeEnvironment.getApplication(), playing = false, nowMillis = 1_400)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000)
        release.countDown()

        // The time of the change is in the line itself: a CarPlay window's log stamps the time it writes.
        val line = written.poll(5, java.util.concurrent.TimeUnit.SECONDS)!!
        assertTrue(line, Regex("iPhone music paused at \\d\\d:\\d\\d:\\d\\d\\.\\d{3}; DiPlay's last command: " +
            "pause -> CarPlay 2 400ms ago; other media sessions: ru\\.yandex\\.music=playing").matches(line))
        assertEquals("diplay-media-witness", readOn.get())
    }

    @Test fun pauseLineNamesDiPlaysLastCommandAndTheOtherSessions() {
        assertEquals(
            "iPhone music paused; DiPlay's last command: pause -> CarPlay 2 850ms ago; " +
                "other media sessions: com.ecarx.btmusic=playing, ru.yandex.music=paused",
            MediaPauseWitness.line(false, "pause -> CarPlay 2", 850,
                listOf("com.ecarx.btmusic" to PlaybackState.STATE_PLAYING, "ru.yandex.music" to PlaybackState.STATE_PAUSED)),
        )
    }

    @Test fun lineCarriesTheTimeOfTheChange() {
        val at = java.util.Calendar.getInstance().apply { set(2026, 11, 13, 4, 2, 11); set(java.util.Calendar.MILLISECOND, 123) }
        assertTrue(MediaPauseWitness.line(true, null, 0, emptyList(), changedAtMillis = at.timeInMillis)
            .startsWith("iPhone music playing at 04:02:11.123; "))
    }

    @Test fun lineSaysWhenNothingIsKnown() {
        assertEquals(
            "iPhone music playing; DiPlay's last command: none; other media sessions: unreadable (no notification access)",
            MediaPauseWitness.line(true, null, 0, null),
        )
        assertTrue(MediaPauseWitness.line(true, null, 0, emptyList()).endsWith("; other media sessions: none"))
    }

    @Test fun stopKeepsTheReasonForTheSessionLog() {
        var asked: String? = null
        CarPlayBackgroundSession.store(org.mockito.Mockito.mock(com.shilapi.xcertplay.orchestration.CarPlayController::class.java),
            org.mockito.Mockito.mock(com.shilapi.xcertplay.media.AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, 0, true, true, 800, 480)) { done ->
            asked = CarPlayBackgroundSession.stopReason
            done()
        }
        CarPlayBackgroundSession.stop("reconnect: setting Audio channels")
        assertEquals("reconnect: setting Audio channels", asked)
    }
}
