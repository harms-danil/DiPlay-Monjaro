package com.shilapi.xcertplay

import android.content.Context
import android.widget.TextView
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import android.view.View
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import java.lang.reflect.InvocationTargetException

/**
 * A fresh install is wireless with the car hotspot mode and no hotspot name. DiPlay's own Connect button sends the
 * driver to connection setup, but the CarPlay screen also opens directly (Picture adjustments, the map card,
 * `am start`): there it must say what to fill in instead of crashing on the missing name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en", manifest = Config.NONE, shadows = [HostMissingHotspotDetailsTest.Bootstrap::class])
class HostMissingHotspotDetailsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var host: ActivityController<CarPlayHostActivity>? = null

    @Before fun setUp() {
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit().clear().commit()
        CarPlayBackgroundSession.clear()
    }

    @After fun tearDown() {
        host?.pause()?.stop()?.destroy()
        CarPlayBackgroundSession.clear()
    }

    @Test fun freshInstallAsksForTheCarHotspotInsteadOfCrashing() {
        // Nothing saved: wireless and the car hotspot mode are the defaults.
        val activity = startCarPlay()
        assertNull(field(activity, "controller"))
        assertEquals(app.getString(R.string.save_the_name_and_password_from_the_car_s_hotspot_settings),
            (field(activity, "stageStatusView") as TextView).text.toString())
    }

    @Test fun existingWifiWithoutItsNameAsksForConnectionSetup() {
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.EXISTING_WIFI)
        val activity = startCarPlay()
        assertNull(field(activity, "controller"))
        assertEquals(app.getString(R.string.save_your_hotspot_details_in_connection_setup_first),
            (field(activity, "stageStatusView") as TextView).text.toString())
    }

    @Test fun usableDetailsWiredAndWifiDirectAreNotHeldBack() {
        AirPlayPersistence.saveManualHotspotSsid(app, "Monjaro")
        AirPlayPersistence.saveManualHotspotPassphrase(app, "12345678")
        assertNull(missingStage())
        AirPlayPersistence.saveManualHotspotSsid(app, "")
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.WIFI_P2P)
        assertNull(missingStage())
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveWirelessEnabled(app, false)
        assertNull(missingStage())
    }

    @Test @Config(shadows = [CarHotspotOffConnectTest.HotspotState::class])
    fun comingBackFromTheHotspotSettingsRestartsOnce() {
        CarHotspotOffConnectTest.HotspotState.on = false
        val activity = startCarPlay()
        ReflectionHelpers.setField(activity, "activeDisplaySize", displaySize())
        ReflectionHelpers.setField(CarPlayBackgroundSession, "owner", activity)
        ReflectionHelpers.callInstanceMethod<(CarPlayStatus) -> Unit>(activity, "createStatusReporter",
            ClassParameter.from(Int::class.javaPrimitiveType, field(activity, "restartGeneration")))(CarPlayStatus.Failed("off",
            startupFailure = WirelessStartupFailure.HOTSPOT_CONFIGURATION, knownCause = ConnectionFailureCause.CAR_HOTSPOT_OFF))
        val actions = field(activity, "hotspotActions") as View
        assertEquals(View.VISIBLE, actions.visibility)
        val before = field(activity, "restartGeneration") as Int
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "leaveForHotspotScreen",
            ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        host!!.pause()
        CarHotspotOffConnectTest.HotspotState.on = true
        host!!.resume()
        assertEquals(before + 1, field(activity, "restartGeneration"))
        assertEquals(View.GONE, actions.visibility)
        host!!.pause().resume()
        assertEquals(before + 1, field(activity, "restartGeneration"))
    }

    private fun missingStage(): Any? {
        host?.pause()?.stop()?.destroy()
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).setup().also { host = it }.get()
        return CarPlayHostActivity::class.java.getDeclaredMethod("missingWirelessNetworkStage")
            .apply { isAccessible = true }.invoke(activity)
    }

    private fun startCarPlay(): CarPlayHostActivity {
        val controller = Robolectric.buildActivity(CarPlayHostActivity::class.java).setup().also { host = it }
        val activity = controller.get()
        val size = displaySize()
        val sizeClass = size.javaClass
        try {
            CarPlayHostActivity::class.java.getDeclaredMethod("startCarPlay", sizeClass)
                .apply { isAccessible = true }.invoke(activity, size)
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
        return activity
    }

    private fun displaySize(): Any = Class.forName("com.shilapi.xcertplay.CarPlayHostActivity\$DisplaySize")
        .getDeclaredConstructor(Int::class.java, Int::class.java).apply { isAccessible = true }.newInstance(1920, 720)

    private fun field(activity: CarPlayHostActivity, name: String): Any? =
        CarPlayHostActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity)

    /** The CarPlay screen must start without the private MFi identity used by real cars. */
    @Implements(DiPlayBootstrap::class, isInAndroidSdk = false)
    internal class Bootstrap {
        @Implementation fun ensure(context: Context, mfiTarget: MfiTarget) = Unit

        @Implementation fun deviceId(identity: AirPlayIdentity): String = "02:00:00:00:00:01"
    }
}
