package com.shilapi.xcertplay

import android.bluetooth.BluetoothProfile
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeelyBluetoothMusicTest {
    private val phone = "44:A7:F4:3D:E9:17"

    @Test fun theChosenIphoneComingUpIsDropped() {
        assertTrue(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_CONNECTED, phone, phone))
        assertTrue(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_CONNECTING, phone.lowercase(), phone))
    }

    @Test fun anotherPhoneOrAGoingLinkIsLeftAlone() {
        assertFalse(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_CONNECTED, "11:22:33:44:55:66", phone))
        assertFalse(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_DISCONNECTED, phone, phone))
        assertFalse(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_CONNECTED, null, phone))
    }

    @Test fun nothingIsDroppedWithoutAChosenIphone() {
        assertFalse(GeelyBluetoothMusic.linkUp(BluetoothProfile.STATE_CONNECTED, phone, null))
    }

    @Test fun theIphoneCarPlayNamesIsABluetoothAddress() {
        assertEquals(phone, GeelyBluetoothMusic.sessionAddress(phone.lowercase()))
        assertEquals(phone, GeelyBluetoothMusic.sessionAddress(" $phone "))
        assertEquals(null, GeelyBluetoothMusic.sessionAddress(null))
        assertEquals(null, GeelyBluetoothMusic.sessionAddress("iPhone"))
        assertEquals(null, GeelyBluetoothMusic.sessionAddress("00:00:00:00:00:00"))
        assertEquals(null, GeelyBluetoothMusic.sessionAddress("44-A7-F4-3D-E9-17"))
    }

    @Test fun aRefusedDisconnectIsNotTriedAgainButAServiceRestartIs() {
        assertTrue(GeelyBluetoothMusic.refused(InvocationTargetException(SecurityException("BLUETOOTH_PRIVILEGED"))))
        assertTrue(GeelyBluetoothMusic.refused(SecurityException("denied")))
        assertFalse(GeelyBluetoothMusic.refused(InvocationTargetException(IllegalStateException("service restarting"))))
        assertFalse(GeelyBluetoothMusic.refused(IllegalStateException("proxy closed")))
    }

    @Test fun eachFurtherDropWaitsLongerUpToALimit() {
        assertEquals(500L, GeelyBluetoothMusic.dropDelayMillis(0))
        assertEquals(1_000L, GeelyBluetoothMusic.dropDelayMillis(1))
        assertEquals(2_000L, GeelyBluetoothMusic.dropDelayMillis(2))
        assertEquals(8_000L, GeelyBluetoothMusic.dropDelayMillis(10))
        assertEquals(3, GeelyBluetoothMusic.MAX_DROPS_PER_SESSION)
    }
}
