package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.os.Looper
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * exp hotspot_root_read: a wireless connection waits for the read. An iPhone plugged in meanwhile opens the host
 * at once and stores its session only after the permissions; the wireless connection must not replace it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1000dp-h700dp-land", shadows = [CarHotspotOffConnectTest.HotspotState::class])
class CarHotspotRootConnectTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var home: DiPlayActivity? = null

    @Before fun setUp() {
        clearSettings()
        CarHotspotOffConnectTest.HotspotState.on = true
        CarHotspotRootSync.resetForTest()
        // A session another test left would make the waiting connection step back.
        CarPlayBackgroundSession.resetForTest()
        AirPlayPersistence.saveWirelessEnabled(context, false)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveManualHotspotSsid(context, "Car 5G")
        AirPlayPersistence.saveManualHotspotPassphrase(context, "12345678")
        DiPlayPreferences.savePhone(context, "00:11:22:33:44:55", "iPhone")
        CarHotspotRootSync.setEnabled(context, true)
    }

    @After fun tearDown() {
        home?.let { runCatching { it.finish() } }
        CarHotspotRootSync.resetForTest()
        CarHotspotOffConnectTest.HotspotState.on = false
        clearSettings()
    }

    private fun clearSettings() {
        for (name in listOf("diplay", "xcertplay_airplay", "diplay_car_hotspot", "diplay_hotspot_root_read")) {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }

    /** Connects over Wi-Fi while a read runs, lets [meanwhile] happen, ends the read and waits for the outcome. */
    private fun connectDuringARead(meanwhile: () -> Unit): DiPlayActivity {
        // Reserved before DiPlay opens, so its own launch read does not start: this one stands for it.
        val claim = assertNotNullAndGet(CarHotspotRootSync.claimLaunchRead(context))
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "home")).setup().get().also { home = it }
        // Robolectric has no MFi setup; a real head unit gets this far.
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "connect", ReflectionHelpers.ClassParameter.from(Boolean::class.java, true))
        assertTrue(ReflectionHelpers.getField(screen, "hotspotRootConnectPending"))
        meanwhile()
        CarHotspotRootSync.release(claim)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (ReflectionHelpers.getField<Boolean>(screen, "hotspotRootConnectPending") && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertFalse("the read never ended", ReflectionHelpers.getField(screen, "hotspotRootConnectPending"))
        shadowOf(Looper.getMainLooper()).idle()
        return screen
    }

    private fun <T> assertNotNullAndGet(value: T?): T { assertNotNull(value); return value!! }

    @Test fun withoutAnotherConnectionTheWirelessOneGoesAhead() {
        val screen = connectDuringARead {}
        assertNotNull(shadowOf(screen).nextStartedActivity)
        assertTrue(AirPlayPersistence.loadWirelessEnabled(context))
    }

    @Test fun anIphonePluggedInDuringTheReadKeepsItsUsbSession() {
        val screen = connectDuringARead {
            // What the host does at once for an iPhone plugged in, long before it stores its session.
            CarPlayBackgroundSession.connectionStarted()
            assertFalse(CarPlayBackgroundSession.hasSession())
        }
        assertNull(shadowOf(screen).nextStartedActivity)
        assertEquals(false, AirPlayPersistence.loadWirelessEnabled(context))
    }
}
