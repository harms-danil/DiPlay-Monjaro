package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarHotspotCompanionTest {
    // 2026-12-24: the iPhone's hotspot was silent for minutes after a call, and three searches were not enough.
    @Test fun aReturnSearchesEvery15Seconds() {
        assertEquals(listOf(3_000L, 18_000L, 33_000L, 48_000L), (0..3).map(CarHotspotCompanion::returnAskAfterMillis))
    }

    @Test fun theBlockDropsWhatTheHotspotForwardsForBothFamiliesWithoutStackingRules() {
        val command = CarHotspotCompanion.forwardBlockCommand("wlan1")
        assertEquals(
            "su 0 sh -c 'ip6tables -C FORWARD -i wlan1 -j DROP 2>/dev/null || ip6tables -I FORWARD 1 -i wlan1 -j DROP; " +
                "iptables -C FORWARD -i wlan1 -j DROP 2>/dev/null || iptables -I FORWARD 1 -i wlan1 -j DROP; " +
                "echo DIPLAY_FORWARD_BLOCK=\$?'",
            command,
        )
    }

    @Test fun anInterfaceNameThatCouldEscapeTheShellIsRefused() {
        listOf("", "wlan1; reboot", "wlan1'", "a b", "averyveryverylongname").forEach {
            assertNull(it, CarHotspotCompanion.forwardBlockCommand(it))
        }
    }

    @Test fun onlyTheMarkerWithStatusZeroCountsAsApplied() {
        assertTrue(CarHotspotCompanion.forwardBlockApplied("warning\nDIPLAY_FORWARD_BLOCK=0\n"))
        assertFalse(CarHotspotCompanion.forwardBlockApplied("DIPLAY_FORWARD_BLOCK=1"))
        assertFalse(CarHotspotCompanion.forwardBlockApplied("su: not found"))
        assertFalse(CarHotspotCompanion.forwardBlockApplied(null))
    }
}

class RejoinGateTest {
    @Test fun aFinishedRejoinAnswersAtOnce() {
        val gate = RejoinGate()
        gate.finish(joined = true)
        val outcome = gate.await(5_000)
        assertEquals(true, outcome.joined)
        assertTrue(outcome.waitedMillis < 1_000)
    }

    @Test fun aRunningRejoinAnswersNullWhenTheWaitEnds() {
        assertNull(RejoinGate().await(20).joined)
    }

    @Test fun theFirstOutcomeStays() {
        val gate = RejoinGate()
        gate.finish(joined = false)
        gate.finish(joined = true)
        assertEquals(false, gate.await(0).joined)
    }

    @Test fun aRejoinFinishedOnAnotherThreadWakesTheWait() {
        val gate = RejoinGate()
        Thread { Thread.sleep(50); gate.finish(joined = true) }.start()
        assertEquals(true, gate.await(5_000).joined)
    }
}

class RejoinGateClaimTest {
    @Test fun onlyTheFirstWaitClaimsTheGate() {
        val gate = RejoinGate()
        assertTrue(gate.claim())
        assertFalse(gate.claim())
    }
}
