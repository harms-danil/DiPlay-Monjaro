package com.shilapi.xcertplay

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
}
