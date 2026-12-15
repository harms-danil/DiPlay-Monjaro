package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.media.CarPauseUndo.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPauseUndoTest {
    private var clock = 100_000L
    private val undo = CarPauseUndo { clock }

    private fun state(playing: Boolean, title: String? = "Song") = CarPlayNowPlaying(title = title, playing = playing)
    private fun at(millis: Long, playing: Boolean, title: String? = "Song", enabled: Boolean = true,
        callActive: Boolean = false): Decision? {
        clock += millis
        return undo.onNowPlaying(state(playing, title), { enabled }, callActive)
    }

    @Test fun aPauseRightAfterTheStartIsUndone() {
        assertNull(at(0, playing = true))
        assertEquals(Decision.UNDO, at(700, playing = false))
        assertEquals(700L, undo.sinceStart())
    }

    @Test fun aLatePauseIsTheDrivers() {
        at(0, playing = true)
        assertNull(at(CarPauseUndo.WINDOW_MS + 1, playing = false))
    }

    @Test fun aNewTrackWhilePlayingStartsTheWindowAgain() {
        at(0, playing = true, title = "One")
        assertNull(at(60_000, playing = true, title = "Two"))
        assertEquals(Decision.UNDO, at(800, playing = false, title = "Two"))
    }

    @Test fun recentInputMakesItTheDriversPause() {
        at(0, playing = true)
        clock += 300
        undo.userInput()
        assertEquals(Decision.USER, at(400, playing = false))
    }

    // The tap on "next" or "play" starts the track; the car's pause after it is still the car's.
    @Test fun theTapThatStartedTheTrackDoesNotCount() {
        undo.userInput()
        at(300, playing = true)
        assertEquals(Decision.UNDO, at(700, playing = false))
    }

    @Test fun aPauseThatAlsoChangesTheTitleCountsFromThePreviousStart() {
        at(0, playing = true, title = "One")
        assertEquals(Decision.UNDO, at(900, playing = false, title = "Two"))
        assertEquals(900L, undo.sinceStart())
    }

    @Test fun theDriversPauseUsesNoUndo() {
        at(0, playing = true)
        clock += 200
        undo.userInput()
        assertEquals(Decision.USER, at(300, playing = false))
        at(5_000, playing = true)
        assertEquals(Decision.UNDO, at(500, playing = false))
        at(300, playing = true)
        assertEquals(Decision.UNDO, at(500, playing = false))
    }

    @Test fun inputAfterTheDecisionIsSeen() {
        at(0, playing = true)
        assertEquals(Decision.UNDO, at(600, playing = false))
        val decided = undo.now()
        assertFalse(undo.inputSince(decided))
        clock += 100
        undo.userInput()
        assertTrue(undo.inputSince(decided))
    }

    @Test fun offOrDuringACallNothingIsDecided() {
        at(0, playing = true)
        assertNull(at(500, playing = false, enabled = false))
        at(0, playing = true)
        assertNull(at(500, playing = false, callActive = true))
    }

    @Test fun aTrackIsUndoneTwiceAtMostAndANewTrackAgain() {
        at(0, playing = true)
        assertEquals(Decision.UNDO, at(600, playing = false))
        at(400, playing = true)
        assertEquals(Decision.UNDO, at(600, playing = false))
        at(400, playing = true)
        assertEquals(Decision.GAVE_UP, at(600, playing = false))
        at(1_000, playing = true, title = "Next")
        assertEquals(Decision.UNDO, at(600, playing = false, title = "Next"))
    }

    @Test fun nothingWithoutAPlayBefore() {
        assertNull(at(0, playing = false))
        undo.reset()
        at(0, playing = true)
        undo.reset()
        assertNull(at(300, playing = false))
    }
}
