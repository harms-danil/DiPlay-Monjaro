package com.shilapi.xcertplay

import com.shilapi.xcertplay.GeelyClusterMap.Layout
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeelyClusterMapLayoutTest {
    @Test fun theMapFillsTheClusterCanvasByDefault() {
        assertEquals(Layout(0, 0, 1920, 720), Layout.DEFAULT)
        assertEquals(Layout.DEFAULT, Layout.sanitize(0, 0, 1920, 720))
    }

    @Test fun theStreamHasTheWindowSize() {
        val d = Layout.DEFAULT
        val config = CarPlayClusterDisplay.config(d.width, d.height, 100)
        assertEquals(d.width, config.widthPixels)
        assertEquals(d.height, config.heightPixels)
    }

    @Test fun sizesRoundDownToMultiplesOf8AndTheWindowStaysOnTheCanvas() {
        assertEquals(Layout(0, 0, 1200, 432), Layout.sanitize(-5, -1, 1207, 439))
        assertEquals(Layout(1920 - 400, 720 - 200, 400, 200), Layout.sanitize(1900, 700, 400, 200))
        assertEquals(Layout(0, 0, 1920, 720), Layout.sanitize(0, 0, 5000, 5000))
        assertEquals(Layout(10, 10, 320, 120), Layout.sanitize(10, 10, 1, 1))
        assertEquals(Layout(0, 0, 320, 120), Layout.sanitize(0, 0, 64, 64))
    }

    @Test fun aYesIsKeptAndANoIsAskedAgainAfterAWhile() {
        assertEquals(true, cachedAvailability(true, 0, 1_000_000))
        assertNull(cachedAvailability(null, 0, 0))
        assertEquals(false, cachedAvailability(false, 1_000, 5_000))
        assertNull(cachedAvailability(false, 1_000, 11_000))
    }

    @Test fun onlyMConfigPlus48Point3AndLaterAddTheirHudWindowAgain() {
        assertFalse(mconfigVersionAtLeast("48.2", 48, 3))
        assertTrue(mconfigVersionAtLeast("48.3", 48, 3))
        assertTrue(mconfigVersionAtLeast("49", 48, 3))
        assertTrue(mconfigVersionAtLeast(" 50.1-beta", 48, 3))
        assertFalse(mconfigVersionAtLeast("47.9", 48, 3))
        assertFalse(mconfigVersionAtLeast(null, 48, 3))
        assertFalse(mconfigVersionAtLeast("test", 48, 3))
    }

    @Test fun srcAndTheHudRouteOpenTheMapOnlyInASessionWithTheSettingOn() {
        assertEquals(ClusterMapRequest.NO_SESSION, clusterMapRequest(connected = false, mapEnabled = true))
        assertEquals(ClusterMapRequest.NO_SESSION, clusterMapRequest(connected = false, mapEnabled = false))
        assertEquals(ClusterMapRequest.DISABLED, clusterMapRequest(connected = true, mapEnabled = false))
        assertEquals(ClusterMapRequest.ALLOWED, clusterMapRequest(connected = true, mapEnabled = true))
    }
}

class HudFitScaleTest {
    @Test fun theSameShapeFillsTheWindow() {
        assertEquals(1f to 1f, hudFitScale(192, 96, 768, 384))
    }

    @Test fun aWiderWindowKeepsTheStreamShapeWithBlackAtTheSides() {
        // 192x96 at the connection, then 248x96 in Settings: the map is not stretched.
        val (x, y) = hudFitScale(248, 96, 768, 384)
        assertEquals(192f / 248f, x, 0.001f)
        assertEquals(1f, y, 0.001f)
    }

    @Test fun aTallerWindowKeepsTheStreamShapeWithBlackAboveAndBelow() {
        val (x, y) = hudFitScale(192, 192, 768, 384)
        assertEquals(1f, x, 0.001f)
        assertEquals(0.5f, y, 0.001f)
    }

    @Test fun anEmptySizeLeavesThePictureAsItIs() {
        assertEquals(1f to 1f, hudFitScale(0, 96, 768, 384))
        assertEquals(1f to 1f, hudFitScale(192, 96, 0, 0))
    }
}
