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
        set("clusterShownAt", 0L)
        set("stockKeyAt", 0L)
        set("leftForStockKeyAt", 0L)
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

    // The menu over CarPlay names the place, whatever the key is set to do.
    @Test fun theMenuPutsTheMapWhereItSays() {
        GeelyClusterMap.saveHudKeyMoves(app, false)
        val hud = GeelyClusterMap.hudRect(app).width
        fun to(place: GeelyClusterMap.Place) { GeelyClusterMap.moveTo(place); idle() }
        assertEquals(GeelyClusterMap.Place.OFF, GeelyClusterMap.place())
        to(GeelyClusterMap.Place.CLUSTER)
        assertEquals(1920, width())
        to(GeelyClusterMap.Place.HUD)
        assertEquals("at once, without the key's echo pause", hud, width())
        to(GeelyClusterMap.Place.OFF)
        assertNull(width())
        to(GeelyClusterMap.Place.HUD)
        assertEquals(hud, width())
        assertEquals(GeelyClusterMap.Place.entries, GeelyClusterMap.places())
        assertTrue("the driver's own setting stays", GeelyClusterMap.hudMode(app))
    }

    @Test fun theMenuTurnsTheHudMapOnInAClusterSessionAndOffersNothingWithoutAMap() {
        for (shown in listOf(true, false)) {
            GeelyClusterMap.saveHudOpen(app, GeelyClusterMap.HudOpen.OFF)
            set("activeHud", false)
            if (shown) { GeelyClusterMap.moveTo(GeelyClusterMap.Place.CLUSTER); idle(); assertEquals(1920, width()) }
            GeelyClusterMap.moveTo(GeelyClusterMap.Place.HUD)
            idle()
            assertEquals(GeelyClusterMap.hudRect(app).width, width())
            assertEquals(GeelyClusterMap.Place.HUD, GeelyClusterMap.place())
            assertTrue(GeelyClusterMap.hudMode(app))
            GeelyClusterMap.moveTo(GeelyClusterMap.Place.CLUSTER)
            idle()
            assertEquals(1920, width())
            assertFalse("the menu turned it on, the menu turns it off", GeelyClusterMap.hudMode(app))
            GeelyClusterMap.moveTo(GeelyClusterMap.Place.OFF)
            idle()
            assertNull(width())
        }
        // Turned off and on again on Overview, the HUD is the driver's own choice: the menu leaves it on.
        GeelyClusterMap.moveTo(GeelyClusterMap.Place.HUD)
        idle()
        GeelyClusterMap.saveHudMode(app, false)
        GeelyClusterMap.saveHudMode(app, true)
        GeelyClusterMap.moveTo(GeelyClusterMap.Place.CLUSTER)
        idle()
        assertEquals(1920, width())
        assertTrue(GeelyClusterMap.hudMode(app))
        set("mapEnabled", false)
        assertEquals(emptyList<GeelyClusterMap.Place>(), GeelyClusterMap.places())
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

    // The driver called the navigator to the cluster: it would lie unseen under the map (2026-12-23 20:24).
    @Test fun theNavigatorCalledLastGetsTheCluster() {
        press()
        press()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        stockKey(1)
        assertEquals("nobody has taken the press yet", 1920, width())
        stockKey(0)
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertEquals(listOf(GeelyClusterMap.ACTION_END, GeelyClusterMap.ACTION_HUD_SHOWN), sent.takeLast(2))
        assertFalse("map mode is the navigator's now", held())
        assertFalse("the cluster was not switched back", get("ownSwitchOff"))
        GeelyClusterMap.onMapKey(GeelyClusterMap.ACTION_HIDE)
        assertEquals("an echo does not take the cluster again", GeelyClusterMap.hudRect(app).width, width())
        press()
        assertEquals("the key puts the map over the navigator", 1920, width())
    }

    // With the key's usual action left on, a double press also sets the flag, just before the map moves.
    @Test fun theFlagOfThePressThatMovedTheMapDoesNotSendItBack() {
        press()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        stockKey(1)
        GeelyClusterMap.toggle()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        stockKey(0)
        assertEquals(1920, width())
    }

    // The double press that puts the map away: the usual action clears the flag, then the map action arrives.
    @Test fun theMapActionOfTheSamePressDoesNotBringTheMapBack() {
        for (action in listOf(GeelyClusterMap.ACTION_TOGGLE, GeelyClusterMap.ACTION_SHOW)) {
            set("activeHud", false)
            press()
            assertEquals(action, 1920, width())
            ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
            stockKey(1)
            stockKey(0)
            ShadowSystemClock.advanceBy(Duration.ofMillis(900))
            GeelyClusterMap.onMapKey(action)
            idle()
            assertNull(action, width())
            press()
            assertEquals("the next press opens it", 1920, width())
            GeelyClusterMap.onMapKey(GeelyClusterMap.ACTION_HIDE)
            idle()
        }
    }

    @Test fun theNavigatorDoesNotTouchAMapOnTheHud() {
        press()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        val before = sent
        stockKey(1)
        stockKey(0)
        assertEquals(GeelyClusterMap.hudRect(app).width, width())
        assertEquals(before, sent)
    }

    // Without the HUD there is no other place for the map: it closes, and its key opens it again.
    @Test fun withoutTheHudTheMapClosesForTheNavigator() {
        set("activeHud", false)
        press()
        assertEquals(1920, width())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        stockKey(1)
        stockKey(0)
        assertNull(width())
        assertEquals(GeelyClusterMap.ACTION_END, sent.last())
        press()
        assertEquals(1920, width())
    }

    @Test fun turningTheHudOffKeepsTheMapOnTheCluster() {
        press()
        press()
        assertTrue(GeelyClusterMap.switchHudLive(false))
        assertEquals(1920, width())
        press()
        assertNull("the cluster map closes by its key again", width())
    }

    /** The mode asked for over ADB or by MConfig+ is a choice; its other values alone leave the menu's move as it is. */
    @Test fun theHudModeCommandMakesTheModeTheDriversChoice() {
        val prefs = app.getSharedPreferences("geely_cluster_map", 0)
        fun command(fill: android.content.Intent.() -> Unit) = ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "setHudMode",
            ReflectionHelpers.ClassParameter.from(android.content.Intent::class.java,
                android.content.Intent(GeelyClusterMap.ACTION_HUD_MODE).apply(fill)))
        prefs.edit().putBoolean("hud_mode_by_menu", true).commit()
        command { putExtra("k", 5) }
        assertEquals(5, prefs.getInt("hud_k", 0))
        assertFalse("a value the command did not name keeps following the default", prefs.contains("hud_mx"))
        assertTrue(prefs.getBoolean("hud_mode_by_menu", false))
        command { putExtra("on", true) }
        assertFalse(prefs.contains("hud_mode_by_menu"))
    }

    /** Presses are seconds apart; the wait lets the echo window pass. */
    private fun press(action: String = GeelyClusterMap.ACTION_TOGGLE) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        GeelyClusterMap.onMapKey(action)
        idle()
    }

    /** What the firmware (1) and the app that took the press (0) write. */
    private fun stockKey(value: Int) {
        Settings.Global.putInt(app.contentResolver, "handle_we_chat_action", value)
        ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "onStockKeyFlag")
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
