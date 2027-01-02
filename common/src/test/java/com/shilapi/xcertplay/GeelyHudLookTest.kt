package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The HUD map without its background, in a window of its own (2026-12-31 request). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GeelyHudLookTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before fun clear() {
        context.getSharedPreferences("geely_cluster_map", 0).edit().clear().commit()
        GeelyClusterMap.hudStreamWindow = null
    }
    @After fun tearDown() = clear()

    /** What a colour of the map lights up on the windshield, 0..1. */
    private fun shown(look: HudLook, r: Int, g: Int, b: Int, cut: Int = HUD_CUT_DEFAULT): Float {
        val m = hudLookMatrix(look, cut) ?: return 1f
        return ((m[15] * r + m[16] * g + m[17] * b + m[19]) / 255f).coerceIn(0f, 1f)
    }

    @Test fun theRouteStaysAndTheDarkMapGoes() {
        assertNull(hudLookMatrix(HudLook.FULL, HUD_CUT_DEFAULT))
        val route = Triple(60, 140, 255)
        val background = Triple(30, 32, 38)
        val road = Triple(80, 84, 94)
        assertEquals(1f, shown(HudLook.ROUTE, route.first, route.second, route.third), 0f)
        assertEquals(0f, shown(HudLook.ROUTE, background.first, background.second, background.third), 0f)
        assertEquals(0f, shown(HudLook.ROUTE, road.first, road.second, road.third), 0f)
        // Dimmed: the background barely, a road weaker than the route.
        assertTrue(shown(HudLook.DIM, background.first, background.second, background.third) < 0.2f)
        assertTrue(shown(HudLook.DIM, road.first, road.second, road.third) in 0.3f..0.6f)
        // A lower cut-off brings the roads back, the highest one leaves white.
        assertEquals(1f, shown(HudLook.ROUTE, road.first, road.second, road.third, cut = 0), 0f)
        assertEquals(1f, shown(HudLook.ROUTE, 255, 255, 255, cut = 100), 0f)
        // What stays keeps its colour: the route is blue on the windshield too.
        for (look in listOf(HudLook.DIM, HudLook.ROUTE)) {
            assertEquals(listOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f), hudLookMatrix(look, HUD_CUT_DEFAULT)!!.take(15))
        }
    }

    // 2027-01-02: on the windshield the map without its background was too faint.
    @Test fun theBrightnessLightensWhatStaysAndLeavesTheCutOffWhereItWas() {
        assertEquals(100, GeelyClusterMap.hudBright(context))
        GeelyClusterMap.saveHudBright(context, 200)
        assertEquals(200, GeelyClusterMap.hudBright(context))
        for (look in listOf(HudLook.DIM, HudLook.ROUTE)) {
            val plain = hudLookMatrix(look, HUD_CUT_DEFAULT)!!
            val lighter = hudLookMatrix(look, HUD_CUT_DEFAULT, 200)!!
            assertEquals("$look: twice as light, each colour alike",
                listOf(2f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f), lighter.take(15))
            assertEquals("$look: what stays is told as before", plain.drop(15), lighter.drop(15))
        }
        assertNull("the full map is the iPhone's own", hudLookMatrix(HudLook.FULL, HUD_CUT_DEFAULT, 200))
        assertEquals("within its steps", HUD_BRIGHTS.last() / 100f, hudLookMatrix(HudLook.DIM, HUD_CUT_DEFAULT, 900)!![0], 0f)
        context.getSharedPreferences("geely_cluster_map", 0).edit().putInt("hud_bright", 5).commit()
        assertEquals("a wrong saved one", HUD_BRIGHTS.first(), GeelyClusterMap.hudBright(context))
    }

    @Test fun aDarkenedMapHasItsOwnWindowAndTheFullOneComesBack() {
        val full = GeelyClusterMap.saveHudRect(context, HudRect(400, 760, 304, 120))
        GeelyClusterMap.hudStreamWindow = 304 to 120
        GeelyClusterMap.saveHudLook(context, HudLook.ROUTE)
        assertEquals("narrower, in the middle of the full one", HudRect(464, 760, 176, 120), GeelyClusterMap.hudRect(context))
        val own = GeelyClusterMap.saveHudRect(context, HudRect(500, 740, 240, 160))
        assertEquals(own, GeelyClusterMap.hudRect(context))
        assertEquals(full, GeelyClusterMap.hudFullRect(context))
        assertFalse("it shows a part of the same stream", GeelyClusterMap.hudSizeNeedsReconnect(context))
        GeelyClusterMap.saveHudLook(context, HudLook.DIM)
        assertEquals("both darkened looks share it", own, GeelyClusterMap.hudRect(context))
        GeelyClusterMap.saveHudLook(context, HudLook.FULL)
        assertEquals(full, GeelyClusterMap.hudRect(context))
    }

    @Test fun theResetTouchesOnlyThePresentLook() {
        val full = GeelyClusterMap.saveHudRect(context, HudRect(400, 760, 304, 120))
        GeelyClusterMap.saveHudLook(context, HudLook.ROUTE)
        GeelyClusterMap.saveHudRect(context, HudRect(500, 740, 240, 160))
        GeelyClusterMap.saveHudZoom(context, 180)
        GeelyClusterMap.saveHudBright(context, 200)
        assertEquals(HudRect(464, 760, 176, 120), GeelyClusterMap.resetHudRect(context))
        assertEquals(100, GeelyClusterMap.hudZoom(context))
        assertEquals(100, GeelyClusterMap.hudBright(context))
        assertEquals(full, GeelyClusterMap.hudFullRect(context))
        // The cut-off is the route's, and beside the button only with that look.
        GeelyClusterMap.saveHudCut(context, 90)
        GeelyClusterMap.saveHudLook(context, HudLook.DIM)
        GeelyClusterMap.resetHudRect(context)
        assertEquals(90, GeelyClusterMap.hudCut(context))
        GeelyClusterMap.saveHudLook(context, HudLook.ROUTE)
        GeelyClusterMap.resetHudRect(context)
        assertEquals(HUD_CUT_DEFAULT, GeelyClusterMap.hudCut(context))
    }

    // Only the finger moves the map in Settings, and it cannot take hold of one that is nowhere on the glass.
    @Test fun theResetBringsADarkenedMapBackToTheGlassWithItsFullMap() {
        GeelyClusterMap.saveHudRect(context, HudRect(1000, 300, 304, 120))
        GeelyClusterMap.saveHudLook(context, HudLook.DIM)
        assertFalse(touchesHudGlass(GeelyClusterMap.hudRect(context)))
        assertEquals(narrowHudRect(GeelyClusterMap.HUD_DEFAULT), GeelyClusterMap.resetHudRect(context))
        assertEquals(GeelyClusterMap.HUD_DEFAULT, GeelyClusterMap.hudFullRect(context))
        // A part of the darkened map on the glass is enough for the finger: then the full map is left where it was.
        val full = HudRect(600, 762, 304, 120)
        GeelyClusterMap.saveHudLook(context, HudLook.FULL)
        GeelyClusterMap.saveHudRect(context, full)
        GeelyClusterMap.saveHudLook(context, HudLook.DIM)
        assertTrue(touchesHudGlass(GeelyClusterMap.resetHudRect(context)))
        assertEquals(full, GeelyClusterMap.hudFullRect(context))
        assertFalse(touchesHudGlass(HudRect(728, 762, 96, 96)) || touchesHudGlass(HudRect(0, 906, 96, 96)))
        assertTrue(touchesHudGlass(HudRect(727, 905, 96, 96)))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aSmallerPictureFadesAtItsOwnEdges() {
        val edges = SoftEdges(context).apply { layout(0, 0, 112, 96) }
        fun black(x: Int, y: Int): Int {
            val bitmap = Bitmap.createBitmap(112, 96, Bitmap.Config.ARGB_8888)
            edges.draw(Canvas(bitmap))
            return Color.alpha(bitmap.getPixel(x, y))
        }
        assertTrue("the window's own edge", black(56, 1) > 200 && black(56, 30) == 0)
        // 96x48 in the middle of the window.
        edges.fit(8f, 24f)
        assertTrue("at the picture's top and side", black(56, 25) > 200 && black(9, 48) > 200)
        assertEquals("beside the picture", 255, black(56, 10))
        assertEquals("its middle is clear", 0, black(56, 48))
        edges.fit(0f, 0f)
        assertEquals("filling the window again", 0, black(56, 30))
    }

    @Test fun aWrongSavedLookIsTheFullMap() {
        context.getSharedPreferences("geely_cluster_map", 0).edit().putString("hud_look", "NEON").putInt("hud_zoom", 900).commit()
        assertEquals(HudLook.FULL, GeelyClusterMap.hudLook(context))
        assertEquals(250, GeelyClusterMap.hudZoom(context))
        GeelyClusterMap.saveHudZoom(context, 60)
        assertEquals("smaller than the window too", 60, GeelyClusterMap.hudZoom(context))
    }
}
