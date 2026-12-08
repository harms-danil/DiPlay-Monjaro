package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.media.CallMusicPause.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallMusicPauseTest {
    private fun modes(callEntity: Int) = mapOf<String, Any?>(
        "appStates" to listOf(
            mapOf("entity" to callEntity.toLong(), "appStateID" to 2L),
            mapOf("entity" to 0L, "speechMode" to -1L, "appStateID" to 1L),
            mapOf("entity" to 1L, "appStateID" to 3L),
        ),
        "resources" to emptyList<Any>(),
    )

    @Test fun theIphonesCallStateIsReadFromModes() {
        assertEquals(true, CallMusicPause.callActive(modes(1)))
        assertEquals(true, CallMusicPause.callActive(modes(2)))
        assertEquals(false, CallMusicPause.callActive(modes(0)))
        assertNull(CallMusicPause.callActive(mapOf("resources" to emptyList<Any>())))
    }

    @Test fun playingMusicIsPausedForTheCallAndPlayedAfterIt() {
        val pause = CallMusicPause()
        assertEquals(Action.PAUSE, pause.onCallState(active = true, playing = true, enabled = true))
        assertNull(pause.onCallState(active = true, playing = false, enabled = true))
        assertEquals(Action.PLAY, pause.onCallState(active = false, playing = false, enabled = true))
    }

    @Test fun musicThatWasNotPlayingIsNotStartedAfterTheCall() {
        val pause = CallMusicPause()
        assertNull(pause.onCallState(active = true, playing = false, enabled = true))
        assertNull(pause.onCallState(active = false, playing = false, enabled = true))
    }

    @Test fun musicTheDriverStartedDuringTheCallIsLeftAlone() {
        val pause = CallMusicPause()
        pause.onCallState(active = true, playing = true, enabled = true)
        assertNull(pause.onCallState(active = false, playing = true, enabled = true))
    }

    @Test fun theSettingOffChangesNothing() {
        val pause = CallMusicPause()
        assertNull(pause.onCallState(active = true, playing = true, enabled = false))
        assertNull(pause.onCallState(active = false, playing = false, enabled = false))
    }

    @Test fun aNewSessionNeverResumesTheOldCall() {
        val pause = CallMusicPause()
        pause.onCallState(active = true, playing = true, enabled = true)
        pause.reset()
        assertNull(pause.onCallState(active = false, playing = false, enabled = true))
    }
}
