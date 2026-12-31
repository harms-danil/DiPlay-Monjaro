package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The cluster map between a dashboard's round dials (2026-12-31 request). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GeelyDialsTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before fun clear() {
        context.getSharedPreferences("geely_cluster_map", 0).edit().clear().commit()
        GeelyClusterMap.clusterStream = null
        GeelyClusterMap.hudStreamWindow = null
    }
    @After fun tearDown() = clear()

    @Test fun theMapFillsTheGapBetweenTheDialsAndStaysOffTheWarningLights() {
        val dials = DialsWindow.DEFAULT
        val window = dials.layout
        val (left, right, middle) = dials.centres
        // The dials measured on the photo: 432,360 and 1488,360.
        assertEquals(432f, window.x + left, 0f)
        assertEquals(1488f, window.x + right, 0f)
        assertEquals(360f, window.y + middle, 0f)
        // The clock's row above, and at the sides the parking brake's and the lane assist's lights down to y 107.
        assertTrue(window.y >= 92 && window.y + DialsWindow.SHOULDER > 107)
        // No free strip beside a dial: where its edge leaves the window, the window reaches past it.
        assertTrue(window.x <= 432 + kotlin.math.sqrt(DialsWindow.RADIUS * DialsWindow.RADIUS - middle * middle))
        assertEquals(0, window.width % 8)
        assertEquals(0, window.height % 8)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun thePicturesShowWhatTheMapLeavesOfTheDials() {
        fun picture(between: Boolean): Bitmap {
            val dials = DialsWindow.DEFAULT
            val map = if (between) dials.layout else GeelyClusterMap.savedLayout(context)
            val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
            ClusterPicture(map, dials, between, width = 1920).apply {
                assertEquals(1920 to 720, intrinsicWidth to intrinsicHeight)
                setBounds(0, 0, 1920, 720)
            }.draw(Canvas(bitmap))
            return bitmap
        }
        val whole = picture(between = false)
        val between = picture(between = true)
        for (x in listOf(432, 1400)) {
            assertEquals("the map covers the dial at $x", SampleMap.GROUND, whole.getPixel(x, 300))
            assertTrue("the dial at $x stays", between.getPixel(x, 300) != SampleMap.GROUND)
        }
        for (picture in listOf(whole, between)) assertEquals("the map is in the gap", SampleMap.GROUND, picture.getPixel(900, 300))
        for (x in listOf(432 - 283, 1488 + 283)) assertEquals("the dial's rim at $x", Color.rgb(176, 208, 240), between.getPixel(x, 360))
        // The car draws its rpm and speed over a map that takes the whole cluster.
        for (x in listOf(300 - 190, 1920 - 300 - 190)) assertEquals("the reading at $x", Color.rgb(96, 196, 255), whole.getPixel(x, 660))
        assertTrue("above the gap is the dashboard's", between.getPixel(960, 60) != SampleMap.GROUND)
        assertTrue("and so are the corners of the map's window", between.getPixel(700, 104) != SampleMap.GROUND)
        System.getenv("DIPLAY_SCREENSHOT_DIR")?.let { folder ->
            for ((name, picture) in listOf("whole" to whole, "between" to between)) {
                val file = java.io.File(java.io.File(folder).apply { mkdirs() }, "cluster-$name.png")
                file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theDialsAreCutOutOfTheMapAndItsBlackBackground() {
        val dials = DialsWindow.DEFAULT
        val frame = MapFrame(context)
        frame.addView(View(context).apply { setBackgroundColor(Color.RED) }, FrameLayout.LayoutParams(-1, -1))
        fun picture(): Bitmap {
            val w = dials.layout.width
            val h = dials.layout.height
            frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            frame.layout(0, 0, w, h)
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frame.draw(Canvas(it)) }
        }
        val middle = dials.centres.third.toInt()
        val whole = picture()
        assertEquals(Color.RED, whole.getPixel(2, middle))
        frame.dials = dials
        val cut = picture()
        val edge = DialsWindow.FLARE
        assertEquals("the left dial shows", 0, Color.alpha(cut.getPixel(edge - 4, middle)))
        assertEquals("the map touches it", Color.RED, cut.getPixel(edge + 4, middle))
        assertEquals("the right dial shows", 0, Color.alpha(cut.getPixel(edge + dials.width + 4, middle)))
        assertEquals(Color.RED, cut.getPixel(edge + dials.width - 4, middle))
        assertEquals("the map widens along the dials", Color.RED, cut.getPixel(edge - 60, 44))
        // The lights on the photo: the brake at x 535..578, the lane assist at x 1203..1290, both down to y 107.
        val window = dials.layout
        assertEquals("the brake's light shows", 0, Color.alpha(cut.getPixel(578 - window.x, 107 - window.y)))
        assertEquals("the lane assist's light shows", 0, Color.alpha(cut.getPixel(1203 - window.x, 107 - window.y)))
        // mSpeed's own lines, traced on the photo: x from the cluster's middle to y. The map runs along them with no
        // strip of the dashboard between (the owner saw one on 2026-12-31) and leaves the line itself visible.
        fun mapAt(x: Int, y: Int) = Color.alpha(cut.getPixel(x - window.x, y - window.y)) == 255
        val upper = mapOf(0 to 97, 100 to 97, 175 to 97, 190 to 99, 205 to 103, 220 to 110, 235 to 117, 250 to 123, 265 to 126, 280 to 127)
        val lower = mapOf(0 to 654, 100 to 654, 200 to 654, 280 to 654, 342 to 660, 354 to 655, 366 to 650, 378 to 646, 390 to 641)
        for (side in listOf(-1, 1)) {
            for ((off, y) in upper) {
                val x = 960 + side * off
                assertFalse("the upper line at $x shows", mapAt(x, y))
                assertTrue("no strip under the upper line at $x", mapAt(x, y + 6))
            }
            for ((off, y) in lower) {
                val x = 960 + side * off
                assertFalse("the lower line at $x shows", mapAt(x, y))
                assertTrue("no strip over the lower line at $x", mapAt(x, y - 7))
            }
        }
    }

    @Test fun theChoiceMovesTheClusterWindowAndComesBackToTheWholeCluster() {
        assertFalse(GeelyClusterMap.dialsOn(context))
        assertEquals(GeelyClusterMap.Layout.DEFAULT, GeelyClusterMap.layout(context))
        GeelyClusterMap.saveDialsOn(context, true)
        assertEquals(DialsWindow.DEFAULT.layout, GeelyClusterMap.layout(context))
        GeelyClusterMap.saveDialsWindow(context, DialsWindow(403, 650, 300))
        assertEquals("whole on the cluster, in steps of 8", DialsWindow(400, 424, 296), GeelyClusterMap.dialsWindow(context))
        GeelyClusterMap.saveDialsOn(context, false)
        assertEquals(GeelyClusterMap.Layout.DEFAULT, GeelyClusterMap.layout(context))
    }

    @Test fun onlyAPictureOfAnotherShapeWaitsForAReconnect() {
        assertFalse("no session", GeelyClusterMap.clusterSizeNeedsReconnect(context))
        GeelyClusterMap.clusterStream = GeelyClusterMap.ClusterStream(1920, 720, false)
        assertFalse(GeelyClusterMap.clusterSizeNeedsReconnect(context))
        GeelyClusterMap.saveDialsOn(context, true)
        assertTrue(GeelyClusterMap.clusterSizeNeedsReconnect(context))
        GeelyClusterMap.saveDialsOn(context, false)
        assertFalse("put back", GeelyClusterMap.clusterSizeNeedsReconnect(context))
        // The HUD map was turned on meanwhile: the next connection brings the HUD's stream, not this shape.
        GeelyClusterMap.saveDialsOn(context, true)
        GeelyClusterMap.saveHudMode(context, true)
        assertFalse(GeelyClusterMap.clusterSizeNeedsReconnect(context))
        // The other way round: a session of the HUD's stream with the HUD turned off since.
        GeelyClusterMap.saveHudMode(context, false)
        GeelyClusterMap.clusterStream = null
        GeelyClusterMap.hudStreamWindow = 304 to 120
        assertTrue(GeelyClusterMap.clusterSizeNeedsReconnect(context))
    }

    @Test fun theTopAndTheHeightDoNotMoveEachOther() {
        // 2026-12-31 review: the height dragged to the end and back had moved the map up, over the clock and the lights.
        val start = DialsWindow.DEFAULT
        val steps = (start.height..720 step 8) + (720 downTo start.height step 8)
        steps.forEach { GeelyClusterMap.saveDialsWindow(context, GeelyClusterMap.dialsWindow(context).withHeight(it)) }
        assertEquals(start, GeelyClusterMap.dialsWindow(context))
        // The top edge leaves the bottom one, and the mileage under it, where they were.
        ((start.y..520 step 8) + (520 downTo start.y step 8)).forEach { top ->
            GeelyClusterMap.saveDialsWindow(context, GeelyClusterMap.dialsWindow(context).withTop(top))
            assertEquals(start.y + start.height, GeelyClusterMap.dialsWindow(context).let { it.y + it.height })
        }
        assertEquals(start, GeelyClusterMap.dialsWindow(context))
    }

    @Test fun aDefaultIsNotSavedAsTheDriversChoice() {
        val prefs = context.getSharedPreferences("geely_cluster_map", 0)
        GeelyClusterMap.saveDialsWindow(context, DialsWindow.DEFAULT.copy(width = 520))
        assertEquals(setOf("dials_w"), prefs.all.keys)
        GeelyClusterMap.resetDialsWindow(context)
        GeelyClusterMap.saveDialsWindow(context, DialsWindow.DEFAULT.withHeight(400))
        assertEquals(setOf("dials_h"), prefs.all.keys)
        GeelyClusterMap.resetDialsWindow(context)
        assertEquals(emptySet<String>(), prefs.all.keys)
        GeelyClusterMap.saveHudLook(context, HudLook.ROUTE)
        assertEquals(setOf("hud_look"), prefs.all.keys)
    }

    @Test fun theStreamsShapeDecidesHowItFitsTheWindow() {
        fun fit(onHud: Boolean, hudStream: Boolean, darkened: Boolean = false, dials: Boolean = false, dialsStream: Boolean = false) =
            pictureFit(onHud, darkened, dials, hudStream, dialsStream)
        // As before for whoever chose nothing new.
        assertEquals(PictureFit.STRETCH, fit(onHud = false, hudStream = false))
        assertEquals(PictureFit.STRETCH, fit(onHud = true, hudStream = true))
        assertEquals(PictureFit.WHOLE, fit(onHud = false, hudStream = true))
        assertEquals(PictureFit.WHOLE, fit(onHud = true, hudStream = false))
        // Between the dials every stream fills the gap; back on the whole cluster its picture is not stretched.
        for (hudStream in listOf(true, false)) assertEquals(PictureFit.FILL, fit(onHud = false, hudStream = hudStream, dials = true))
        assertEquals(PictureFit.WHOLE, fit(onHud = false, hudStream = false, dialsStream = true))
        // A darkened look fills its own HUD window and changes nothing on the cluster.
        for (hudStream in listOf(true, false)) assertEquals(PictureFit.FILL, fit(onHud = true, hudStream = hudStream, darkened = true))
        assertEquals(PictureFit.STRETCH, fit(onHud = false, hudStream = false, darkened = true))
        assertEquals(PictureFit.STRETCH, fit(onHud = true, hudStream = true, dials = true))
    }

    @Test fun theCarStaysInTheGap() {
        val dials = DialsWindow.DEFAULT
        val stream = CarPlayClusterDisplay.config(dials.layout.width, dials.layout.height, 100, markerXPercent = 50,
            markerYPercent = 50, baseSafeArea = dials.safeArea)
        val area = stream.safeArea!!
        assertTrue(area.toString(), area.left >= DialsWindow.FLARE - 8 && area.right >= DialsWindow.FLARE - 8)
    }

    @Test fun aWidePictureIsCutAroundTheCar() {
        // The HUD's 304x120 stream over the gap: full height, the car at 36 % comes to the middle.
        val crop = fillCrop(848, 560, 1520, 600, 36, 50)
        assertEquals(1f, crop.scaleY, 0f)
        assertEquals((1520f / 600) / (848f / 560), crop.scaleX, 0.001f)
        assertEquals(424f, 848 * crop.scaleX * 0.36f + crop.dx, 0.5f)
        // A car near the edge: the picture still covers the window.
        val edge = fillCrop(848, 560, 1520, 600, 5, 50)
        assertEquals(0f, edge.dx, 0f)
        // A tall picture is cut above and below.
        val tall = fillCrop(400, 100, 100, 100, 50, 50)
        assertEquals(1f, tall.scaleX, 0f)
        assertEquals(4f, tall.scaleY, 0f)
        assertEquals(-150f, tall.dy, 0f)
        // Its own shape is left alone; a zoom keeps the car in the middle.
        assertEquals(PictureCrop(1f, 1f, 0f, 0f), fillCrop(848, 560, 848, 560, 50, 50))
        assertEquals(PictureCrop(2f, 2f, -424f, -280f), fillCrop(848, 560, 848, 560, 50, 50, 200))
    }

    @Test fun aSmallerZoomBringsInTheSidesOfAWidePicture() {
        // A darkened 112x96 window shows 58 % of the 192x96 map's width, and all of it at a zoom of 50 %.
        fun shown(zoom: Int): Float {
            val crop = fillCrop(112, 96, 192, 96, 36, 50, zoom)
            assertEquals("its shape is kept", 2f, 112 * crop.scaleX / (96 * crop.scaleY), 0.001f)
            assertEquals("what is left over is the same above and below", (96 - 96 * crop.scaleY) / 2, crop.dy, 0.001f)
            if (crop.scaleX <= 1) assertEquals((112 - 112 * crop.scaleX) / 2, crop.dx, 0.001f)
            else assertTrue("no gap at the sides", crop.dx <= 0 && crop.dx + 112 * crop.scaleX >= 112)
            return minOf(1f, 1 / crop.scaleX)
        }
        assertEquals(0.583f, shown(100), 0.001f)
        assertEquals(0.729f, shown(80), 0.001f)
        assertEquals(1f, shown(50), 0f)
        for (zoom in HUD_ZOOMS) shown(zoom)
    }
}
