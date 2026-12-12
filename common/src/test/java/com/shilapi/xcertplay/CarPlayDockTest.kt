package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayDockTest {
    @Test
    fun onlyFixedEdgesMoveLive() {
        assertTrue(CarPlayDock.movesLive(CarPlayDock.DRIVER_SIDE, CarPlayDock.BOTTOM))
        assertTrue(CarPlayDock.movesLive(CarPlayDock.BOTTOM, CarPlayDock.DRIVER_SIDE))
        assertFalse(CarPlayDock.movesLive(CarPlayDock.AUTOMATIC, CarPlayDock.BOTTOM))
        assertFalse(CarPlayDock.movesLive(CarPlayDock.DRIVER_SIDE, CarPlayDock.AUTOMATIC))
    }

    @Test fun anAutomaticDockKeepsItsSingleAreaPlaceBesideTheSidePanel() {
        assertEquals(CarPlayDock.DRIVER_SIDE, CarPlayDock.forSession(CarPlayDock.AUTOMATIC, portrait = false))
        assertEquals(CarPlayDock.BOTTOM, CarPlayDock.forSession(CarPlayDock.AUTOMATIC, portrait = true))
        // A dock the driver placed stays where they put it.
        assertEquals(CarPlayDock.BOTTOM, CarPlayDock.forSession(CarPlayDock.BOTTOM, portrait = false))
        assertEquals(CarPlayDock.DRIVER_SIDE, CarPlayDock.forSession(CarPlayDock.DRIVER_SIDE, portrait = true))
    }
}
