package com.shilapi.xcertplay

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GeelyHudWindowSettingsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test fun theWindowFromSettingsIsSavedInsideDisplay2AndResetToTheTestedBand() {
        assertEquals(GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.hudRect(context))
        assertEquals(HudRect(100, 600, 240, 120), GeelyClusterMap.saveHudRect(context, HudRect(100, 600, 240, 120)))
        assertEquals(HudRect(100, 600, 240, 120), GeelyClusterMap.hudRect(context))
        // A window moved past the edge stays whole on the display.
        assertEquals(HudRect(1920 - 240, 600, 240, 120), GeelyClusterMap.saveHudRect(context, HudRect(1900, 600, 240, 120)))
        assertEquals(GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.resetHudRect(context))
        assertEquals(GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.hudRect(context))
    }

    @Test fun aWindowSetInOtherStepsShowsTheClosestStep() {
        val steps = (0..1080 step 6).toList()
        assertEquals(762, DiPlayActivity.nearestStep(steps, 762))
        assertEquals(762, DiPlayActivity.nearestStep(steps, 763))
        assertEquals(1080, DiPlayActivity.nearestStep(steps, 5000))
        assertEquals(0, DiPlayActivity.nearestStep(steps, -3))
    }
}
