package com.shilapi.xcertplay

import com.shilapi.xcertplay.hud.CarPlayCallCard
import com.shilapi.xcertplay.hud.CarPlayCallCard.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The car's voice channel closes for a CarPlay call, the hands-free link stays, and a silent call goes back. */
class CarCallSoundTest {
    private var enabled = true
    private var phase: Phase? = null
    private var carPlay = false
    private var ringtoneOnly = false
    private var alive = true
    private var stays: () -> Boolean = { false }
    private val done = mutableListOf<String>()
    private val notes = mutableListOf<String>()
    private val mover = CarCallSound.Mover({ enabled }, { phase?.let { CarPlayCallCard(it, "") } }, { alive }, { carPlay },
        { carPlay && !ringtoneOnly },
        { stays = it; done += "drop" }, { done += "back" }, { notes += it })

    // 2026-12-23 16:13: the car opens the channel at the ring, and again right after the wheel's answer.
    @Test fun theChannelClosesAtTheRingAndAfterTheWheelsAnswer() {
        phase = Phase.RINGING
        assertTrue(mover.onVoice(true))
        assertTrue(mover.onVoice(false))
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        carPlay = true
        repeat(20) { assertTrue(mover.check()) }
        assertEquals(listOf("drop", "drop"), done)
        phase = null
        assertFalse(mover.check())
    }

    @Test fun aConnectedCallCarPlayDoesNotPlayGoesBackToTheCarOnce() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        repeat(CarCallSound.SILENT_CHECKS - 1) { mover.check() }
        assertEquals(listOf("drop"), done)
        mover.check()
        assertEquals(listOf("drop", "back"), done)
        // The channel DiPlay opened again is not closed, and nothing is opened twice.
        mover.onVoice(true)
        repeat(10) { mover.check() }
        assertEquals(listOf("drop", "back"), done)
    }

    // A slow close is not the car taking the sound back.
    @Test fun aChannelSlowToCloseIsDroppedOnce() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        repeat(10) { mover.check() }
        assertEquals(listOf("drop"), done)
        assertEquals(emptyList<String>(), notes)
        assertFalse(stays())
    }

    @Test fun aChannelThatDoesNotOpenAgainIsAskedAFewTimes() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        repeat(60) { mover.check() }
        assertEquals(listOf("drop") + List(CarCallSound.MAX_RETURNS) { "back" }, done)
        // A drop still waiting for Bluetooth must not close it afterwards.
        assertTrue(stays())
    }

    // The driver moved the conversation to a headset: it must not come out of the car's speakers.
    @Test fun aCallCarPlayAlreadyPlayedIsNotGivenBackWhenItGoesSilent() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        carPlay = true
        repeat(5) { mover.check() }
        carPlay = false
        repeat(20) { mover.check() }
        mover.sessionEnded()
        assertEquals(listOf("drop"), done)
    }

    // Wi-Fi drops during a call: the calls are forgotten at once, the session stops seconds later.
    @Test fun aLostConnectionGivesTheConversationBack() {
        phase = Phase.ACTIVE
        carPlay = true
        mover.onVoice(true)
        mover.onVoice(false)
        mover.check()
        phase = null
        alive = false
        carPlay = false
        mover.check()
        mover.sessionEnded()
        assertEquals(listOf("drop", "back"), done)
    }

    // The ringtone goes on for a moment after the answer: it is not the conversation.
    @Test fun aRingtoneAfterTheAnswerIsNotTheConversation() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        carPlay = true
        ringtoneOnly = true
        repeat(4) { mover.check() }
        carPlay = false
        repeat(CarCallSound.SILENT_CHECKS) { mover.check() }
        assertEquals(listOf("drop", "back"), done)
    }

    // CarPlay's sound stops a moment before its session does.
    @Test fun aSilentSecondBeforeTheEndStillGivesTheConversationBack() {
        phase = Phase.ACTIVE
        carPlay = true
        mover.onVoice(true)
        mover.onVoice(false)
        repeat(5) { mover.check() }
        carPlay = false
        mover.check()
        mover.sessionEnded()
        assertEquals(listOf("drop", "back"), done)
    }

    @Test fun aDropStillWaitingWhenCarPlayEndsIsCancelled() {
        phase = Phase.ACTIVE
        mover.onVoice(true)
        assertFalse(stays())
        phase = null
        alive = false
        mover.check()
        assertTrue(stays())
    }

    // Before the answer CarPlay may ring without sound: nothing to give back yet.
    @Test fun aSilentRingIsNotGivenBack() {
        phase = Phase.RINGING
        mover.onVoice(true)
        mover.onVoice(false)
        repeat(30) { mover.check() }
        assertEquals(listOf("drop"), done)
    }

    // 2026-12-23 20:28: the car opened the channel at the ring and twice after the answer, all in an ordinary call.
    @Test fun anOrdinaryCallLeavesSpareDrops() {
        phase = Phase.RINGING
        mover.onVoice(true)
        mover.onVoice(false)
        phase = Phase.ACTIVE
        repeat(2) { mover.onVoice(true); mover.onVoice(false) }
        carPlay = true
        repeat(10) { mover.check() }
        repeat(2) { mover.onVoice(true); mover.onVoice(false) }
        assertEquals(List(5) { "drop" }, done)
        assertFalse(stays())
        assertEquals(emptyList<String>(), notes)
    }

    @Test fun aCarThatKeepsTakingTheSoundWins() {
        phase = Phase.ACTIVE
        repeat(CarCallSound.MAX_DROPS + 3) { mover.onVoice(true); mover.onVoice(false) }
        assertEquals(List(CarCallSound.MAX_DROPS) { "drop" }, done)
        // The next call starts afresh.
        phase = null
        mover.check()
        phase = Phase.RINGING
        mover.onVoice(true)
        assertEquals(CarCallSound.MAX_DROPS + 1, done.size)
    }

    // The iPhone's word about the call may come just after the sound; a sound without a call is not CarPlay's.
    @Test fun aCallKnownAMomentLaterCountsAndASoundWithoutACallStays() {
        assertTrue(mover.onVoice(true))
        assertTrue(mover.check())
        assertEquals(emptyList<String>(), done)
        phase = Phase.RINGING
        mover.check()
        assertEquals(listOf("drop"), done)

        done.clear()
        phase = null
        mover.onVoice(false)
        mover.check()
        mover.onVoice(true)
        repeat(CarCallSound.CALL_WAIT_CHECKS - 1) { assertTrue(mover.check()) }
        assertFalse(mover.check())
        assertEquals(emptyList<String>(), done)
    }

    @Test fun aConversationGoesBackToTheCarWhenCarPlayEnds() {
        phase = Phase.ACTIVE
        carPlay = true
        mover.onVoice(true)
        mover.onVoice(false)
        mover.check()
        // The session has already forgotten its calls here.
        phase = null
        mover.sessionEnded()
        assertEquals(listOf("drop", "back"), done)
    }

    @Test fun nothingIsOpenedWhenCarPlayEndsWithoutAConversation() {
        phase = Phase.RINGING
        mover.onVoice(true)
        mover.onVoice(false)
        mover.check()
        mover.sessionEnded()
        phase = null
        mover.check()
        mover.sessionEnded()
        assertEquals(listOf("drop"), done)
    }

    @Test fun inAnotherModeNothingIsTouched() {
        enabled = false
        phase = Phase.ACTIVE
        mover.onVoice(true)
        mover.onVoice(false)
        repeat(10) { mover.check() }
        assertEquals(emptyList<String>(), done)
    }
}
