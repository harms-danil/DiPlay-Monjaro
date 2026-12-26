package com.shilapi.xcertplay

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.CarHotspotBand
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class HotspotBandBarTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @Before fun wirelessThroughTheCarHotspot() {
        AirPlayPersistence.saveWirelessEnabled(application, true)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.MANUAL)
    }

    @Test fun aHotspotOn24GHzIsToldOnHomeAndInSettingsUntilItIsOn5GHz() = withActivity { activity ->
        assertEquals("nothing is known before a session", null, bar(activity))
        CarHotspotBand.record(application, 2412)
        refresh(activity)
        assertTrue(texts(activity).contains(activity.getString(R.string.hotspot_band_title)))
        show(activity, "settings")
        assertTrue(bar(activity) != null)

        CarHotspotBand.record(application, 5180)
        refresh(activity)
        assertEquals(null, bar(activity))
    }

    // A render ends a wheel key's learning and loses the focus: only the bar may change.
    @Test fun theWarningLeavesTheRestOfThePageAlone() = withActivity { activity ->
        show(activity, "settings")
        val page = descendants(activity.window.decorView).toList()
        CarHotspotBand.record(application, 2412)
        refresh(activity)
        assertTrue(bar(activity) != null)
        val now = descendants(activity.window.decorView).toList()
        assertTrue("no other view was rebuilt", now.containsAll(page))
    }

    @Test fun hiddenItStaysAwayUntilASessionOn5GHz() = withActivity { activity ->
        CarHotspotBand.record(application, 2412)
        refresh(activity)
        descendants(bar(activity)!!).filterIsInstance<TextView>()
            .single { it.text.toString() == activity.getString(R.string.update_bar_hide) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, bar(activity))
        CarHotspotBand.record(application, 2437)
        refresh(activity)
        assertEquals(null, bar(activity))

        CarHotspotBand.record(application, 5180)
        CarHotspotBand.record(application, 2412)
        refresh(activity)
        assertTrue("a new return to 2.4 GHz is told again", bar(activity) != null)
    }

    @Test fun anotherKindOfConnectionIsNotWarned() = withActivity { activity ->
        CarHotspotBand.record(application, 2412)
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.WIFI_P2P)
        refresh(activity)
        assertEquals(null, bar(activity))
        AirPlayPersistence.saveWirelessHotspotMode(application, WirelessHotspotMode.MANUAL)
        AirPlayPersistence.saveWirelessEnabled(application, false)
        refresh(activity)
        assertEquals(null, bar(activity))
    }

    @Test fun aFrequencyOutsideTheKnownBandsChangesNothing() {
        CarHotspotBand.record(application, 0)
        assertFalse(CarHotspotBand.warn(application))
        CarHotspotBand.record(application, 2412)
        CarHotspotBand.record(application, 0)
        assertTrue(CarHotspotBand.warn(application))
    }

    private fun withActivity(check: (DiPlayActivity) -> Unit) {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        show(controller.get(), "home")
        check(controller.get())
        controller.pause().stop().destroy()
    }

    private fun show(activity: DiPlayActivity, page: String) {
        ReflectionHelpers.setField(activity, "page", page)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun refresh(activity: DiPlayActivity) {
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "refreshHotspotBandBar")
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun bar(activity: DiPlayActivity) =
        descendants(activity.window.decorView).singleOrNull { it.tag == "hotspot_band_bar" }

    private fun texts(activity: DiPlayActivity) =
        descendants(bar(activity)!!).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
