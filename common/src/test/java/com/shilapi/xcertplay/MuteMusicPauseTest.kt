package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MuteMusicPauseTest {
    @Test fun muteWhilePlayingPausesAndUnmutePlays() {
        val pause = MuteMusicPause()
        assertEquals(MuteMusicPause.Action.PAUSE, pause.onMute(nowMuted = true, playing = true))
        assertEquals(MuteMusicPause.Action.PLAY, pause.onMute(nowMuted = false, playing = false))
    }

    @Test fun musicAlreadyPausedStaysPausedAfterUnmute() {
        val pause = MuteMusicPause()
        assertNull(pause.onMute(nowMuted = true, playing = false))
        assertNull(pause.onMute(nowMuted = false, playing = false))
    }

    @Test fun musicTheDriverStartedDuringMuteIsNotPlayedTwice() {
        val pause = MuteMusicPause()
        pause.onMute(nowMuted = true, playing = true)
        assertNull(pause.onMute(nowMuted = false, playing = true))
    }

    @Test fun repeatedStatesDoNothing() {
        val pause = MuteMusicPause()
        assertNull(pause.onMute(nowMuted = false, playing = true))
        pause.onMute(nowMuted = true, playing = true)
        assertNull(pause.onMute(nowMuted = true, playing = false))
    }
}
