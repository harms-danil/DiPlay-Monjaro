package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.SafeAreaRect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class ClusterSafeAreaPersistenceTest {
    @Test fun theClusterBoxIsSavedAndCleared() {
        val context = RuntimeEnvironment.getApplication()
        assertNull(AirPlayPersistence.loadClusterSafeAreaRect(context))
        val cluster = SafeAreaRect(300, 100, 1500, 620)
        AirPlayPersistence.saveClusterSafeAreaRect(context, cluster)
        assertEquals(cluster, AirPlayPersistence.loadClusterSafeAreaRect(context))
        AirPlayPersistence.clearClusterSafeAreaRect(context)
        assertNull(AirPlayPersistence.loadClusterSafeAreaRect(context))
    }

    @Test fun mapIsTheDefaultWithoutTheGeelyClusterButSavedChoicesRemain() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(com.shilapi.xcertplay.airplay.CarPlayClusterDisplay.Content.MAP,
            AirPlayPersistence.loadClusterContent(context))
        AirPlayPersistence.saveClusterContent(context, com.shilapi.xcertplay.airplay.CarPlayClusterDisplay.Content.INSTRUMENTS)
        assertEquals(com.shilapi.xcertplay.airplay.CarPlayClusterDisplay.Content.INSTRUMENTS,
            AirPlayPersistence.loadClusterContent(context))
    }

    @Test fun theClusterScalePresetRoundTripsThroughTheSettingsPreferences() {
        val context = RuntimeEnvironment.getApplication()
        AirPlayPersistence.saveClusterMapScalePercent(context, 125)
        assertEquals(125, AirPlayPersistence.loadClusterMapScalePercent(context))
        AirPlayPersistence.saveClusterMapScalePercent(context, 150)
        assertEquals(125, AirPlayPersistence.loadClusterMapScalePercent(context))
    }
}
