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
    @After fun reset() = CarPlayBackgroundSession.resetForTest()

    @Test fun pauseLineNamesDiPlaysLastCommandAndTheOtherSessions() {
        assertEquals(
            "iPhone music paused; DiPlay's last command: pause -> CarPlay 2 850ms ago; " +
                "other media sessions: com.ecarx.btmusic=playing, ru.yandex.music=paused",
            MediaPauseWitness.line(false, "pause -> CarPlay 2", 850,
                listOf("com.ecarx.btmusic" to PlaybackState.STATE_PLAYING, "ru.yandex.music" to PlaybackState.STATE_PAUSED)),
        )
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
