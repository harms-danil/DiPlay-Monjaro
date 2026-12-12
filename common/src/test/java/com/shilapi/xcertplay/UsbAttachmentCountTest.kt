package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * An iPhone plugged in opens the projection screen at once and counts as a connection start, which a wireless
 * connection waiting for the root read gives way to. Only a new plug-in counts: a recreation or a start from
 * Recents brings back the same old intent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], shadows = [HostConnectionSettingsRefreshTest.Bootstrap::class])
class UsbAttachmentCountTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val hosts = mutableListOf<ActivityController<CarPlayHostActivity>>()

    @Before fun setUp() {
        clearSettings()
        // The driver had chosen Wi-Fi: only a new plug-in switches back to USB.
        AirPlayPersistence.saveWirelessEnabled(app, true)
    }

    @After fun tearDown() {
        hosts.forEach { runCatching { it.pause().stop().destroy() } }
        CarPlayBackgroundSession.clear()
        clearSettings()
    }

    private fun clearSettings() {
        for (name in listOf("diplay", "xcertplay_airplay")) app.getSharedPreferences(name, 0).edit().clear().commit()
    }

    private fun iphonePluggedIn(flags: Int = 0): Intent = Intent(app, CarPlayHostActivity::class.java)
        .setAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        .addFlags(flags)
        .putExtra(UsbManager.EXTRA_DEVICE, ReflectionHelpers.newInstance(UsbDevice::class.java).apply {
            ReflectionHelpers.setField(this, "mName", "/dev/bus/usb/001/002")
            ReflectionHelpers.setField(this, "mVendorId", IphoneUsbMatcher.APPLE_VENDOR_ID)
            ReflectionHelpers.setField(this, "mProductId", 0x12a8)
        })

    private fun open(intent: Intent, saved: Bundle? = null) =
        Robolectric.buildActivity(CarPlayHostActivity::class.java, intent).also { hosts += it }.create(saved)

    @Test fun anIphonePluggedInCountsAsAConnectionAndSwitchesToUsb() {
        val before = CarPlayBackgroundSession.connectionStarts
        open(iphonePluggedIn())
        assertEquals(before + 1, CarPlayBackgroundSession.connectionStarts)
        assertFalse(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun aRecreatedScreenDoesNotCountTheOldPlugInAgain() {
        val before = CarPlayBackgroundSession.connectionStarts
        // As after a change of DiPlay's language or of the video output: the same intent, with saved state.
        open(iphonePluggedIn(), Bundle())
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun aStartFromRecentsDoesNotCountTheOldPlugInAgain() {
        val before = CarPlayBackgroundSession.connectionStarts
        open(iphonePluggedIn(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun anotherUsbDeviceIsNotAConnection() {
        val before = CarPlayBackgroundSession.connectionStarts
        val stick = iphonePluggedIn()
        ReflectionHelpers.setField(stick.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE), "mVendorId", 0x0781)
        open(stick)
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }
}
