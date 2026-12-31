package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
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

    // Moved in the HUD window in Settings (2026-12-31 request): what stands on the glass goes along.
    @Test fun theOpenReadoutFollowsItsNewPlace() {
        assertEquals(GeelyHudInfo.DEFAULT, GeelyHudInfo.rect(context))
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))
        val open = View(context)
        val updated = mutableListOf<WindowManager.LayoutParams>()
        val manager = mock(WindowManager::class.java)
        `when`(manager.updateViewLayout(any(), any())).then { call -> updated += call.getArgument<WindowManager.LayoutParams>(1); null }
        val view = ReflectionHelpers.callConstructor(Class.forName("${GeelyHudInfo::class.java.name}\$HudInfoView"),
            ReflectionHelpers.ClassParameter(Context::class.java, open.context), ReflectionHelpers.ClassParameter(List::class.java, lines))
        try {
            assertNull(GeelyHudInfo.shownLines)
            ReflectionHelpers.setField(GeelyHudInfo, "view", view)
            ReflectionHelpers.setField(GeelyHudInfo, "window", manager)
            assertEquals(lines, GeelyHudInfo.shownLines)
            val place = HudRect(352, 780, 260, 78)
            GeelyHudInfo.saveRect(context, place)
            assertEquals(place, GeelyHudInfo.rect(context))
            assertEquals(place, updated.single().run { HudRect(x, y, width, height) })
            GeelyHudInfo.resetRect(context)
            assertEquals(GeelyHudInfo.DEFAULT, GeelyHudInfo.rect(context))
            assertEquals(GeelyHudInfo.DEFAULT, updated.last().run { HudRect(x, y, width, height) })
            assertEquals("a later default reaches it", emptySet<String>(),
                context.getSharedPreferences("geely_hud_info", 0).all.keys intersect setOf("x", "y", "w", "h"))
        } finally {
            ReflectionHelpers.setField(GeelyHudInfo, "view", null)
            ReflectionHelpers.setField(GeelyHudInfo, "window", null)
        }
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

    // The readout is on the glass in every session, and the HUD map is off by default.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun itsPlaceIsSetWithoutTheHudMap() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).setup().get()
        activity.hudInfoAvailable = { true }
        activity.hudCamera = { app, show -> fakeHudCamera(app, show) }
        val map = GeelyClusterMap.saveHudRect(context, HudRect(400, 760, 304, 120))
        openNavigation(activity)
        fun row() = all(activity.window.decorView).filterIsInstance<Button>()
            .singleOrNull { it.text.toString() == activity.getString(R.string.settings_hud_info_place) }
        row()!!.performClick()
        val window = ShadowDialog.getLatestDialog()
        try {
            fun views() = all(window.window!!.decorView)
            assertEquals(listOf(R.string.settings_hud_window_grid, R.string.settings_hud_info_place_reset, R.string.done).map(activity::getString),
                views().filterIsInstance<Button>().map { it.text.toString() }.toList())
            assertEquals("no map, no sliders", 0, views().filterIsInstance<SeekBar>().count())
            assertTrue(views().filterIsInstance<TextView>().any { it.text.startsWith(activity.getString(R.string.settings_hud_window_drag_info)) &&
                it.text.endsWith(activity.getString(R.string.settings_hud_window_no_info)) })
            fun preview() = views().filterIsInstance<HudPreview>().single()
            preview().onInfoDrag(HudRect(352, 780, 260, 78))
            assertEquals(HudRect(352, 780, 260, 78), GeelyHudInfo.rect(context))
            views().filterIsInstance<Button>().single { it.text == activity.getString(R.string.settings_hud_info_place_reset) }.performClick()
            assertEquals(GeelyHudInfo.DEFAULT, GeelyHudInfo.rect(context))
            assertEquals(GeelyHudInfo.DEFAULT, preview().infoRect)
            assertEquals("the map's window is another matter", map, GeelyClusterMap.hudRect(context))
        } finally {
            window.dismiss()
            context.getSharedPreferences("geely_cluster_map", 0).edit().clear().commit()
        }
        // With nothing on the glass there is nothing to place.
        switches(activity, activity.getString(R.string.settings_hud_info_temperature)).single().performClick()
        assertTrue(row() != null)
        switches(activity, activity.getString(R.string.settings_hud_info_range)).single().performClick()
        assertNull(row())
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
