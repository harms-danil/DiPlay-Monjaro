package com.shilapi.xcertplay

import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/** The map key takes an open HUD map to the whole cluster and back (2026-12-23 request). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GeelyHudMapKeyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sent get() = shadowOf(app).broadcastIntents.mapNotNull { it.action }.filter { it.startsWith("hud.AAMAP") }

    @Before fun setUp() {
        // Display 2 is the canvas of the cluster and the HUD.
        ShadowDisplayManager.addDisplay("w1920dp-h1080dp-mdpi")
        ShadowDisplayManager.addDisplay("w1920dp-h1080dp-mdpi")
        app.getSharedPreferences("geely_cluster_map", 0).edit().clear().commit()
        GeelyClusterMap.saveHudOpen(app, GeelyClusterMap.HudOpen.ALWAYS)
        GeelyClusterMap.saveHudKeyMoves(app, true)
        // A new connection reads it again; without a car the default is off.
        AirPlayPersistence.saveClusterMapEnabled(app, true)
        set("context", app)
        set("mapEnabled", true)
        set("connected", true)
        set("activeHud", true)
        set("movedAt", 0L)
        set("ownSwitchOff", false)
        set("hudRouteSeen", false)
        idle()
    }

    @After fun tearDown() {
        GeelyClusterMap.addWindow = { manager, view, params -> manager.addView(view, params) }
        ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "hideRequested")
        idle()
        set("connected", false)
        set("mapEnabled", false)
        set("activeHud", false)
        set("movedToCluster", false)
        set("context", null)
    }

    @Test fun eachPressMovesTheMapAndMconfigHearsBothEnds() {
        press()
        assertEquals("on the HUD first", GeelyClusterMap.hudRect(app).width, width())
        press()
        assertEquals("the whole cluster", 1920, width())
        press()
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertEquals(listOf(GeelyClusterMap.ACTION_HUD_SHOWN, GeelyClusterMap.ACTION_HUD_END, GeelyClusterMap.ACTION_SHOWN,
            GeelyClusterMap.ACTION_END, GeelyClusterMap.ACTION_HUD_SHOWN), sent)
    }

    @Test fun withoutTheChoiceThePressClosesAsBefore() {
        GeelyClusterMap.saveHudKeyMoves(app, false)
        press()
        press()
        assertNull(width())
        assertEquals(listOf(GeelyClusterMap.ACTION_HUD_SHOWN, GeelyClusterMap.ACTION_HUD_END), sent)
        assertFalse("the cluster stays the car's", held())
    }

    // MConfig+ sends SHOW and HIDE by turns; whichever comes, an open map moves on.
    @Test fun bothOfMconfigsBroadcastsMoveAnOpenMap() {
        press(GeelyClusterMap.ACTION_SHOW)
        assertFalse(held())
        press(GeelyClusterMap.ACTION_HIDE)
        assertEquals(1920, width())
        assertTrue("DiPlay holds the cluster", held())
        press(GeelyClusterMap.ACTION_HIDE)
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertFalse("and gives it back", held())
        press(GeelyClusterMap.ACTION_SHOW)
        assertEquals(1920, width())
    }

    @Test fun aClusterWindowThatFailsLeavesTheMapOnTheHud() {
        press()
        GeelyClusterMap.addWindow = { manager, view, params ->
            check(params.width != 1920) { "no cluster window" }
            manager.addView(view, params)
        }
        press()
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertEquals("MConfig+ hears of no cluster map", listOf(GeelyClusterMap.ACTION_HUD_SHOWN, GeelyClusterMap.ACTION_HUD_END,
            GeelyClusterMap.ACTION_HUD_SHOWN), sent)
        assertFalse(held())
        assertTrue(get("activeHud"))
        assertFalse(get("movedToCluster"))
    }

    // The map setting, "By button" for a map the route opened, and the key's choice changed while it is on the cluster.
    @Test fun settingsChangedMeanwhileLeaveNoClusterBehind() {
        press()
        press()
        GeelyClusterMap.saveHudKeyMoves(app, false)
        press()
        assertEquals("back to the HUD, not lost", GeelyClusterMap.hudRect(app).width, width())
        GeelyClusterMap.saveHudKeyMoves(app, true)
        press()
        set("hudAutoOpened", true)
        GeelyClusterMap.saveHudOpen(app, GeelyClusterMap.HudOpen.BUTTON)
        idle()
        assertNull(width())
        assertFalse(held())
        press()
        press()
        assertEquals(1920, width())
        GeelyClusterMap.closeForSettingOff()
        idle()
        assertNull(width())
        assertFalse(held())
        assertTrue(get("activeHud"))
    }

    // The setting may still read map mode right after DiPlay gave the cluster back: that is no other app's hold.
    @Test fun aQuickReturnToTheClusterSwitchesItAgain() {
        press()
        press()
        Settings.Global.putInt(app.contentResolver, "NaviMode", 3)
        press()
        assertFalse(held())
        ShadowSystemClock.advanceBy(Duration.ofMillis(800))
        GeelyClusterMap.toggle()
        assertEquals(1920, width())
        assertTrue(held())
    }

    @Test fun anEchoRightAfterTheMoveDoesNotBringItBack() {
        press()
        press()
        GeelyClusterMap.toggle()
        idle()
        assertEquals(1920, width())
    }

    @Test fun theRouteThatOpenedTheMapStillClosesItOnTheCluster() {
        press()
        set("hudAutoOpened", true)
        press()
        assertTrue(get("hudAutoOpened"))
        GeelyClusterMap.saveHudOpen(app, GeelyClusterMap.HudOpen.ROUTE)
        idle()
        set("hudRouteSeen", true)
        get<Runnable>("hudTick").run()
        assertNull(width())
        assertFalse(held())
        assertTrue("the next map opens on the HUD", get("activeHud"))
        assertFalse(get("movedToCluster"))
    }

    // Reconnected after the map was on the cluster: it starts on the HUD again.
    @Test fun aNewConnectionStartsOnTheHud() {
        press()
        press()
        connected(false)
        assertNull(width())
        assertFalse(held())
        assertTrue(get<Long>("reopenHudUntil") != 0L)
        connected(true)
        ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "reopenHud")
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
    }

    // The cluster menu or the car took the cluster back: the map goes to the HUD it came from, not away.
    @Test fun aClusterThatLeavesMapModeSendsTheMapBackToTheHud() {
        press()
        press()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        Settings.Global.putInt(app.contentResolver, "NaviMode", 1)
        get<Runnable>("checkNaviMode").run()
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertEquals(listOf(GeelyClusterMap.ACTION_END, GeelyClusterMap.ACTION_HUD_SHOWN), sent.takeLast(2))
        assertFalse(held())
        GeelyClusterMap.onMapKey(GeelyClusterMap.ACTION_HIDE)
        assertEquals("an echo does not take the cluster again", GeelyClusterMap.hudRect(app).width, width())
        press()
        assertEquals("the key still moves it", 1920, width())
    }

    @Test fun turningTheHudOffKeepsTheMapOnTheCluster() {
        press()
        press()
        assertTrue(GeelyClusterMap.switchHudLive(false))
        assertEquals(1920, width())
        press()
        assertNull("the cluster map closes by its key again", width())
    }

    /** Presses are seconds apart; the wait lets the echo window pass. */
    private fun press(action: String = GeelyClusterMap.ACTION_TOGGLE) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        GeelyClusterMap.onMapKey(action)
        idle()
    }

    private fun connected(next: Boolean) = ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "onConnected",
        ReflectionHelpers.ClassParameter(Boolean::class.javaPrimitiveType, next))

    private fun held() = app.getSharedPreferences("geely_cluster_map", 0).getBoolean("dim_held", false)

    private fun width(): Int? = (get<View?>("root")?.layoutParams as? WindowManager.LayoutParams)?.width

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun set(name: String, value: Any?) = ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, name, value)

    private fun <T> get(name: String): T = ReflectionHelpers.getStaticField(GeelyClusterMap::class.java, name)
}
