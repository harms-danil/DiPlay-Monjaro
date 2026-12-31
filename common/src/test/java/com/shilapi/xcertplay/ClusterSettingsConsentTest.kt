package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Assert.*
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], qualifiers = "en-w600dp-h700dp", manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class ClusterSettingsConsentTest {
    private lateinit var screen: DiPlayActivity
    private lateinit var activity: ActivityController<DiPlayActivity>
    private lateinit var session: CarPlayController
    private val routeOwner = Any()
    private val events = mutableListOf<String>()

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        app.getSharedPreferences("diplay", 0).edit().clear().commit()
        // These existing sessions have already answered the optional notification prompt.
        app.getSharedPreferences("diplay", 0).edit().putBoolean("notification_asked", true).commit()
        PendingReconnect.clear()
        CarPlayBackgroundSession.clear()
        SessionLogLines.sink = null
        activity = Robolectric.buildActivity(DiPlayActivity::class.java)
        screen = activity.get()
        screen.setTheme(android.R.style.Theme_Material_NoActionBar)
        activity.setup().visible()
        ReflectionHelpers.setField(screen, "setupError", null)
        ReflectionHelpers.setField(screen, "page", "settings")
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.NAVIGATION)
        AirPlayPersistence.saveWirelessEnabled(screen, false)
        session = mock(CarPlayController::class.java)
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480,
            routeOwner, CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { done ->
            events += "stop-session"
            CarPlayBackgroundSession.clear(session)
            done()
        }
        CarPlayBackgroundSession.active = true
        render()
    }

    @After fun tearDown() {
        ShadowAlertDialog.getLatestAlertDialog()?.dismiss()
        CarPlayBackgroundSession.clear()
        PendingReconnect.clear()
        activity.pause().stop().destroy()
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        app.getSharedPreferences("diplay", 0).edit().clear().commit()
    }

    // No question and no restart: on needs the iPhone to learn of the second display, so it waits for the bar.
    @Test fun turningTheMapOnDuringASessionShowsTheReconnectBarInsteadOfReconnecting() {
        AirPlayPersistence.saveClusterMapEnabled(screen, false)
        render()
        setting(R.string.carplay_map_on_instrument_cluster).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("No consent dialog", ShadowAlertDialog.getLatestAlertDialog())
        assertTrue(AirPlayPersistence.loadClusterMapEnabled(screen))
        assertSessionKept()
        assertTrue(PendingReconnect.isPending(session))
        assertReconnectBarShown()
        assertLogged("Setting cluster_map: off → on")
    }

    // On a Geely head unit off closes the map window at once: nothing to wait for, so no bar either.
    @Test fun turningTheMapOffOnAGeelyHeadUnitAppliesAtOnce() {
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        try {
            AirPlayPersistence.saveClusterMapEnabled(screen, true)
            render()
            setting(R.string.carplay_map_on_instrument_cluster).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertNull("No consent dialog", ShadowAlertDialog.getLatestAlertDialog())
            assertFalse(AirPlayPersistence.loadClusterMapEnabled(screen))
            assertFalse(setting(R.string.carplay_map_on_instrument_cluster).isChecked)
            assertSessionKept()
            assertFalse(PendingReconnect.isPending(session))
            assertLogged("Setting cluster_map: on → off")
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
        }
    }

    // The map moves at once, but until a reconnect the iPhone's picture on the cluster is still the HUD's.
    // The tile on Overview is there only beside the side menu.
    @Test @Config(sdk = [28], qualifiers = "en-w1173dp-h437dp-land")
    fun theHudMapSwitchedOffWaitsForTheBarUntilItIsOnAgain() {
        val map = GeelyClusterMap::class.java
        val flags = listOf("available", "connected", "mapEnabled", "activeHud")
        flags.forEach { ReflectionHelpers.setStaticField(map, it, true) }
        GeelyClusterMap.hudStreamWindow = GeelyClusterMap.HUD_DEFAULT.run { width to height }
        try {
            AirPlayPersistence.saveClusterMapEnabled(screen, true)
            GeelyClusterMap.saveHudOpen(screen, GeelyClusterMap.HudOpen.BUTTON)
            fun assertBar(shown: Boolean) {
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(shown, PendingReconnect.isPending(session))
                if (shown) assertReconnectBarShown()
            }
            for (open in listOf(GeelyClusterMap.HudOpen.OFF, GeelyClusterMap.HudOpen.ROUTE)) {
                render()
                views(screen.window.decorView).filterIsInstance<Button>()
                    .single { it.text.startsWith("${screen.getString(R.string.settings_hud_map_open)} · ") }.performClick()
                ShadowAlertDialog.getLatestAlertDialog().let {
                    shadowOf(it).clickOnItem(open.ordinal)
                    it.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                }
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(open, GeelyClusterMap.hudOpen(screen))
                assertBar(open == GeelyClusterMap.HudOpen.OFF)
            }
            ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.OVERVIEW)
            render()
            for (on in listOf(false, true)) {
                setting(R.string.overview_tile_hud).performClick()
                assertEquals(on, GeelyClusterMap.hudMode(screen))
                assertBar(!on)
            }
            assertSessionKept()
        } finally {
            flags.forEach { ReflectionHelpers.setStaticField(map, it, if (it == "available") null else false) }
            GeelyClusterMap.hudStreamWindow = null
            GeelyClusterMap.saveHudOpen(screen, GeelyClusterMap.HudOpen.OFF)
        }
    }

    // Another cluster keeps its presentation until the host resumes: off waits for the bar there.
    @Test fun turningTheMapOffElsewhereShowsTheReconnectBar() {
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", false)
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "checkedAt", android.os.SystemClock.elapsedRealtime())
        try {
            AirPlayPersistence.saveClusterMapEnabled(screen, true)
            render()
            setting(R.string.carplay_map_on_instrument_cluster).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertNull("No consent dialog", ShadowAlertDialog.getLatestAlertDialog())
            assertFalse(AirPlayPersistence.loadClusterMapEnabled(screen))
            assertSessionKept()
            assertTrue(PendingReconnect.isPending(session))
            assertReconnectBarShown()
        } finally {
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
        }
    }

    @Test fun theBarsOwnButtonIsTheOnlyReconnect() {
        AirPlayPersistence.saveClusterMapEnabled(screen, false)
        render()
        setting(R.string.carplay_map_on_instrument_cluster).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertSessionKept()

        views(screen.window.decorView).filterIsInstance<Button>()
            .single { it.text == screen.getString(R.string.settings_reconnect_now) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("stop-session"), events)
        assertEquals(CarPlayHostActivity::class.java.name,
            shadowOf(screen).nextStartedActivity?.component?.className)
    }

    private fun assertSessionKept() {
        assertTrue(events.isEmpty())
        assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        assertTrue(CarPlayBackgroundSession.active)
        assertNull(shadowOf(screen).nextStartedActivity)
    }

    private fun assertReconnectBarShown() {
        // The bar is the row with the "Reconnect now" button; Location's note shares its text.
        val button = views(screen.window.decorView).filterIsInstance<Button>()
            .single { it.text == screen.getString(R.string.settings_reconnect_now) }
        val bar = button.parent as ViewGroup
        assertTrue(generateSequence(bar as View) { it.parent as? View }.all { it.visibility == View.VISIBLE })
        val label = views(bar).filterIsInstance<TextView>().first { it !is Button }
        assertEquals(screen.getString(R.string.settings_reconnect_pending), label.text.toString())
        assertEquals("Applies at the next connection.", label.text.toString())
    }

    private fun assertLogged(line: String) {
        SessionLogLines.awaitIdle()
        val log = java.io.File(screen.filesDir, "logs/diplay.log").readText()
        assertTrue(log, log.contains(line))
    }

    private fun render() = ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")

    private fun setting(title: Int) = views(screen.window.decorView).filterIsInstance<Switch>()
        .single { it.contentDescription == screen.getString(title) }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
