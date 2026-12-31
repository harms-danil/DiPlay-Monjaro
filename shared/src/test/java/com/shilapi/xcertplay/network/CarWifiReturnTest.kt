package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class CarWifiReturnTest {
    private val second = 1_000_000_000L
    private val on = CarWifiClientState.Snapshot(enabled = true, connected = true, supplicant = "COMPLETED",
        frequencyMHz = 5220, rssi = -55, uptimeSeconds = 100)
    private val lost = on.copy(connected = false, supplicant = "DISCONNECTED", frequencyMHz = null, rssi = null)
    private var call = false
    private val waits = mutableListOf<Long>()
    private val attempts get() = waits.size
    private var launch: (() -> Unit) -> Unit = { it() }
    private val memory = CarWifiReturn.Memory()
    private var back = controller()
    private var joins: Boolean? = false
    /** Attempts that go on, as on a car whose iPhone is still silent. */
    private val searching = mutableListOf<() -> Unit>()
    private var now = 0L
    private var heard: Long? = null

    /** The host makes a new controller for every reconnect. */
    private fun controller() = CarWifiReturn({ call }, { waits += it; joins }, { now }, { launch(it) }, memory, { heard })

    /** Polls every 5 s as [CarWifiWatch] does, from [from] to [to] seconds. */
    private fun poll(snapshot: CarWifiClientState.Snapshot, from: Int, to: Int = from) {
        for (at in from..to step 5) back.onPoll(snapshot, at * second)
    }

    @Test fun aLostNetworkIsSearchedForAfterFiveSecondsByOneAttemptThatGoesOn() {
        launch = { searching += it }
        poll(on, 0)
        poll(lost, 5)
        assertEquals("a moment for the car itself", 0, searching.size)
        poll(lost, 10)
        assertEquals(1, searching.size)
        poll(lost, 15, 600)
        assertEquals(1, searching.size)
        searching.single()()
        assertEquals("ten minutes after the loss", listOf(595_000L), waits)
    }

    @Test fun afterTenMinutesItIsAShortAttemptOnceAMinute() {
        launch = { searching += it }
        poll(on, 0)
        poll(lost, 5, 600)
        searching.single()()
        launch = { it() }
        poll(lost, 605)
        assertEquals(listOf(595_000L, 12_000L), waits)
        poll(lost, 610, 660)
        assertEquals(2, attempts)
        poll(lost, 665, 784)
        assertEquals(listOf(12_000L, 12_000L), waits.drop(2))
        poll(lost, 785, 4000)
        assertEquals("never ends", 4 + 54, attempts)
    }

    @Test fun anAttemptThatEndsEarlyIsRepeatedAfter15Seconds() {
        poll(on, 0)
        poll(lost, 5, 20)
        assertEquals(1, attempts)
        poll(lost, 25)
        assertEquals(2, attempts)
        assertEquals("for the rest of the ten minutes", listOf(595_000L, 580_000L), waits)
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

    @Test fun aNewCallAndANewLossStartAnew() {
        poll(on, 0)
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        call = true
        poll(lost, 15, 20)
        call = false
        poll(lost, 25, 30)
        assertEquals(2, attempts)
        poll(on, 35)
        poll(lost, 40, 45)
        assertEquals(3, attempts)
        assertEquals("ten minutes from each", 1, waits.toSet().size)
    }

    @Test fun aCarThatWasNotOnANetworkOrIsSwitchedOffIsLeftAlone() {
        poll(lost, 0, 300)
        assertEquals("never joined in this session", 0, attempts)
        poll(on, 305)
        poll(lost.copy(enabled = false), 310, 600)
        assertEquals("switched off", 0, attempts)
    }

    // The driver switches Wi-Fi off and on to repair it, and our pause would keep it from joining by itself.
    @Test fun wifiSwitchedOffAndOnAgainIsSearchedForAgain() {
        poll(on, 0)
        poll(lost, 5, 10)
        poll(lost.copy(enabled = false), 15, 20)
        assertEquals(1, attempts)
        poll(lost, 25)
        assertEquals("a moment for the car itself", 1, attempts)
        poll(lost, 30)
        assertEquals(2, attempts)
    }

    // Android names the network while the client still joins it: a join that fails must not start the count again.
    @Test fun aClientStillJoiningIsNeitherLostNorBack() {
        poll(on.copy(supplicant = "ASSOCIATING"), 0)
        poll(lost, 5, 300)
        assertEquals("never got on it", 0, attempts)
        poll(on, 305)
        poll(lost, 310, 315)
        assertEquals(1, attempts)
        for (at in 320..350 step 10) {
            poll(lost, at)
            poll(on.copy(supplicant = "ASSOCIATING"), at + 5)
        }
        assertEquals("the count goes on", listOf(595_000L, 580_000L, 560_000L), waits)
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

    // 2026-12-31 14:31: the iPhone left the car's hotspot together with its own, and its dead session ended just after
    // the return. The returns went off until DiPlay was restarted.
    @Test fun aSessionThatWasSilentBeforeTheSearchDoesNotEndTheReturns() {
        joins = true
        poll(on, 0)
        heard = 3 * second
        now = 21 * second
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        now = 23 * second
        assertEquals(false, back.onSessionEnded())
        back = controller()
        poll(on, 100)
        poll(lost, 105, 110)
        assertEquals("the next loss is searched for", 2, attempts)
    }

    @Test fun aSessionStillHeardWhenTheSearchBeganEndsThem() {
        joins = true
        poll(on, 0)
        heard = 12 * second
        now = 21 * second
        poll(lost, 5, 10)
        now = 30 * second
        assertEquals(true, back.onSessionEnded())
    }

    @Test fun aJoinBeforeTheNextAnswerIsNotSilence() {
        joins = true
        poll(on, 0)
        heard = 9 * second
        now = 10 * second + 300_000_000L
        poll(lost, 5, 10)
        now = 20 * second
        assertEquals(true, back.onSessionEnded())
    }

    @Test fun aSilentSessionIsKnownAfterAShortAttemptToo() {
        poll(on, 0)
        heard = 3 * second
        poll(lost, 5, 10)
        poll(on, 20)
        now = 25 * second
        assertEquals(false, back.onSessionEnded())
    }

    /** CarPlayController says so when no session is left; the next one must not pay for this join. */
    @Test fun aJoinWithoutASessionIsNotRemembered() {
        joins = true
        poll(on, 0)
        heard = Long.MIN_VALUE
        now = 12 * second
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        now = 15 * second
        assertEquals(false, controller().onSessionEnded())
    }

    @Test fun aJoinJustAfterAnAttemptEndedCountsAsAReturn() {
        poll(on, 0)
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        poll(on.copy(supplicant = "ASSOCIATING"), 15)
        poll(on, 20, 25)
        now = 30 * second
        assertEquals(true, back.onSessionEnded())
    }

    // The rejoin of a new session still runs, and returns must stay on when CarPlay drops after its join.
    @Test fun aJoinWithoutASearchOfOursIsNotAReturn() {
        joins = null
        poll(on, 0)
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        poll(on, 15)
        now = 25 * second
        assertEquals(false, back.onSessionEnded())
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
        poll(lost, 530, 540)
        assertEquals(1, attempts)
    }

    @Test fun aSessionThatEndsWhileLostStartsTheDelaysAnew() {
        poll(on, 0)
        poll(lost, 5, 10)
        assertEquals(1, attempts)
        back.onSessionEnded()
        poll(lost, 900)
        assertEquals("not at once", 1, attempts)
        poll(lost, 905, 915)
        assertEquals(2, attempts)
    }

    @Test fun anAttemptStillRunningIsNotStartedTwice() {
        launch = { searching += it }
        poll(on, 0)
        poll(lost, 5, 120)
        assertEquals(1, searching.size)
        searching.single()()
        poll(lost, 125)
        assertEquals(2, searching.size)
    }
}
