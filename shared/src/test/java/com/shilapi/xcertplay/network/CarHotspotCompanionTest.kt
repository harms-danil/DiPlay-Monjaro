package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarHotspotCompanionTest {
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
