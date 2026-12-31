package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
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
