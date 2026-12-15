package com.shilapi.xcertplay

import android.Manifest
import android.provider.Settings
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AppPermissionsScreenTest {
    @Test fun theStandardScreenComesFirstThenTheAospOnesForThisPackage() {
        val intents = AppPermissionsScreen.intents("com.shihab.diplay")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intents.first().action)
        assertTrue(intents.size > 1)
        intents.forEach { assertEquals("package:com.shihab.diplay", it.dataString) }
        intents.drop(1).forEach { assertEquals("com.android.settings", it.component?.packageName) }
    }

    @Test fun android9AsksOnlyForWhatItHas() {
        val android9 = AppPermissionsScreen.runtime(28)
        assertTrue(Manifest.permission.RECORD_AUDIO in android9)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in android9)
        assertFalse(Manifest.permission.BLUETOOTH_CONNECT in android9)
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in AppPermissionsScreen.runtime(31))
    }

    @Test fun bothLocationPermissionsReadAsOneName() {
        val names = AppPermissionsScreen.names(listOf(Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.RECORD_AUDIO))
        assertEquals(listOf(R.string.settings_app_permission_location, R.string.settings_app_permission_microphone), names)
    }
}
