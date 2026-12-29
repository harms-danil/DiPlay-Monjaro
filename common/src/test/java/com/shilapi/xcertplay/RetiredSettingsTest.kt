package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class RetiredSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun theClusterCardsTurnOffOnceAndStayAsSavedAfter() {
        ClusterMusicSettings.saveEnabled(context, true)
        CallCardSettings.setEnabled(context, true)
        RetiredSettings.apply(context)
        assertFalse(ClusterMusicSettings.enabled(context))
        assertFalse(CallCardSettings.enabled(context))

        // Only once: what is saved afterwards (a test, a future switch) is not undone.
        ClusterMusicSettings.saveEnabled(context, true)
        RetiredSettings.apply(context)
        assertTrue(ClusterMusicSettings.enabled(context))
    }

    @Test fun theHudMapsOldDefaultsGiveWayOnceAndChosenValuesStay() {
        val hud = context.getSharedPreferences("geely_cluster_map", 0)
        val retired = context.getSharedPreferences("diplay_retired_settings", 0)
        fun view() = GeelyClusterMap.hudStream(context).let { it.factor to it.markerX }
        assertEquals(5 to 36, view())
        hud.edit().putInt("hud_k", 4).putInt("hud_mx", 30).commit()
        RetiredSettings.apply(context)
        assertEquals(5 to 36, view())
        hud.edit().putInt("hud_k", 4).commit()
        RetiredSettings.apply(context)
        assertEquals("chosen afterwards", 4 to 36, view())

        retired.edit().clear().commit()
        hud.edit().putInt("hud_k", 3).putInt("hud_mx", 45).commit()
        RetiredSettings.apply(context)
        assertEquals(3 to 45, view())
    }

    // The sync switch only hid the centre-screen card; off, it becomes the card's own switch off, once.
    @Test fun theCentreMapSyncSwitchOffTurnsTheCardOffOnce() {
        context.getSharedPreferences("diplay_retired_settings", 0).edit().clear().apply()
        AirPlayPersistence.saveCenterMapOverlay(context, true)
        AirPlayPersistence.saveCenterMapFollowsDashboard(context, false)
        RetiredSettings.apply(context)
        assertFalse(AirPlayPersistence.loadCenterMapOverlay(context))
        assertTrue(AirPlayPersistence.loadCenterMapFollowsDashboard(context))

        AirPlayPersistence.saveCenterMapOverlay(context, true)
        RetiredSettings.apply(context)
        assertTrue(AirPlayPersistence.loadCenterMapOverlay(context))
    }

    @Test fun theCentreMapCardStaysWhenTheSyncSwitchWasOn() {
        context.getSharedPreferences("diplay_retired_settings", 0).edit().clear().apply()
        AirPlayPersistence.saveCenterMapOverlay(context, true)
        AirPlayPersistence.saveCenterMapFollowsDashboard(context, true)
        RetiredSettings.apply(context)
        assertTrue(AirPlayPersistence.loadCenterMapOverlay(context))
    }
}
