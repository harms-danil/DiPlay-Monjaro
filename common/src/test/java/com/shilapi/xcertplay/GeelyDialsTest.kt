package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.widget.FrameLayout
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.hypot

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

    @Test fun theMapTakesThePlaceMSpeedGivesANavigator() {
        val dials = DialsWindow.DEFAULT
        val window = dials.layout
        val (left, right, middle) = dials.centres
        // mSpeed 0.15: dials of radius 284.5 at 437,360 and 1483,360, and a navigator between them from y 133 to 596.
        assertEquals(437f, window.x + left, 0f)
        assertEquals(1483f, window.x + right, 0f)
        assertEquals(360f, window.y + middle, 0f)
        assertEquals(133f, window.y + DialsWindow.TOP, 0f)
        assertEquals(596, window.y + window.height)
        // Across, the map ends at the dials' edges: 477 pixels apart on their centre line, further above and below it.
        val (from, to) = dials.span(middle)
        assertEquals(721.5f, window.x + from, 0.01f)
        assertEquals(1198.5f, window.x + to, 0.01f)
        // No free strip beside a dial: at the map's top and bottom the window still reaches past the dials' edges.
        for (y in listOf(DialsWindow.TOP, window.height.toFloat())) {
            val (start, end) = dials.span(y)
            assertTrue("at $y", start > 0 && end < window.width && start < from && end > to)
        }
        // Past a dial's top the map goes on to the window's own edge.
        assertEquals(0f to 1000f, DialsWindow(632, 0, 720).span(10f))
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
        for (x in listOf(437 - 280, 1483 + 280)) assertEquals("the dial's rim at $x", Color.rgb(176, 208, 240), between.getPixel(x, 360))
        // The car draws its rpm and speed over a map that takes the whole cluster.
        for (x in listOf(300 - 190, 1920 - 300 - 190)) assertEquals("the reading at $x", Color.rgb(96, 196, 255), whole.getPixel(x, 660))
        // The map ends where the dashboard shows its own: a song above, the mileage below.
        for (y in listOf(140, 588)) assertEquals("the map at $y", SampleMap.GROUND, between.getPixel(900, y))
        for (y in listOf(60, 118, 610, 632)) assertTrue("the dashboard's own at $y", between.getPixel(900, y) != SampleMap.GROUND)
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
        val window = dials.layout
        fun mapAt(x: Int, y: Int) = Color.alpha(cut.getPixel(x - window.x, y - window.y)) == 255
        // mSpeed's own place for a navigator, from its code: the rows 133 to 595 outside both dials. The map is all of
        // it and nothing else: no strip of the dashboard is left beside a dial (the owner saw one on 2026-12-31).
        for (y in listOf(133, 134, 200, 360, 500, 594, 595)) for (x in window.x until window.x + window.width) {
            val outside = minOf(hypot(x + 0.5f - 437, y + 0.5f - 360), hypot(x + 0.5f - 1483, y + 0.5f - 360)) - 284.5f
            if (outside > 1.5f) assertTrue("the map at $x,$y", mapAt(x, y))
            if (outside < -1.5f) assertFalse("the dial at $x,$y shows", mapAt(x, y))
        }
        // The row above it is mSpeed's: the song's line ends there.
        for (x in window.x until window.x + window.width) assertFalse("above the map at $x", mapAt(x, 132))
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
        ((start.y..516 step 8) + (516 downTo start.y step 8)).forEach { top ->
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
        assertEquals(setOf("dials_height"), prefs.all.keys)
        GeelyClusterMap.resetDialsWindow(context)
        assertEquals(emptySet<String>(), prefs.all.keys)
        GeelyClusterMap.saveHudLook(context, HudLook.ROUTE)
        assertEquals(setOf("hud_look"), prefs.all.keys)
    }

    // 1.15.0's map had another shape: the top edge and the height saved for it ("dials_y", "dials_h") are not read any more.
    @Test fun aTopEdgeAndAHeightFromBefore116AreLeftBehind() {
        context.getSharedPreferences("geely_cluster_map", 0).edit().putInt("dials_w", 520).putInt("dials_y", 96).putInt("dials_h", 568).commit()
        assertEquals("the gap's width stays: the dials have not moved", DialsWindow(520, 132, 464), GeelyClusterMap.dialsWindow(context))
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

    @Test fun aRouteBeginsAsTheLastOneWasAndThenGoesByWhatItShows() {
        val wait = TurnlessRoute.WAIT_MILLIS
        // Yandex Navigator: a route and no turns. Only the first one waits; the picture goes to its middle once.
        TurnlessRoute().run {
            assertFalse(step(guided = false, turn = false, now = 0))
            assertFalse("not at once", step(guided = true, turn = false, now = 1_000))
            assertFalse(step(guided = true, turn = false, now = 1_000 + wait - 1))
            assertTrue(step(guided = true, turn = false, now = 1_000 + wait))
            assertTrue(last)
            assertFalse("no route: the place asked for", step(guided = false, turn = false, now = 2_000 + wait))
            assertTrue("the next route begins as the last one was", step(guided = true, turn = false, now = 3_000 + wait))
        }
        // Apple Maps: the turns come a moment after the route, and the list is empty again while the route is built anew.
        TurnlessRoute().run {
            assertFalse(step(guided = true, turn = false, now = 0))
            assertFalse(step(guided = true, turn = true, now = 3_000))
            assertFalse("a reroute with an empty list", step(guided = true, turn = false, now = 3_000 + 10 * wait))
            assertFalse(step(guided = false, turn = false, now = 4_000 + 10 * wait))
            assertFalse("the next route", step(guided = true, turn = false, now = 5_000 + 10 * wait))
            assertFalse(last)
        }
        // Another navigator than the last time: its first turn corrects the answer at once, and a late one as well.
        TurnlessRoute(last = true).run {
            assertTrue(step(guided = true, turn = false, now = 0))
            assertFalse(step(guided = true, turn = true, now = 2_000))
            assertFalse(last)
        }
        TurnlessRoute().run {
            assertFalse(step(guided = true, turn = false, now = 0))
            assertTrue("a slow route: no turn yet", step(guided = true, turn = false, now = wait))
            assertFalse("the late turn", step(guided = true, turn = true, now = wait + 1_000))
            assertFalse("for good", step(guided = true, turn = false, now = 3 * wait))
        }
        // A turn kept on the HUD after its route has gone is no route.
        assertFalse(TurnlessRoute(last = true).step(guided = false, turn = true, now = 10 * wait))
    }

    // 2027-01-02: the head unit's own canvas showed the whole cluster's map as rows of dots. It only gets a finished picture.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun thePictureReachesTheScreenAsOneFinishedBitmap() {
        class Screen(target: Bitmap) : Canvas(target) {
            val pictures = mutableListOf<Bitmap>()
            var strokes = 0
            override fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) {
                pictures += bitmap
                super.drawBitmap(bitmap, left, top, paint)
            }
            override fun saveLayer(bounds: RectF?, paint: Paint?): Int = super.saveLayer(bounds, paint).also { strokes++ }
            override fun clipPath(path: Path): Boolean = super.clipPath(path).also { strokes++ }
            override fun drawColor(color: Int) = super.drawColor(color).also { strokes++ }
            override fun drawPath(path: Path, paint: Paint) = super.drawPath(path, paint).also { strokes++ }
            override fun drawRect(rect: RectF, paint: Paint) = super.drawRect(rect, paint).also { strokes++ }
            override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) =
                super.drawRect(left, top, right, bottom, paint).also { strokes++ }
            override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) =
                super.drawLine(startX, startY, stopX, stopY, paint).also { strokes++ }
            override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) =
                super.drawCircle(cx, cy, radius, paint).also { strokes++ }
        }
        for (between in listOf(false, true)) {
            val dials = DialsWindow.DEFAULT
            val picture = ClusterPicture(if (between) dials.layout else GeelyClusterMap.savedLayout(context), dials, between, width = 480)
            picture.setBounds(20, 10, 500, 190)
            val screen = Screen(Bitmap.createBitmap(520, 200, Bitmap.Config.ARGB_8888))
            picture.draw(screen)
            picture.draw(screen)
            assertEquals("between=$between: nothing else is drawn on the screen", 0, screen.strokes)
            assertEquals(2, screen.pictures.size)
            assertSame("drawn once for its size", screen.pictures[0], screen.pictures[1])
            assertEquals(480 to 180, screen.pictures[0].run { width to height })
        }
    }

    @Test fun theZoomBetweenTheDialsIsKeptInItsSteps() {
        assertEquals(100, GeelyClusterMap.dialsZoom(context))
        GeelyClusterMap.saveDialsZoom(context, 80)
        assertEquals(80, GeelyClusterMap.dialsZoom(context))
        context.getSharedPreferences("geely_cluster_map", 0).edit().putInt("dials_zoom", 900).commit()
        assertEquals("a wrong saved one", DIALS_ZOOMS.last(), GeelyClusterMap.dialsZoom(context))
        // A smaller picture stands in the middle of its place, with the same free strip at both ends.
        val crop = fillCrop(848, 464, 1520, 600, 50, 50, 80)
        assertEquals(0.8f, crop.scaleY, 0f)
        assertEquals(464 * 0.1f, crop.dy, 0.01f)
        assertEquals("the car stays in the middle", 424f, 848 * crop.scaleX * 0.5f + crop.dx, 0.5f)
        GeelyClusterMap.resetDialsWindow(context)
        assertEquals("the reset takes it back too", 100, GeelyClusterMap.dialsZoom(context))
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
