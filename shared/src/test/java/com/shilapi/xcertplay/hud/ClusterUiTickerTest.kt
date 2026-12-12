package com.shilapi.xcertplay.hud

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class ClusterUiTickerTest {
    @After fun tearDown() {
        ClusterUiTicker.streamControl = null
    }

    @Test fun everyTickAsksTheRunningSessionToShowTheClusterMap() {
        val requests = mutableListOf<Boolean>()
        ClusterUiTicker.streamControl = { requests += it }
        ClusterUiTicker.tick()
        ClusterUiTicker.tick()
        assertEquals(listOf(true, true), requests)
    }

    @Test fun aClearedControlIsNotAskedAgain() {
        val requests = mutableListOf<Boolean>()
        val control: (Boolean) -> Unit = { requests += it }
        BydNavigationOutputs.setClusterStreamControl(control)
        BydNavigationOutputs.clearClusterStreamControl(control)
        ClusterUiTicker.tick()
        assertEquals(emptyList<Boolean>(), requests)
    }
}
