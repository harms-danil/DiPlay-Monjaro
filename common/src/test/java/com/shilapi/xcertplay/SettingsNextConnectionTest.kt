package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.KeyEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/**
 * A setting that needs a new session never drops a running one: it saves, its dialog says Save, and the
 * reconnect bar lets the driver choose when. Only the bar's own button reconnects.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en-w600dp-h700dp", manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsNextConnectionTest {
    private lateinit var screen: DiPlayActivity
    private lateinit var activity: ActivityController<DiPlayActivity>
    private lateinit var session: CarPlayController
    private var stops = 0

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        app.getSharedPreferences("diplay", 0).edit().clear().commit()
        app.getSharedPreferences("diplay", 0).edit().putBoolean("notification_asked", true).commit()
        PendingReconnect.clear()
        CarPlayBackgroundSession.clear()
        activity = Robolectric.buildActivity(DiPlayActivity::class.java)
        screen = activity.get()
        screen.setTheme(android.R.style.Theme_Material_NoActionBar)
        activity.setup().visible()
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.setField(screen, "page", "settings")
        AirPlayPersistence.saveWirelessEnabled(screen, false)
        session = mock(CarPlayController::class.java)
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { done ->
            stops++
            done()
        }
        CarPlayBackgroundSession.active = true
    }

    @After fun tearDown() {
        ShadowAlertDialog.getLatestAlertDialog()?.dismiss()
        CarPlayBackgroundSession.clear()
        PendingReconnect.clear()
        activity.pause().stop().destroy()
    }

    @Test fun frameRateSavesForTheNextConnection() {
        AirPlayPersistence.saveFps(screen, 60)
        val row = control("frameRateControl")
        pick(row, 0)
        assertEquals(30, AirPlayPersistence.loadFps(screen))
        assertWaitsForTheNextConnection()
    }

    @Test fun carPlaySizeSavesForTheNextConnection() {
        val before = AirPlayPersistence.loadWidthPhysicalMm(screen)
        val choices = carPlaySizeChoices(screen, before)
        val other = choices.indexOfFirst { !it.custom && it.widthMillimeters != before }
        pick(control("carPlaySizeControl"), other)
        assertEquals(choices[other].widthMillimeters, AirPlayPersistence.loadWidthPhysicalMm(screen))
        assertWaitsForTheNextConnection()
    }

    @Test fun blackCornersSaveForTheNextConnection() {
        pick(control("blackCornerControl"), CarPlayBlackCornerOverlay.RADII_DP.indexOf(CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP))
        assertEquals(CarPlayBlackCornerOverlay.LIKE_SYSTEM_DP, AirPlayPersistence.loadBlackCornerRadiusDp(screen))
        assertWaitsForTheNextConnection()
    }

    @Test fun resolutionSavesForTheNextConnection() {
        val parent = LinearLayout(screen)
        var saved = 100
        DiPlayActivity::class.java.declaredMethods.first { it.name == "resolutionSettingControl" }
            .apply { isAccessible = true }
            .invoke(screen, parent, R.string.resolution, R.string.custom_resolution_hint,
                CarPlayDisplayScale.MIN_PERCENT..CarPlayDisplayScale.MAX_PERCENT, 100,
                R.string.custom_resolution_summary, { saved }, true, { value: Int -> saved = value })
        parent.getChildAt(0).performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertSaveButton(dialog)
        views(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("80")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(80, saved)
        assertWaitsForTheNextConnection()
    }

    @Test fun mediaChannelSavesForTheNextConnection() {
        pick(control("mediaChannelControl"), 3)
        assertEquals(3, AirPlayPersistence.loadMediaAudioChannel(screen))
        assertWaitsForTheNextConnection()
    }

    @Test fun directVideoOutputSavesForTheNextConnection() {
        AirPlayPersistence.saveDirectVideoOutput(screen, false)
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.DISPLAY)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        views(screen.window.decorView).filterIsInstance<Switch>()
            .single { it.contentDescription == screen.getString(R.string.settings_direct_video_output) }.performClick()
        idle()
        assertTrue(AirPlayPersistence.loadDirectVideoOutput(screen))
        assertNull("No dialog for a switch", ShadowAlertDialog.getLatestAlertDialog())
        assertWaitsForTheNextConnection()
        val bar = views(screen.window.decorView).filterIsInstance<android.widget.TextView>()
            .single { it.text == screen.getString(R.string.settings_reconnect_pending) }
        assertTrue(generateSequence(bar as View) { it.parent as? View }.all { it.visibility == View.VISIBLE })
    }

    // A knob or a remote sends keys, which end with no lifted finger.
    @Test fun theMapBetweenTheDialsWaitsForTheNextConnectionWithKeysToo() {
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(screen, true)
            GeelyClusterMap.saveDialsOn(screen, true)
            val before = GeelyClusterMap.dialsWindow(screen)
            GeelyClusterMap.clusterStream = GeelyClusterMap.layout(screen).run { GeelyClusterMap.ClusterStream(width, height, dials = true) }
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.NAVIGATION)
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
            fun row(title: Int) = views(screen.window.decorView).filterIsInstance<TextView>()
                .single { it.text.toString() == screen.getString(title) }.parent.parent as ViewGroup
            fun slider(title: Int) = views(row(title)).filterIsInstance<SeekBar>().single()
            fun press(title: Int, key: Int) = assertTrue(slider(title).onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
            fun shown(title: Int) = (row(title).getChildAt(0) as ViewGroup).getChildAt(1).let { (it as TextView).text.toString() }
            fun pixels(value: Int) = screen.getString(R.string.settings_hud_window_pixels, value)
            val top = slider(R.string.settings_cluster_place_top)

            // The zoom cuts the picture this session already has: it is saved at once and nothing waits.
            press(R.string.settings_cluster_place_zoom, KeyEvent.KEYCODE_DPAD_LEFT)
            assertEquals(95, GeelyClusterMap.dialsZoom(screen))
            assertEquals(screen.getString(R.string.settings_hud_look_percent, 95), shown(R.string.settings_cluster_place_zoom))
            assertFalse(PendingReconnect.isPending(session))

            press(R.string.settings_cluster_place_top, KeyEvent.KEYCODE_DPAD_RIGHT)
            press(R.string.settings_cluster_place_top, KeyEvent.KEYCODE_DPAD_RIGHT)
            val lower = GeelyClusterMap.dialsWindow(screen)
            assertTrue("$lower", lower.y > before.y && lower.height < before.height)
            assertEquals("the bottom edge stays where it was", before.y + before.height, lower.y + lower.height)
            assertEquals(pixels(lower.y), shown(R.string.settings_cluster_place_top))
            assertEquals("the height beside it says what was saved", pixels(lower.height), shown(R.string.settings_cluster_place_height))
            press(R.string.settings_cluster_place_height, KeyEvent.KEYCODE_DPAD_LEFT)
            assertTrue("lower is lower", GeelyClusterMap.dialsWindow(screen).height < lower.height)
            assertSame("the remote stays on its slider", top, slider(R.string.settings_cluster_place_top))
            assertWaitsForTheNextConnection()

            views(screen.window.decorView).filterIsInstance<Button>()
                .single { it.text.toString() == screen.getString(R.string.settings_cluster_place_reset) }.performClick()
            assertEquals(before, GeelyClusterMap.dialsWindow(screen))
            assertEquals("the zoom goes back with the place", 100, GeelyClusterMap.dialsZoom(screen))
            assertFalse("the picture fits again", PendingReconnect.isPending(session))
            // The choice itself as well.
            fun place() = views(screen.window.decorView).filterIsInstance<Button>()
                .single { it.text.startsWith("${screen.getString(R.string.settings_cluster_place)} · ") }
            pick(place(), 0)
            assertWaitsForTheNextConnection()
            pick(place(), 1)
            assertFalse("between the dials again", PendingReconnect.isPending(session))
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
            GeelyClusterMap.clusterStream = null
            GeelyClusterMap.resetDialsWindow(screen)
            GeelyClusterMap.saveDialsOn(screen, false)
        }
    }

    // The window starts from what is saved, a slider reaches the glass and the picture of it at once, and only a full map
    // of another size than the stream's waits, once the finger is off it.
    @Test fun theHudWindowStartsFromTheSavedMapAndOnlyAnotherShapeWaits() {
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(screen, true)
            GeelyClusterMap.saveHudMode(screen, true)
            val full = HudRect(200, 762, 240, 120)
            GeelyClusterMap.saveHudLook(screen, HudLook.FULL)
            GeelyClusterMap.saveHudRect(screen, full)
            GeelyClusterMap.hudStreamWindow = full.width to full.height
            GeelyClusterMap.saveHudLook(screen, HudLook.ROUTE)
            val narrow = GeelyClusterMap.hudRect(screen)
            GeelyClusterMap.saveHudZoom(screen, 150)
            GeelyClusterMap.saveHudCut(screen, 40)
            GeelyClusterMap.saveHudGrid(screen, false)
            screen.hudCamera = { app, show -> fakeHudCamera(app, show) }
            ReflectionHelpers.callInstanceMethod<Unit>(screen, "openHudWindowEditor")
            idle()
            fun inWindow() = views(ShadowDialog.getLatestDialog().window!!.decorView)
            fun preview() = inWindow().filterIsInstance<HudPreview>().single()
            preview().run {
                assertEquals(listOf(narrow, full), listOf(map, this.full))
                assertEquals(listOf(150, 40), listOf(zoom, cut))
                assertEquals("where the stream has the car", 36 to 50, car)
                assertFalse(grid)
            }
            fun slider(title: Int) = views(inWindow().filterIsInstance<TextView>().single { it.text.toString() == screen.getString(title) }
                .parent.parent as ViewGroup).filterIsInstance<SeekBar>().single()
            fun press(title: Int, key: Int) = assertTrue(slider(title).onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
            press(R.string.settings_hud_look_zoom, KeyEvent.KEYCODE_DPAD_RIGHT)
            val zoom = GeelyClusterMap.hudZoom(screen)
            assertTrue("$zoom", zoom > 150)
            press(R.string.settings_hud_look_cut, KeyEvent.KEYCODE_DPAD_LEFT)
            val cut = GeelyClusterMap.hudCut(screen)
            assertTrue("$cut", cut < 40)
            assertEquals(listOf(zoom, cut), preview().run { listOf(this.zoom, this.cut) })
            // A darkened look shows a part of the full map's picture: no size of its own waits.
            preview().onDrag(narrow.copy(width = 200))
            preview().onDrop()
            assertFalse(PendingReconnect.isPending(session))

            fun tap(button: Int) {
                inWindow().filterIsInstance<TextView>().single { it.text.toString() == screen.getString(button) }.performClick()
                idle()
            }
            tap(R.string.settings_hud_look_full)
            assertEquals(full, preview().map)
            preview().onDrag(full.copy(width = 304))
            assertFalse("the finger is still on it", PendingReconnect.isPending(session))
            preview().onDrop()
            assertWaitsForTheNextConnection()
            preview().onDrag(full.copy(x = 304))
            preview().onDrop()
            assertFalse("only moved", PendingReconnect.isPending(session))
            // The finger alone moves and sizes the map (2027-01-02): the line under the glass says where it is.
            assertTrue(inWindow().filterIsInstance<SeekBar>().none())
            assertEquals(1, inWindow().filterIsInstance<TextView>().count {
                it.text.toString() == screen.getString(R.string.settings_hud_window_place, 304, full.y, full.width, full.height)
            })
            // The reset as well.
            tap(R.string.settings_hud_window_reset)
            assertWaitsForTheNextConnection()
        } finally {
            ShadowDialog.getLatestDialog()?.dismiss()
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
            GeelyClusterMap.hudStreamWindow = null
        }
    }

    private fun control(name: String): Button {
        val parent = LinearLayout(screen)
        DiPlayActivity::class.java.getDeclaredMethod(name, LinearLayout::class.java)
            .apply { isAccessible = true }.invoke(screen, parent)
        return views(parent).filterIsInstance<Button>().first()
    }

    /** Opens the row's dialog, checks that it says Save while CarPlay runs, picks [index] and saves. */
    private fun pick(row: Button, index: Int) {
        row.performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertSaveButton(dialog)
        shadowOf(dialog).clickOnItem(index)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
    }

    private fun assertSaveButton(dialog: AlertDialog) {
        assertEquals(screen.getString(R.string.save), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
    }

    private fun assertWaitsForTheNextConnection() {
        assertEquals("A setting never drops the session by itself", 0, stops)
        assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        assertNull(shadowOf(screen).nextStartedActivity)
        assertTrue(PendingReconnect.isPending(session))
        assertFalse(screen.isFinishing)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
