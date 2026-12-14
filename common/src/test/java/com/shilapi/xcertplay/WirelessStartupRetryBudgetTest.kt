package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupFailure.FIRST_TCP_TIMEOUT
import com.shilapi.xcertplay.network.WirelessStartupFailure.HOTSPOT_NOT_READY
import org.junit.Assert.*
import org.junit.Test

class WirelessStartupRetryBudgetTest {
    @Test fun afterFiveQuickRetriesKeepsTryingOnceAMinute() {
        val budget = WirelessStartupRetryBudget()
        val retries = List(8) { budget.next(HOTSPOT_NOT_READY)!! }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 60_000L, 60_000L, 60_000L), retries.map { it.delayMillis })
        assertEquals(listOf(false, false, false, false, false, true, true, true), retries.map { it.slow })
        assertEquals(8, budget.retries)
        budget.manualRetry()
        assertEquals(WirelessStartupRetryBudget.Retry(2_000L, slow = false, restartHotspot = false), budget.next(HOTSPOT_NOT_READY))
    }

    @Test fun stopsOnlyForFailuresNoRetryCanChange() {
        val budget = WirelessStartupRetryBudget()
        WirelessStartupFailure.entries.filterNot { it.retryable }.forEach { assertNull(budget.next(it)) }
        assertEquals(0, budget.retries)
    }

    @Test fun restartsTheHotspotOnTheSecondMissInARowThenEveryFourth() {
        val budget = WirelessStartupRetryBudget()
        val restarts = List(10) { budget.next(FIRST_TCP_TIMEOUT)!!.restartHotspot }
        assertEquals(listOf(false, true, false, false, false, true, false, false, false, true), restarts)
    }

    @Test fun anotherFailureBreaksTheRunOfMisses() {
        val budget = WirelessStartupRetryBudget()
        assertFalse(budget.next(FIRST_TCP_TIMEOUT)!!.restartHotspot)
        assertFalse(budget.next(HOTSPOT_NOT_READY)!!.restartHotspot)
        assertFalse(budget.next(FIRST_TCP_TIMEOUT)!!.restartHotspot)
        assertTrue(budget.next(FIRST_TCP_TIMEOUT)!!.restartHotspot)
        budget.manualRetry()
        assertEquals(0, budget.hotspotMisses)
        assertFalse(budget.next(FIRST_TCP_TIMEOUT)!!.restartHotspot)
    }

    @Test fun onlyContinuousVideoSessionResetsBudget() {
        val budget = WirelessStartupRetryBudget()
        budget.next(FIRST_TCP_TIMEOUT)
        val one = Any()
        assertFalse(budget.resetIfStable(one, 120_000))
        assertTrue(budget.firstFrame(one, 100))
        assertFalse(budget.firstFrame(one, 200))
        assertFalse(budget.resetIfStable(one, 60_099))
        budget.disconnected()
        assertFalse(budget.resetIfStable(one, 60_100))
        val two = Any()
        assertTrue(budget.firstFrame(two, 70_000))
        assertFalse(budget.resetIfStable(one, 130_000))
        assertTrue(budget.resetIfStable(two, 130_000))
        assertEquals(0, budget.retries)
        assertEquals(0, budget.hotspotMisses)
    }
}
