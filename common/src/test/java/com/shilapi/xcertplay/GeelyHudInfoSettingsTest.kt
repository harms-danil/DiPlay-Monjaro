package com.shilapi.xcertplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The temperature and the range on the HUD each have a switch in Settings, Navigation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1173dp-h437dp-land")
class GeelyHudInfoSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun bothShowUntilSwitchedOffOneByOne() {
        assertTrue(GeelyHudInfo.showsTemperature(context) && GeelyHudInfo.showsRange(context))
        GeelyHudInfo.setShowsTemperature(context, false)
        assertFalse(GeelyHudInfo.showsTemperature(context))
        assertTrue(GeelyHudInfo.showsRange(context))
        GeelyHudInfo.setShowsRange(context, false)
        assertFalse(GeelyHudInfo.showsRange(context))
    }

    // Whoever hid the readout over ADB sees both switches off, and turning one on brings back only that one.
    @Test fun hiddenOverAdbReadsAsBothOff() {
        context.getSharedPreferences("geely_hud_info", 0).edit().putBoolean("on", false).commit()
        assertFalse(GeelyHudInfo.showsTemperature(context) || GeelyHudInfo.showsRange(context))
        GeelyHudInfo.setShowsRange(context, true)
        assertTrue(GeelyHudInfo.showsRange(context))
        assertFalse(GeelyHudInfo.showsTemperature(context))
    }

    @Test fun theBroadcastHidesBothAndBringsBackWhatSettingsShow() {
        GeelyHudInfo.attach(context)
        GeelyHudInfo.setShowsTemperature(context, false)
        broadcast(false)
        assertFalse(GeelyHudInfo.showsTemperature(context) || GeelyHudInfo.showsRange(context))
        broadcast(true)
        assertFalse("switched off in Settings", GeelyHudInfo.showsTemperature(context))
        assertTrue(GeelyHudInfo.showsRange(context))
        GeelyHudInfo.setShowsRange(context, false)
        broadcast(true)
        assertTrue("both were off", GeelyHudInfo.showsTemperature(context) && GeelyHudInfo.showsRange(context))
    }

    private fun broadcast(on: Boolean) = ReflectionHelpers.callInstanceMethod<Unit>(GeelyHudInfo, "configure",
        ReflectionHelpers.ClassParameter(Intent::class.java, Intent(GeelyHudInfo.ACTION).putExtra("on", on)))

    @Test fun navigationHasTheTwoSwitchesOnlyWhereTheHudReadoutRuns() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).setup().get()
        val temperature = activity.getString(R.string.settings_hud_info_temperature)
        val range = activity.getString(R.string.settings_hud_info_range)
        openNavigation(activity)
        assertEquals(0, switches(activity, temperature).size)

        activity.hudInfoAvailable = { true }
        openNavigation(activity)
        switches(activity, temperature).single().performClick()
        assertFalse(GeelyHudInfo.showsTemperature(context))
        assertTrue(GeelyHudInfo.showsRange(context))
        openNavigation(activity)
        assertFalse(switches(activity, temperature).single().isChecked)
        assertTrue(switches(activity, range).single().isChecked)
    }

    private fun openNavigation(activity: DiPlayActivity) {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.NAVIGATION)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
    }

    private fun switches(activity: DiPlayActivity, title: String) =
        all(activity.window.decorView).filterIsInstance<Switch>().filter { it.contentDescription == title }.toList()

    private fun all(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(all(view.getChildAt(i)))
    }
}
