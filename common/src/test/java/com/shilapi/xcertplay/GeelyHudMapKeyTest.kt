package com.shilapi.xcertplay

import android.content.Intent
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.Paint
import android.os.Looper
import android.provider.Settings
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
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
        set("turnless", null)
        set("carMiddle", false)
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

    // 2026-12-31: the cluster map between the dials and the HUD map without its background, both changed while open.
    @Test fun anOpenMapFollowsTheNewPlaceAndLookAtOnce() {
        GeelyClusterMap.saveHudRect(app, HudRect(400, 760, 304, 120))
        press()
        assertEquals(304, width())
        GeelyClusterMap.saveHudLook(app, HudLook.ROUTE)
        idle()
        assertEquals("its own narrower window", 176, width())
        GeelyClusterMap.saveDialsOn(app, true)
        idle()
        assertEquals("the cluster's place leaves the HUD window alone", 176, width())
        press()
        val dials = DialsWindow.DEFAULT.layout.width
        assertEquals("the key brings it between the dials", dials, width())
        GeelyClusterMap.saveHudLook(app, HudLook.FULL)
        idle()
        assertEquals("the HUD's look leaves the cluster window alone", dials, width())
        GeelyClusterMap.saveDialsOn(app, false)
        idle()
        assertEquals(1920, width())
        GeelyClusterMap.saveDialsOn(app, true)
        idle()
        assertEquals(dials, width())
        press()
        assertEquals("the full map is back at its size", 304, width())
    }

    // The finger in the settings' window moves the map on the windshield, not only its picture there.
    @Test fun theSettingsWindowMovesTheOpenMap() {
        press()
        ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", true)
        GeelyClusterMap.saveHudMode(app, true)
        val settings = Robolectric.buildActivity(DiPlayActivity::class.java, Intent(app, DiPlayActivity::class.java).putExtra("page", "settings")).setup()
        lateinit var show: (HudShot?) -> Unit
        settings.get().hudCamera = { context, answer -> fakeHudCamera(context, answer.also { show = it }) }
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(settings.get(), "openHudWindowEditor")
            idle()
            val window = ShadowDialog.getLatestDialog().window!!.decorView
            fun views(view: View): Sequence<View> = sequence {
                yield(view)
                if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
            }
            val next = HudRect(304, 780, 240, 120)
            views(window).filterIsInstance<HudPreview>().single().onDrag(next)
            idle()
            assertEquals(next, place(get<View>("root")))
            views(window).filterIsInstance<TextView>().single { it.text.toString() == app.getString(R.string.settings_hud_window_reset) }.performClick()
            idle()
            assertEquals(GeelyClusterMap.HUD_DEFAULT, place(get<View>("root")))
            // The wheel's key takes the map away and back, and the window's words follow by themselves.
            fun told() = views(window).filterIsInstance<TextView>().map { it.text.toString() }
                .single { it.startsWith(app.getString(R.string.settings_hud_window_drag)) }
            fun follows(away: Int, back: Int) = listOf(away, back).forEach { words ->
                press()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(GeelyHudCamera.REST_MILLIS))
                assertTrue(told(), told().endsWith(app.getString(words)))
            }
            follows(R.string.settings_hud_window_nothing_there, R.string.settings_hud_window_no_info)
            withReadout {
                follows(R.string.settings_hud_window_no_map, R.string.settings_hud_window_live)
                // A picture's own words stay until the next one: its map may have them on it, under what is drawn there.
                val preview = views(window).filterIsInstance<HudPreview>().single()
                val live = GeelyHudInfo.shownLines
                assertEquals(live, preview.info)
                val old = listOf(HudInfoLine("86 км", HudInfoSeverity.WARNING))
                val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888)
                fun shot(words: List<HudInfoLine>?) = HudShot(glass, HudShot.Scene(GeelyClusterMap.openHudRect(), HudLook.FULL, 100, 50,
                    GeelyHudInfo.rect(app).takeIf { words != null }, words))
                // A picture without a readout has no words of its own, and no picture has none either.
                for ((shot, expected) in listOf(shot(old) to old, shot(null) to live, shot(old) to old, null to live)) {
                    show(shot)
                    assertEquals(expected, preview.info)
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(GeelyHudCamera.REST_MILLIS))
                    assertEquals("a moment later", expected, preview.info)
                }
            }
            // A closed window has nothing to follow for.
            ShadowDialog.getLatestDialog().dismiss()
            idle()
            val last = told()
            press()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(GeelyHudCamera.REST_MILLIS))
            assertEquals(last, told())
        } finally {
            ShadowDialog.getLatestDialog()?.dismiss()
            settings.pause().stop().destroy()
            ReflectionHelpers.setStaticField(GeelyClusterMap::class.java, "available", null)
        }
    }

    private fun place(window: View) = (window.layoutParams as WindowManager.LayoutParams).run { HudRect(x, y, width, height) }

    /** How the open window shows the iPhone's picture: darkened or not, which part of it, and what is cut out for the dials. */
    private fun assertPicture(step: String, look: HudLook, crop: PictureCrop?, dials: DialsWindow? = null) {
        val picture = get<TextureView?>("picture")!!
        assertEquals("$step: see-through", look != HudLook.FULL, !picture.isOpaque)
        val filter = ReflectionHelpers.getField<Paint?>(picture, "mLayerPaint")?.colorFilter
        assertArrayEquals("$step: darkened", hudLookMatrix(look, GeelyClusterMap.hudCut(app), GeelyClusterMap.hudBright(app)),
            filter?.let { ReflectionHelpers.getField<ColorMatrix>(it, "mMatrix").array }, 0.001f)
        val edges = get<View?>("softEdges")
        assertEquals("$step: only the HUD has soft edges", get<Boolean>("activeHud"), edges != null)
        if (edges != null) {
            assertEquals("$step: soft edges", look != HudLook.FULL, edges.visibility == View.VISIBLE)
            if (crop != null) for ((name, free) in listOf("side" to crop.dx, "end" to crop.dy))
                assertEquals("$step: at the picture's own $name", maxOf(0f, free), ReflectionHelpers.getField(edges, name), 0.1f)
        }
        val at = FloatArray(9).also { picture.getTransform(null).getValues(it) }
        val expected = crop ?: PictureCrop(1f, 1f, 0f, 0f)
        assertArrayEquals(step, floatArrayOf(expected.scaleX, expected.scaleY, expected.dx, expected.dy), floatArrayOf(at[0], at[4], at[2], at[5]), 0.1f)
        assertEquals("$step: the dials", dials, get<MapFrame?>("root")!!.dials)
    }

    @Test fun anOpenMapTakesTheLookTheZoomAndTheDialsAtOnce() {
        val aspect = MapMirrors.streamAspect
        try {
            MapMirrors.streamAspect = 2.0
            GeelyClusterMap.hudStreamWindow = 192 to 96
            GeelyClusterMap.streamMarker = 36 to 45
            fun cut(width: Int, height: Int, zoom: Int = 100) = fillCrop(width, height, 2000, 1000, 36, 45, zoom)
            fun onGlass(zoom: Int = 100) = GeelyClusterMap.hudRect(app).let { cut(it.width, it.height, zoom) }
            fun between(zoom: Int = 100) = GeelyClusterMap.dialsWindow(app).layout.let { cut(it.width, it.height, zoom) }
            GeelyClusterMap.saveHudLook(app, HudLook.DIM)
            idle()
            press()
            assertPicture("opened dimmed", HudLook.DIM, onGlass())
            for (look in listOf(HudLook.FULL, HudLook.ROUTE)) {
                GeelyClusterMap.saveHudLook(app, look)
                idle()
                assertPicture("$look", look, if (look == HudLook.FULL) null else onGlass())
            }
            for (zoom in listOf(50, 250)) {
                GeelyClusterMap.saveHudZoom(app, zoom)
                idle()
                assertPicture("zoom $zoom", HudLook.ROUTE, onGlass(zoom))
            }
            GeelyClusterMap.saveHudCut(app, 85)
            idle()
            assertPicture("cut 85", HudLook.ROUTE, onGlass(250))
            GeelyClusterMap.saveHudBright(app, 180)
            idle()
            assertPicture("brightness 180", HudLook.ROUTE, onGlass(250))
            GeelyClusterMap.saveDialsOn(app, true)
            idle()
            press()
            assertPicture("between the dials", HudLook.FULL, between(), DialsWindow.DEFAULT)
            // The zoom between the dials is its own: the HUD's 250 % stays on the HUD.
            GeelyClusterMap.saveDialsZoom(app, 80)
            idle()
            assertPicture("smaller between the dials", HudLook.FULL, between(80), DialsWindow.DEFAULT)
            // The HUD's stream is fitted whole over the cluster: 1440 of its 1920 pixels, in the middle.
            GeelyClusterMap.saveDialsOn(app, false)
            idle()
            assertPicture("the whole cluster", HudLook.FULL, PictureCrop(0.75f, 1f, 240f, 0f))
            GeelyClusterMap.saveDialsOn(app, true)
            idle()
            val wider = DialsWindow(720, 160, 480)
            GeelyClusterMap.saveDialsWindow(app, wider)
            idle()
            assertEquals(wider.layout.width, width())
            assertPicture("a wider gap", HudLook.FULL, between(80), wider)
            GeelyClusterMap.resetDialsWindow(app)
            idle()
            assertEquals(DialsWindow.DEFAULT.layout.width, width())
            assertPicture("the usual gap again", HudLook.FULL, between(), DialsWindow.DEFAULT)
            // A command may have put the map over the cluster on this very place: then only the picture in it changes.
            GeelyClusterMap.saveDialsOn(app, false)
            val same = DialsWindow.DEFAULT.layout
            relayout(same.x, same.y, same.width, same.height)
            idle()
            assertPicture("the same window over the cluster", HudLook.FULL, PictureCrop(1f, 424f / 464, 0f, 20f))
            GeelyClusterMap.saveDialsOn(app, true)
            idle()
            assertPicture("and between the dials", HudLook.FULL, between(), DialsWindow.DEFAULT)
        } finally {
            MapMirrors.streamAspect = aspect
            GeelyClusterMap.hudStreamWindow = null
            GeelyClusterMap.streamMarker = 50 to 50
        }
    }

    // 2027-01-02: between the dials Yandex Navigator's car stood right of the middle while it guided a route.
    @Test fun whileARouteWithoutTurnsIsGuidedThePictureIsCutAroundItsMiddle() {
        val aspect = MapMirrors.streamAspect
        fun tick(after: Long = 0) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(after))
            get<Runnable>("hudTick").run()
            idle()
        }
        try {
            MapMirrors.streamAspect = 2.0
            GeelyClusterMap.hudStreamWindow = 192 to 96
            GeelyClusterMap.streamMarker = 36 to 50
            GeelyClusterMap.saveDialsOn(app, true)
            press()
            press()
            val window = DialsWindow.DEFAULT.layout
            fun around(x: Int) = fillCrop(window.width, window.height, 2000, 1000, x, 50)
            val saved = app.getSharedPreferences("geely_cluster_map", 0)
            fun route(on: Boolean) = CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5201) {
                u8(1, if (on) 1 else 0)
                if (on) string(0x13, "Навигатор")
            })
            tick()
            assertPicture("no route: around the place asked for", HudLook.FULL, around(36), DialsWindow.DEFAULT)
            CarPlayGlance.setConnected(true)
            route(true)
            tick()
            assertPicture("the first route has just begun: its turns may still come", HudLook.FULL, around(36), DialsWindow.DEFAULT)
            tick(TurnlessRoute.WAIT_MILLIS)
            assertPicture("Yandex Navigator guides: around the middle", HudLook.FULL, around(50), DialsWindow.DEFAULT)
            assertTrue("kept for the next start of DiPlay", saved.getBoolean("turnless_route", false))
            route(false)
            tick()
            assertPicture("its route ended", HudLook.FULL, around(36), DialsWindow.DEFAULT)
            // The next route begins as the last one was, also after DiPlay was started anew: nothing moves aside later.
            set("turnless", null)
            route(true)
            tick()
            assertPicture("the next route, at once", HudLook.FULL, around(50), DialsWindow.DEFAULT)
            route(false)
            tick()
            // Apple Maps sends the turns of its route a moment after it, and keeps the car where the stream asked for it.
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5201) { u8(1, 1) })
            tick()
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5202) { u16(1, 1); u8(3, 1) })
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5201) { u8(1, 1); u32(0x0a, 350); u16List(0x0d, listOf(1)) })
            tick(1_000)
            assertPicture("a route with turns", HudLook.FULL, around(36), DialsWindow.DEFAULT)
            tick(TurnlessRoute.WAIT_MILLIS)
            assertPicture("and it stays so", HudLook.FULL, around(36), DialsWindow.DEFAULT)
            assertFalse(saved.getBoolean("turnless_route", true))
        } finally {
            CarPlayGlance.setConnected(false)
            tick()
            set("turnless", null)
            MapMirrors.streamAspect = aspect
            GeelyClusterMap.hudStreamWindow = null
            GeelyClusterMap.streamMarker = 50 to 50
        }
    }

    // The command is about the map over the cluster: between the dials it would tear the map off them.
    @Test fun theLayoutCommandLeavesTheMapBetweenTheDialsAlone() {
        GeelyClusterMap.saveDialsOn(app, true)
        press()
        press()
        val dials = DialsWindow.DEFAULT.layout.width
        assertEquals(dials, width())
        relayout(0, 0, 960, 720)
        idle()
        assertEquals(dials, width())
        GeelyClusterMap.saveDialsOn(app, false)
        idle()
        assertEquals("nor has it changed the other place", 1920, width())
    }

    private fun relayout(x: Int, y: Int, w: Int, h: Int) = ReflectionHelpers.callInstanceMethod<Unit>(GeelyClusterMap, "relayout",
        ReflectionHelpers.ClassParameter(Intent::class.java, Intent().putExtra("x", x).putExtra("y", y).putExtra("w", w).putExtra("h", h)))

    // 2026-12-31, on the emulator: Android 9 crashed when a setting moved a window whose display had gone.
    @Test fun aWindowWhoseDisplayHasGoneIsLeftAlone() {
        press()
        val hud = width()
        assertEquals(GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.openHudRect())
        ShadowDisplayManager.removeDisplay(2)
        assertNull("nothing is on the glass", GeelyClusterMap.openHudRect())
        GeelyClusterMap.saveHudRect(app, HudRect(0, 762, 304, 120))
        GeelyClusterMap.applyHudRect()
        idle()
        assertEquals(hud, width())
        set("activeHud", false)
        GeelyClusterMap.saveDialsOn(app, true)
        idle()
        assertEquals(hud, width())
        GeelyClusterMap.saveDialsOn(app, false)
        relayout(0, 0, 960, 720)
        assertEquals("the adb command", 960 to hud, GeelyClusterMap.layout(app).width to width())
    }

    /** With the temperature on display 2, as during CarPlay. */
    private fun withReadout(test: (view: () -> View) -> Unit) {
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))
        fun view(): View = ReflectionHelpers.getField(GeelyHudInfo, "view")
        try {
            ReflectionHelpers.setField(GeelyHudInfo, "context", app)
            ReflectionHelpers.callInstanceMethod<Unit>(GeelyHudInfo, "render", ReflectionHelpers.ClassParameter(List::class.java, lines))
            test(::view)
            assertEquals(lines, GeelyHudInfo.shownLines)
        } finally {
            ReflectionHelpers.callInstanceMethod<Unit>(GeelyHudInfo, "hide")
            ReflectionHelpers.setField(GeelyHudInfo, "context", null)
        }
    }

    // The driver may have put the readout on the map's place; an MConfig+ before 48.3 adds no window that would raise it.
    @Test fun theReadoutLiesOverAMapThatHasJustOpened() = withReadout { view ->
        val before = view()
        press()
        assertNotSame(before, view())
        assertFalse(before.isAttachedToWindow)
    }

    // MConfig+ 48.3 lays its own window over both a moment later.
    @Test fun theReadoutLiesOverMconfigsWindowToo() = withReadout { view ->
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = GeelyHudBroadcasts.MCONFIG_PACKAGE
            versionName = "48.3"
        })
        val before = view()
        press()
        assertSame("MConfig+'s window is not there yet", before, view())
        val map = get<View>("root")
        var attached = false
        map.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { attached = before === view() }
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertTrue("the map first", attached)
        assertNotSame(before, view())
    }

    @Test fun aReadoutWhoseDisplayHasGoneIsLeftAlone() = withReadout { view ->
        val next = HudRect(352, 780, 260, 78)
        GeelyHudInfo.saveRect(app, next)
        idle()
        assertEquals(next, place(view()))
        ShadowDisplayManager.removeDisplay(2)
        GeelyHudInfo.resetRect(app)
        assertEquals(next, place(view()))
        assertEquals("for the next one", GeelyHudInfo.DEFAULT, GeelyHudInfo.rect(app))
    }

    // The system takes an overlay off together with its display: until the next reading the glass has none.
    @Test fun aReadoutThatTheSystemTookOffIsNotOnTheGlass() = withReadout { view ->
        idle()
        val gone = view()
        val lines = GeelyHudInfo.shownLines
        gone.context.getSystemService(WindowManager::class.java).removeViewImmediate(gone)
        assertNull(GeelyHudInfo.shownLines)
        ReflectionHelpers.callInstanceMethod<Unit>(GeelyHudInfo, "render", ReflectionHelpers.ClassParameter(List::class.java, lines))
        assertNotSame(gone, view())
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
        // Nor is a window saved that the command did not name: a darkened look's follows the full map's.
        GeelyClusterMap.saveHudLook(app, HudLook.DIM)
        command { putExtra("on", true) }
        GeelyClusterMap.saveHudLook(app, HudLook.FULL)
        val full = GeelyClusterMap.saveHudRect(app, HudRect(400, 760, 304, 120))
        GeelyClusterMap.saveHudLook(app, HudLook.DIM)
        assertEquals(narrowHudRect(full), GeelyClusterMap.hudRect(app))
        command { putExtra("x", 304) }
        assertEquals(narrowHudRect(full).copy(x = 304), GeelyClusterMap.hudRect(app))
        assertEquals(full, GeelyClusterMap.hudFullRect(app))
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
