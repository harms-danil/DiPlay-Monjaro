package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class CarWifiReturnTest {
    private val second = 1_000_000_000L
    private val on = CarWifiClientState.Snapshot(enabled = true, connected = true, supplicant = "COMPLETED",
        frequencyMHz = 5220, rssi = -55, uptimeSeconds = 100)
    private val lost = on.copy(connected = false, supplicant = "DISCONNECTED", frequencyMHz = null, rssi = null)
    private var call = false
    private var attempts = 0
    private var launch: (() -> Unit) -> Unit = { it() }
    private val memory = CarWifiReturn.Memory()
    private var back = controller()
    private var joins = false
    private var now = 0L

    /** The host makes a new controller for every reconnect. */
    private fun controller() = CarWifiReturn({ call }, { attempts += 1; joins }, { now }, { launch(it) }, memory)

    /** Polls every 5 s as [CarWifiWatch] does, from [from] to [to] seconds. */
    private fun poll(snapshot: CarWifiClientState.Snapshot, from: Int, to: Int = from) {
        for (at in from..to step 5) back.onPoll(snapshot, at * second)
    }

    @Test fun aLostNetworkIsTriedAfterFiveSecondsAMinuteAndThreeAndThenLeft() {
        poll(on, 0)
        poll(lost, 5)
        assertEquals("a moment for the car itself", 0, attempts)
        poll(lost, 10)
        assertEquals(1, attempts)
        poll(lost, 15, 60)
        assertEquals(1, attempts)
        poll(lost, 65)
        assertEquals(2, attempts)
        poll(lost, 70, 185)
        assertEquals(3, attempts)
        poll(lost, 190, 2000)
        assertEquals(3, attempts)
    }

    // 2026-12-23 20:28: lost 19 s into the call. A search would cut the talk, which goes over the car's own Wi-Fi.
    @Test fun aLossDuringACallWaitsForItsEnd() {
        poll(on, 0)
        call = true
        poll(lost, 5, 300)
        assertEquals(0, attempts)
        call = false
        poll(lost, 305)
        assertEquals(0, attempts)
        poll(lost, 310)
        assertEquals(1, attempts)
    }

    @Test fun aNewCallAndANewLossStartTheCountAgain() {
        poll(on, 0)
        poll(lost, 5, 400)
        assertEquals(3, attempts)
        call = true
        poll(lost, 405, 420)
        call = false
        poll(lost, 425, 430)
        assertEquals(4, attempts)
        poll(on, 435)
        poll(lost, 440, 445)
        assertEquals(5, attempts)
    }

    @Test fun aCarThatWasNotOnANetworkOrIsSwitchedOffIsLeftAlone() {
        poll(lost, 0, 300)
        assertEquals("never joined in this session", 0, attempts)
        poll(on, 305)
        poll(lost.copy(enabled = false), 310, 600)
        poll(lost, 605, 900)
        assertEquals("switched off meanwhile", 0, attempts)
    }

    // Android names the network while the client still joins it: a join that fails must not start the count again.
    @Test fun aClientStillJoiningIsNeitherLostNorBack() {
        poll(on.copy(supplicant = "ASSOCIATING"), 0)
        poll(lost, 5, 300)
        assertEquals("never got on it", 0, attempts)
        poll(on, 305)
        for (at in 310..2000 step 10) {
            poll(lost, at)
            poll(on.copy(supplicant = "ASSOCIATING"), at + 5)
        }
        assertEquals(3, attempts)
    }

    @Test fun aSessionThatDropsRightAfterAReturnEndsTheReturns() {
        joins = true
        poll(on, 0)
        poll(lost, 5, 10)
        now = 30 * second
        assertEquals("long after it", false, back.onSessionEnded())
        poll(on, 40)
        poll(lost, 45, 50)
        assertEquals(2, attempts)
        now = 41 * second
        assertEquals(true, back.onSessionEnded())
        back = controller()
        poll(on, 100)
        poll(lost, 105, 500)
        assertEquals(2, attempts)
    }

    // CarPlay reconnects during the call that took the network away.
    @Test fun aNewControllerKnowsTheCarWasOnANetworkButCountsAnew() {
        poll(on, 0)
        call = true
        poll(lost, 5, 30)
        back.onSessionEnded()
        back = controller()
        poll(lost, 500, 520)
        assertEquals(0, attempts)
        call = false
        poll(lost, 525)
        assertEquals("the delays start from the end of the call", 0, attempts)
        poll(lost, 530, 580)
        assertEquals(1, attempts)
    }

    @Test fun aSessionThatEndsWhileLostStartsTheDelaysAnew() {
        poll(on, 0)
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        back.onSessionEnded()
        poll(lost, 900)
        assertEquals("not at once", 1, attempts)
        poll(lost, 905, 950)
        assertEquals(2, attempts)
    }

    @Test fun anAttemptStillRunningIsNotStartedTwice() {
        val pending = mutableListOf<() -> Unit>()
        launch = { pending += it }
        poll(on, 0)
        poll(lost, 5, 120)
        assertEquals(1, pending.size)
        pending.single()()
        poll(lost, 125)
        assertEquals(2, pending.size)
    }
}
