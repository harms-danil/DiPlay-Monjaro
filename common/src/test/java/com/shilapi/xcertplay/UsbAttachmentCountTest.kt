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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * An iPhone plugged in opens the projection screen at once and counts as a connection start, which a wireless
 * connection waiting for the root read gives way to. Only a new plug-in counts: a recreation or a start from
 * Recents brings back the same old intent, also when the screen forwards it to the other declaration
 * ("Keep CarPlay in the launcher card"), which starts without saved state or flags.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], shadows = [HostConnectionSettingsRefreshTest.Bootstrap::class])
class UsbAttachmentCountTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val hosts = mutableListOf<ActivityController<out CarPlayHostActivity>>()

    @Before fun setUp() {
        clearSettings()
        // The driver had chosen Wi-Fi: only a new plug-in switches back to USB.
        AirPlayPersistence.saveWirelessEnabled(app, true)
    }

    @After fun tearDown() {
        hosts.forEach { runCatching { it.pause().stop().destroy() } }
        CarPlayBackgroundSession.resetForTest()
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

    private fun <T : CarPlayHostActivity> open(intent: Intent, saved: Bundle? = null,
        screen: Class<T> = @Suppress("UNCHECKED_CAST") (CarPlayHostActivity::class.java as Class<T>)) =
        Robolectric.buildActivity(screen, intent).also { hosts += it }.create(saved)

    /** The intent a forwarding screen started, or fails when it opened itself instead. */
    private fun forwardedFrom(intent: Intent): Intent {
        val forwarder = open<CarPlayHostActivity>(intent).get()
        assertTrue(forwarder.isFinishing)
        return shadowOf(forwarder).nextStartedActivity.also {
            assertEquals(SameTaskCarPlayHostActivity::class.java.name, it.component?.className)
        }
    }

    @Test fun anIphonePluggedInCountsAsAConnectionAndSwitchesToUsb() {
        val before = CarPlayBackgroundSession.connectionStarts
        val screen = open<CarPlayHostActivity>(iphonePluggedIn()).get()
        assertEquals(before + 1, CarPlayBackgroundSession.connectionStarts)
        assertFalse(AirPlayPersistence.loadWirelessEnabled(app))
        // The rest of the start ran: the bootstrap shadow matched and the screen stayed open.
        assertFalse(screen.isFinishing)
    }

    @Test fun anOldPlugInFromRecentsForwardedToTheLauncherCardScreenIsNotCounted() {
        AirPlayPersistence.saveCarPlaySameTask(app, true)
        val before = CarPlayBackgroundSession.connectionStarts
        val forwarded = forwardedFrom(iphonePluggedIn(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        // A plain start of the CarPlay screen: the other declaration cannot tell an old plug-in from a new one.
        assertNull(forwarded.action)
        assertFalse(forwarded.hasExtra(UsbManager.EXTRA_DEVICE))
        open(forwarded, screen = SameTaskCarPlayHostActivity::class.java)
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun anOldPlugInForwardedToTheOpenScreenIsNotCounted() {
        AirPlayPersistence.saveCarPlaySameTask(app, true)
        // Wireless CarPlay runs in the launcher card; the driver taps the old CarPlay card in Recents.
        val open = open(Intent(app, SameTaskCarPlayHostActivity::class.java), screen = SameTaskCarPlayHostActivity::class.java)
        val before = CarPlayBackgroundSession.connectionStarts
        open.newIntent(forwardedFrom(iphonePluggedIn(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun aNewPlugInIsCountedOnceByTheScreenItIsForwardedTo() {
        AirPlayPersistence.saveCarPlaySameTask(app, true)
        val before = CarPlayBackgroundSession.connectionStarts
        val forwarded = forwardedFrom(iphonePluggedIn())
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertEquals(UsbManager.ACTION_USB_DEVICE_ATTACHED, forwarded.action)
        open(forwarded, screen = SameTaskCarPlayHostActivity::class.java)
        assertEquals(before + 1, CarPlayBackgroundSession.connectionStarts)
        assertFalse(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun aRecreatedScreenDoesNotCountTheOldPlugInAgain() {
        val before = CarPlayBackgroundSession.connectionStarts
        // As after a change of DiPlay's language or of the video output: the same intent, with saved state.
        open<CarPlayHostActivity>(iphonePluggedIn(), Bundle())
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun aStartFromRecentsDoesNotCountTheOldPlugInAgain() {
        val before = CarPlayBackgroundSession.connectionStarts
        open<CarPlayHostActivity>(iphonePluggedIn(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }

    @Test fun anotherUsbDeviceIsNotAConnection() {
        val before = CarPlayBackgroundSession.connectionStarts
        val stick = iphonePluggedIn()
        ReflectionHelpers.setField(stick.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE), "mVendorId", 0x0781)
        open<CarPlayHostActivity>(stick)
        assertEquals(before, CarPlayBackgroundSession.connectionStarts)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(app))
    }
}
