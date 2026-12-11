package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class CarPhoneCallsOnlyTest {
    private val context get() = RuntimeEnvironment.getApplication()

    /** A call is heard once by default: CarPlay goes quiet while the car's own phone has it. */
    @Test fun onByDefaultAndKeepsTheDriversChoice() {
        assertTrue(AirPlayPersistence.loadCarPhoneCallsOnly(context))
        AirPlayPersistence.saveCarPhoneCallsOnly(context, false)
        assertFalse(AirPlayPersistence.loadCarPhoneCallsOnly(context))
    }
}
