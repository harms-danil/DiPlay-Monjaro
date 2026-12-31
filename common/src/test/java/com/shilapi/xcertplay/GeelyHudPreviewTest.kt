package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GeelyHudPreviewTest {
    private val start = HudRect(0, 762, 192, 96)

    @Test fun theFingerMovesTheMapInStepsAndKeepsItOnTheGlass() {
        assertEquals(HudRect(200, 750, 192, 96), dragHud(start, HudGrip.MOVE, 201f, -11f))
        assertEquals("the lower right corner", HudRect(536, 810, 192, 96), dragHud(start, HudGrip.MOVE, 5000f, 5000f))
        assertEquals("the upper left corner", HudRect(0, 720, 192, 96), dragHud(start, HudGrip.MOVE, -5000f, -5000f))
        // As wide as the glass there is nowhere to go sideways.
        assertEquals(HudRect(0, 762, 728, 96), dragHud(start.copy(width = 728), HudGrip.MOVE, 40f, 0f))
    }

    @Test fun theDotChangesTheSizeAndLeavesThePlace() {
        assertEquals(HudRect(0, 762, 296, 120), dragHud(start, HudGrip.RESIZE, 103f, 22f))
        assertEquals("up to the edges of the glass", HudRect(0, 762, 728, 144), dragHud(start, HudGrip.RESIZE, 5000f, 5000f))
        assertEquals(HudRect(0, 762, 48, 48), dragHud(start, HudGrip.RESIZE, -5000f, -5000f))
        // Made smaller with the sliders, it does not jump up in size under the finger.
        assertEquals(HudRect(0, 762, 16, 24), dragHud(HudRect(0, 762, 16, 24), HudGrip.RESIZE, -5f, 0f))
    }

    // From the full map's window or the sliders, which reach all of display 2.
    @Test fun aMapOffTheGlassComesBackWithTheFirstTouch() {
        val off = HudRect(700, 840, 192, 96)
        assertFalse(onHudGlass(off))
        assertTrue(onHudGlass(dragHud(off, HudGrip.MOVE, 0f, 0f)))
        assertTrue(onHudGlass(start))
        dragHud(off, HudGrip.RESIZE, 10f, 10f)
        val huge = dragHud(HudRect(0, 0, 1920, 1080), HudGrip.MOVE, 10f, 10f)
        assertEquals("its dot is in reach again", HudRect(0, 720, 728, 184), huge)
        dragHud(HudRect(1800, 1000, 100, 60), HudGrip.RESIZE, 10f, 10f)
    }

    @Test fun theGridPullsTheMapToItsLinesAndToTheMiddle() {
        assertTrue("the middle, the free band and the lower edge", HUD_GRID_Y.containsAll(listOf(762, 810, 858, 906)))
        assertEquals("the same margin left and right", 12 to 716, HUD_GRID_X.first() to HUD_GRID_X.last())
        fun move(dx: Float, dy: Float, magnet: Boolean = true) = dragHud(start, HudGrip.MOVE, dx, dy, magnet)
        assertEquals("on a line", HudRect(28, 762, 192, 96), move(30.9f, 2.9f))
        assertEquals("the same finger without the grid", HudRect(32, 766, 192, 96), move(30.9f, 2.9f, magnet = false))
        assertEquals("between the lines", HudRect(32, 766, 192, 96), move(31.5f, 3.5f))
        assertEquals("the right edge on a line", HudRect(116, 762, 200, 96),
            dragHud(start.copy(width = 200), HudGrip.MOVE, 118.5f, 0f, magnet = true))
        val middle = move(266f, 0f)
        assertEquals(HudRect(268, 762, 192, 96), middle)
        assertTrue(centredAcross(middle) && centredDown(middle))
        assertFalse(centredAcross(start))
        assertEquals("the corner of the glass", HudRect(536, 810, 192, 96), move(5000f, 5000f))
        // Everywhere on the glass and beyond, with every size: the map stays on it.
        for (size in listOf(16, 80, 184)) for (dx in -100..800 step 7) for (dy in -100..300 step 7) {
            assertTrue(onHudGlass(dragHud(HudRect(0, 762, size, size), HudGrip.MOVE, dx.toFloat(), dy.toFloat(), magnet = true)))
        }
        // The size keeps whole steps, which the video needs.
        for (dx in -300..900 step 5) dragHud(start, HudGrip.RESIZE, dx.toFloat(), dx.toFloat(), magnet = true).let {
            assertTrue("$it", onHudGlass(it) && it.width % 8 == 0 && it.height % 8 == 0 && it.width >= 48 && it.height >= 48)
        }
    }

    // The driver counted: more steps in a cell across than down.
    @Test fun aCellHasAsManyStepsAcrossAsDown() {
        fun perCell(stops: Set<Int>, lines: List<Int>) = lines.zipWithNext()
            .filter { (from, to) -> from >= stops.min() && to <= stops.max() }
            .map { (from, to) -> stops.count { it in from until to } }.toSet()
        for ((width, height) in listOf(192 to 96, 112 to 96, 336 to 128, 200 to 104, 48 to 48, 16 to 16)) for (magnet in listOf(true, false)) {
            val map = HudRect(0, 720, width, height)
            val moved = (0..728 * 8).map { dragHud(map, HudGrip.MOVE, it / 8f, it / 8f, magnet) }
            assertEquals("$map $magnet across", setOf(4), perCell(moved.map { it.x }.toSet(), HUD_GRID_X))
            assertEquals("$map $magnet down", setOf(4), perCell(moved.map { it.y }.toSet(), HUD_GRID_Y))
            val sized = (0..728 * 8).map { dragHud(map, HudGrip.RESIZE, it / 8f, it / 8f, magnet) }
            assertEquals("$map size across", setOf(2), perCell(sized.map { it.x + it.width }.toSet(), HUD_GRID_X))
            assertEquals("$map size down", setOf(2), perCell(sized.map { it.y + it.height }.toSet(), HUD_GRID_Y))
        }
    }

    @Test fun theReadoutGoesByItsTextsCornerAndReachesTheWholeGlass() {
        val info = GeelyHudInfo.DEFAULT
        assertEquals(HudRect(352, 780, 260, 78), dragHudInfo(info, -100f, -48f))
        assertEquals("the window gets smaller where its free part is in the way", HudRect(0, 720, 128, 54), dragHudInfo(info, -5000f, -5000f))
        assertEquals("and large again", info, dragHudInfo(HudRect(0, 720, 128, 54), 584f, 132f))
        assertEquals("the lower right corner", HudRect(468, 828, 260, 78), dragHudInfo(info, 5000f, 5000f))
        assertEquals("its right edge on a line", 716, dragHudInfo(info, 1.5f, 0f, magnet = true).let { it.x + it.width })
        for (dx in -800..100 step 3) for (dy in -200..50 step 3) for (magnet in listOf(true, false)) {
            val moved = dragHudInfo(info, dx.toFloat(), dy.toFloat(), magnet)
            assertTrue("$moved", onHudGlass(moved) && moved.width >= 128 && moved.height >= 54)
            // The frame that is drawn is what stops at the edges, and it never changes its size.
            assertEquals(HudRect(moved.x + moved.width - 128, moved.y + moved.height - 54, 128, 54), hudInfoPlace(moved))
        }
        assertEquals("a small window set over ADB", HudRect(600, 880, 60, 24), hudInfoPlace(HudRect(600, 880, 60, 24)))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theReadoutsSmallestWindowHoldsItsLongestLines() {
        val lines = listOf(HudInfoLine("-28° ЛЁД", HudInfoSeverity.ALERT), HudInfoLine("109 км", HudInfoSeverity.WARNING))
        val smallest = dragHudInfo(GeelyHudInfo.DEFAULT, -5000f, -5000f)
        val text = hudInfoText(hudInfoPaint(), smallest, lines)
        assertEquals("as wide as in the large window", hudInfoText(hudInfoPaint(), GeelyHudInfo.DEFAULT, lines).width(), text.width(), 0f)
        assertTrue("$text", text.left >= smallest.x && text.top >= smallest.y)
        val room = hudInfoPlace(GeelyHudInfo.DEFAULT).toRectF()
        assertTrue("$room", room.contains(hudInfoText(hudInfoPaint(), GeelyHudInfo.DEFAULT, lines)))
    }

    @Test fun aSmallMapCanStillBeMoved() {
        val map = RectF(100f, 100f, 160f, 140f)
        assertEquals(HudGrip.MOVE, hudGrip(map, 115f, 115f, 40f))
        assertEquals(HudGrip.RESIZE, hudGrip(map, 158f, 138f, 40f))
        assertEquals("the dot sticks out", HudGrip.RESIZE, hudGrip(map, 175f, 150f, 40f))
        assertNull(hudGrip(map, 300f, 115f, 40f))
    }

    private fun HudPreview.touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(0, 0, action, x, y, 0).let { event ->
        dispatchTouchEvent(event).also { event.recycle() }
    }

    /** Twice the glass's size: two of its pixels are one on the HUD. */
    private fun preview(info: List<HudInfoLine>, look: HudLook = HudLook.FULL) = HudPreview(RuntimeEnvironment.getApplication(), look,
        GeelyHudInfo.DEFAULT, info, mconfig = true).apply {
        map = start
        grid = false
        measure(View.MeasureSpec.makeMeasureSpec(1456, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        layout(0, 0, measuredWidth, measuredHeight)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theFingerMovesTheReadoutWhereverItLies() {
        val view = preview(listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL)))
        val moved = mutableListOf<HudRect>()
        var maps = 0
        view.onInfoDrag = { moved += it }
        view.onDrag = { maps++ }
        view.onDrop = { maps++ }
        fun drag(x: Float, y: Float, dx: Float, dy: Float) {
            assertTrue(view.touch(MotionEvent.ACTION_DOWN, x, y))
            view.touch(MotionEvent.ACTION_MOVE, x + dx, y + dy)
            view.touch(MotionEvent.ACTION_UP, x + dx, y + dy)
        }
        // The text hangs in the window's lower right corner; what the window has besides belongs to the page.
        assertFalse(view.touch(MotionEvent.ACTION_DOWN, 1000f, 230f))
        drag(1370f, 350f, -200f, -96f)
        assertEquals(listOf(HudRect(352, 780, 260, 78)), moved)
        assertEquals(moved.last(), view.infoRect)
        // Over the map it is still the text that the finger takes.
        view.map = HudRect(500, 778, 192, 96)
        drag(1170f, 254f, 40f, 0f)
        assertEquals(HudRect(372, 780, 260, 78), moved.last())
        assertEquals("the map stays, and nothing asks for a reconnect", 0, maps)
        drag(1320f, 160f, -40f, 0f)
        assertEquals("beside the frame it is the map", HudRect(480, 778, 192, 96), view.map)
        assertEquals(2, moved.size)
        // Nothing is shown on the HUD: there is no text to hold.
        view.info = emptyList()
        view.map = start
        assertFalse(view.touch(MotionEvent.ACTION_DOWN, 1210f, 254f))
    }

    // The dot is drawn over the readout's frame, and the map just above the readout is a usual place.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theDotUnderTheReadoutStillResizesTheMap() {
        val view = preview(listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL), HudInfoLine("85 км", HudInfoSeverity.WARNING)))
        view.map = HudRect(456, 762, 192, 96)
        val moved = mutableListOf<HudRect>()
        view.onInfoDrag = { moved += it }
        fun drag(x: Float, y: Float, dx: Float) {
            assertTrue(view.touch(MotionEvent.ACTION_DOWN, x, y))
            view.touch(MotionEvent.ACTION_MOVE, x + dx, y)
            view.touch(MotionEvent.ACTION_UP, x + dx, y)
        }
        drag(1296f, 276f, 40f)
        assertEquals(HudRect(456, 762, 216, 96), view.map)
        assertEquals("the readout stays", 0, moved.size)
        // The finger misses the dot by less than its own width.
        drag(1344f + 14, 276f + 14, -40f)
        assertEquals(HudRect(456, 762, 200, 96), view.map)
        assertEquals(0, moved.size)
        // The rest of the frame is the readout's.
        drag(1312f + 30, 276f + 40, -40f)
        assertEquals(HudRect(456, 762, 200, 96), view.map)
        assertEquals(HudRect(432, 828, 260, 78), moved.last())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aPictureOfTheGlassShowsWhatIsThereWithDiPlaysWindowsWhereTheyAreNow() {
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))
        val view = preview(lines)
        val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        fun fill(on: HudRect, color: Int) = Canvas(glass).drawRect(RectF(on.x.toFloat(), on.y - 720f, on.x + on.width.toFloat(),
            on.y + on.height - 720f), Paint().apply { this.color = color })
        fill(HudRect(20, 728, 200, 24), Color.WHITE) // the street
        fill(HudRect(400, 790, 40, 40), Color.GREEN) // another app's
        fill(start, Color.RED) // the map
        fill(HudRect(664, 880, 44, 26), Color.BLUE) // the readout
        fun shot(map: HudRect? = start, look: HudLook = HudLook.FULL) =
            HudShot(glass, HudShot.Scene(map, look, 100, 50, GeelyHudInfo.DEFAULT, lines))
        assertTrue(shot().street)
        assertFalse("the readout is DiPlay's own", shot().track)
        fun picture(name: String): Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { bitmap ->
            view.draw(Canvas(bitmap))
            System.getenv("DIPLAY_SCREENSHOT_DIR")?.let { folder ->
                java.io.File(java.io.File(folder).apply { mkdirs() }, "glass-$name.png").outputStream()
                    .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        fun Bitmap.at(x: Int, y: Int) = getPixel(x * 2, (y - 720) * 2)
        view.shot = shot()
        view.map = HudRect(300, 772, 96, 48)
        assertEquals("the map alone", Color.BLACK, picture("map-moved").at(20, 800))
        view.infoRect = HudRect(300, 720, 260, 78)
        val moved = picture("moved")
        assertEquals(Color.WHITE, moved.at(100, 740))
        assertEquals(Color.GREEN, moved.at(430, 810))
        assertEquals("the map left its place", Color.BLACK, moved.at(20, 800))
        val left = (0 until 590).flatMap { x -> (0 until moved.height).map { y -> moved.getPixel(x, y) } }.filter { Color.red(it) > Color.green(it) }
        assertTrue("without a trace: ${left.size}", left.isEmpty())
        assertEquals("and is here now", Color.RED, moved.at(340, 800))
        assertTrue("so did the readout", moved.at(684, 892) != Color.BLUE)
        // The picture has no map, or one of another look: a drawn one stands for it.
        for (other in listOf(shot(map = null), shot(look = HudLook.DIM))) {
            view.shot = other
            val drawn = picture("drawn")
            assertEquals(Color.WHITE, drawn.at(100, 740))
            assertTrue(drawn.at(340, 800) != Color.RED)
        }
        // Where MConfig+ writes is told only as long as nothing stands there.
        fun Bitmap.marked(top: Int, bottom: Int) = (top until bottom).any { at(4, it) != Color.BLACK }
        view.map = HudRect(500, 772, 96, 48)
        val strips = picture("strips")
        assertFalse(strips.marked(722, 760))
        assertTrue(strips.marked(862, 904))
        view.shot = null
        val drawing = picture("drawing")
        assertTrue(drawing.marked(722, 760) && drawing.marked(862, 904))
    }

    // On the glass a long track title runs on under the readout, and this window is where the driver looks for that.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun anotherAppsLineIsSeenUnderTheReadoutThatStandsOnIt() {
        val lines = listOf(HudInfoLine("2° ЛЁД", HudInfoSeverity.WARNING), HudInfoLine("88 км", HudInfoSeverity.WARNING))
        val at = GeelyHudInfo.DEFAULT
        val text = hudInfoText(hudInfoPaint(), at, lines)
        val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        Canvas(glass).run {
            drawRect(RectF(12f, 160f, text.right, 172f), Paint().apply { color = Color.BLUE })
            translate(at.x.toFloat(), at.y - 720f)
            drawHudInfo(this, hudInfoPaint(), at.width, at.height, lines)
        }
        val view = preview(lines).apply { shot = HudShot(glass, HudShot.Scene(null, HudLook.FULL, 100, 50, at, lines)) }
        /** How much of the title is seen where the words are, and how much of the words. */
        fun seen(): Pair<Int, Int> = view.drawn().run {
            val there = (text.left.toInt() + 2 until text.right.toInt() - 2).flatMap { x -> (162 until 170).map { y -> getPixel(x * 2, y * 2) } }
            there.count { Color.blue(it) > 200 && Color.red(it) < 100 } to there.count { Color.red(it) > 200 }
        }
        val (title, words) = seen()
        assertTrue("$title $words", title > 100 && words > 20)
        view.infoRect = HudRect(200, 740, at.width, at.height)
        assertEquals("the words have left, and what they covered nobody knows until the next picture", 0 to 0, seen())
        view.infoRect = at
        view.info = emptyList()
        assertEquals("other words than the picture's do not lie over them", 0, seen().second)
    }

    // The street under the free part of the readout's window: told by the text's place, not by the window's.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theStreetIsSeenUnderTheReadoutsEmptyWindow() {
        val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        fun shot(info: HudRect) = HudShot(glass, HudShot.Scene(null, HudLook.FULL, 100, 50, info, listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))))
        val over = HudRect(16, 720, 260, 78)
        for (x in 20 until 200) glass.setPixel(x, 740 - 720, Color.WHITE)
        assertTrue(shot(over).street)
        glass.eraseColor(Color.BLACK)
        val text = hudInfoText(hudInfoPaint(), HudRect(0, 720, 128, 40), listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL)))
        glass.setPixel(text.centerX().toInt(), text.centerY().toInt() - 720, Color.WHITE)
        assertFalse("the readout's own text", shot(HudRect(0, 720, 128, 40)).street)
        assertTrue("another's in the same place", shot(GeelyHudInfo.DEFAULT).street)
    }

    /**
     * The iPhone's picture as a darkened map's window [at] shows it on the glass: red grows to the right on it, green
     * downwards, so a colour tells the place.
     */
    private fun colourOnGlass(at: HudRect, zoom: Int, x: Float, y: Float): Int? {
        val crop = fillCrop(at.width, at.height, 192, 96, 36, 50, zoom)
        val u = (x - at.x - crop.dx) / (at.width * crop.scaleX)
        val v = (y - at.y - crop.dy) / (at.height * crop.scaleY)
        return if (u in 0f..1f && v in 0f..1f && at.toRectF().contains(x, y)) Color.rgb((60 + 190 * u).toInt(), (60 + 190 * v).toInt(), 60) else null
    }

    // The picture of the glass is a second or two old: meanwhile the sliders and the dot would stretch it, and the zoom do nothing.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aDarkenedMapFollowsTheZoomAndTheSizeBeforeTheNextPicture() {
        val at = HudRect(240, 762, 112, 96)
        for (was in listOf(100, 60, 200)) {
            val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
            for (x in 0 until glass.width) for (y in 0 until glass.height) {
                colourOnGlass(at, was, x + 0.5f, y + 720.5f)?.let { glass.setPixel(x, y, it) }
            }
            val view = preview(emptyList(), HudLook.DIM)
            view.full = HudRect(0, 762, 192, 96)
            view.car = 36 to 50
            view.shot = HudShot(glass, HudShot.Scene(at, HudLook.DIM, was, 50, null, null))
            for ((map, zoom) in listOf(at to was, at to 200, at to 50, at.copy(width = 224) to was, at.copy(height = 48) to was,
                HudRect(400, 740, 200, 152) to 130)) {
                view.map = map
                view.zoom = zoom
                val drawn = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
                var seen = 0
                for (x in map.x + 6 until map.x + map.width - 12 step 5) for (y in map.y + 6 until map.y + map.height - 12 step 5) {
                    if (abs(y - HUD_CENTRE_Y) < 3 || abs(x - HUD_CENTRE_X) < 3) continue
                    val expected = colourOnGlass(map, zoom, x + 0.5f, y + 0.5f) ?: continue
                    val got = drawn.getPixel(x * 2 + 1, (y - 720) * 2 + 1)
                    // What was not on the glass yet is black, and mixed with it at the edge: blue is the same all over the picture.
                    if (Color.blue(got) < Color.blue(expected) - 1) continue
                    seen++
                    assertTrue("$was% $at -> $zoom% $map at $x,$y: ${Integer.toHexString(got)} for ${Integer.toHexString(expected)}",
                        abs(Color.red(got) - Color.red(expected)) <= 6 && abs(Color.green(got) - Color.green(expected)) <= 6)
                }
                assertTrue("$was% $at -> $zoom% $map: $seen points", seen >= 20)
            }
        }
    }

    private fun HudPreview.drawn(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private fun HudPreview.drag(x: Float, y: Float, dx: Float, dy: Float) {
        assertTrue(touch(MotionEvent.ACTION_DOWN, x, y))
        touch(MotionEvent.ACTION_MOVE, x + dx, y + dy)
        touch(MotionEvent.ACTION_UP, x + dx, y + dy)
    }

    // The sliders reach past the edge: what is left of the map on the glass is still the iPhone's, not a made-up one.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aMapPartlyOffTheGlassIsStillTheRealOne() {
        for ((at, map) in listOf(HudRect(540, 762, 192, 96) to HudRect(540, 762, 192, 96), HudRect(640, 700, 192, 96) to HudRect(640, 700, 192, 96),
            HudRect(640, 860, 192, 96) to HudRect(300, 762, 192, 96), HudRect(300, 680, 192, 96) to HudRect(320, 762, 192, 96))) {
            val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
            for (x in 0 until glass.width) for (y in 0 until glass.height) {
                colourOnGlass(at, 100, x + 0.5f, y + 720.5f)?.let { glass.setPixel(x, y, it) }
            }
            val view = preview(emptyList(), HudLook.DIM)
            view.full = HudRect(0, 762, 192, 96)
            view.car = 36 to 50
            view.shot = HudShot(glass, HudShot.Scene(at, HudLook.DIM, 100, 50, null, null))
            view.map = map
            val drawn = view.drawn()
            var seen = 0
            for (x in map.x + 6 until map.x + map.width - 12 step 5) for (y in map.y + 6 until map.y + map.height - 12 step 5) {
                fun onGlass(x: Int, y: Int) = onHudGlass(HudRect(x - 2, y - 2, 4, 4))
                if (!onGlass(x, y) || !onGlass(x + at.x - map.x, y + at.y - map.y)) continue
                val expected = colourOnGlass(map, 100, x + 0.5f, y + 0.5f)!!
                val got = drawn.getPixel(x * 2 + 1, (y - 720) * 2 + 1)
                seen++
                assertTrue("$at -> $map at $x,$y: ${Integer.toHexString(got)} for ${Integer.toHexString(expected)}",
                    abs(Color.red(got) - Color.red(expected)) <= 6 && abs(Color.green(got) - Color.green(expected)) <= 6)
            }
            assertTrue("$at -> $map: $seen points", seen >= 20)
        }
        // All of it past the edge: there is no picture of it, and back on the glass the drawn one stands for it.
        val view = preview(emptyList())
        val glass = Bitmap.createBitmap(HUD_GLASS.width, HUD_GLASS.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        view.shot = HudShot(glass, HudShot.Scene(HudRect(1000, 300, 192, 96), HudLook.FULL, 100, 50, null, null))
        view.map = HudRect(300, 762, 192, 96)
        val other = listOf(310 to 770, 480 to 850).map { (x, y) -> view.drawn().getPixel(x * 2, (y - 720) * 2) }
        assertTrue("$other", other.none { it == Color.RED || it == Color.BLACK })
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aMapPastTheEdgeIsToldClearOfTheMiddleLine() {
        val view = preview(emptyList()).apply { grid = true }
        // As high as the middle, where the line lights up.
        val on = view.apply { map = HudRect(536, 762, 192, 96) }.drawn()
        val off = view.apply { map = HudRect(600, 762, 192, 96) }.drawn()
        val text = (0 until view.height).filter { y -> (400 until 1060).any { x -> on.getPixel(x, y) != off.getPixel(x, y) } }
        assertTrue("$text", text.size > 8)
        val line = (HUD_CENTRE_Y - HUD_GLASS.y) * 2
        assertTrue("$text", text.none { abs(it - line) <= 3 })
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theGridIsWhereTheFingerStops() {
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL))
        val view = HudPreview(RuntimeEnvironment.getApplication(), HudLook.FULL, GeelyHudInfo.DEFAULT, lines, mconfig = false).apply {
            map = start
            measure(View.MeasureSpec.makeMeasureSpec(1456, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            layout(0, 0, measuredWidth, measuredHeight)
        }
        // Its lines, in a corner where nothing else is, and the middle ones, which are pink and dashed.
        val drawn = view.drawn()
        fun lit(x: Int, y: Int) = Color.red(drawn.getPixel(x, y)) > 20
        for (x in HUD_GRID_X.filter { it > 400 }) assertTrue("the line at $x", lit(x * 2, 10) && !lit(x * 2 + 6, 10))
        for (y in HUD_GRID_Y.filter { it < 800 }) assertTrue("the line at $y", lit(1430 - 6, (y - 720) * 2) && !lit(1430 - 6, (y - 720) * 2 + 6))
        fun pink(x: Int, y: Int) = drawn.getPixel(x, y).let { Color.red(it) > 60 && Color.green(it) * 4 < Color.red(it) * 3 }
        val (across, down) = (HUD_CENTRE_X * 2) to ((HUD_CENTRE_Y - HUD_GLASS.y) * 2)
        assertTrue((20..40).any { pink(across, it) } && (20..40).none { pink(across - 6, it) || pink(across + 6, it) })
        assertTrue((1000..1020).any { pink(it, down) } && (1000..1020).none { pink(it, down - 10) || pink(it, down + 10) })
        // The finger stops at them: a drag that would end between them without the grid.
        val dx = (20..80).first { dragHud(start, HudGrip.MOVE, it / 2f, 0f, magnet = true) != dragHud(start, HudGrip.MOVE, it / 2f, 0f) }
        view.drag(150f, 180f, dx.toFloat(), 0f)
        assertEquals(dragHud(start, HudGrip.MOVE, dx / 2f, 0f, magnet = true), view.map)
        val back = (-80..-20).first { dragHudInfo(GeelyHudInfo.DEFAULT, it / 2f, 0f, magnet = true) != dragHudInfo(GeelyHudInfo.DEFAULT, it / 2f, 0f) }
        view.drag(1370f, 350f, back.toFloat(), 0f)
        assertEquals(dragHudInfo(GeelyHudInfo.DEFAULT, back / 2f, 0f, magnet = true), view.infoRect)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theReadoutIsDrawnWhereItStandsOnTheGlass() {
        val lines = listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL), HudInfoLine("85 км", HudInfoSeverity.WARNING))
        val view = preview(lines).apply { infoRect = HudRect(300, 730, 260, 78) }
        val drawn = view.drawn()
        // Nothing else here is amber.
        val amber = (0 until drawn.width).flatMap { x -> (0 until drawn.height).filter { y -> drawn.getPixel(x, y) == Color.rgb(255, 179, 0) }.map { x to it } }
        val text = hudInfoText(hudInfoPaint(), view.infoRect, lines)
        fun left(x: Float) = (x - HUD_GLASS.x) * 2
        fun top(y: Float) = (y - HUD_GLASS.y) * 2
        assertTrue("$text", amber.minOf { it.first } in left(text.left).toInt()..left(text.left).toInt() + 8 &&
            amber.maxOf { it.first } in left(text.right).toInt() - 8..left(text.right).toInt())
        assertTrue("$text", amber.minOf { it.second } > top(text.centerY()) && amber.maxOf { it.second } < top(text.bottom))
    }

    // It stands for the iPhone's: the car where the stream has it, and the same part of it in a darkened window.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theDrawnMapHasTheCarWhereTheIphonePutsIt() {
        for ((look, zoom) in listOf(HudLook.FULL to 100, HudLook.DIM to 100, HudLook.DIM to 200, HudLook.DIM to 60)) {
            val map = HudRect(200, 768, 112, 96)
            val view = preview(emptyList(), look)
            view.full = HudRect(0, 762, 192, 96)
            view.car = 30 to 70
            view.map = map
            view.zoom = zoom
            val crop = if (look == HudLook.FULL) PictureCrop(1f, 1f, 0f, 0f) else fillCrop(112, 96, 192, 96, 30, 70, zoom)
            val width = map.width * crop.scaleX
            val height = map.height * crop.scaleY
            val x = map.x + crop.dx + width * 0.3f
            val y = map.y + crop.dy + height * 0.7f
            val drawn = view.drawn()
            // Its disc is white on both sides of the arrow.
            for (side in listOf(-1, 1)) drawn.getPixel(((x + side * minOf(width, height) * 0.09f) * 2).toInt(), ((y - 720) * 2).toInt()).let {
                assertTrue("$look $zoom %: ${Integer.toHexString(it)}", minOf(Color.red(it), Color.green(it), Color.blue(it)) > 230)
            }
        }
    }

    // With no map on the glass the drawing is all that can answer the slider.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun theDrawnMapFollowsTheCutOff() {
        fun lit(look: HudLook, cut: Int): Int {
            val view = preview(emptyList(), look).apply { map = HudRect(200, 768, 192, 80); this.cut = cut }
            val drawn = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            return (410 until 770 step 2).sumOf { x -> (106 until 246 step 2).count { y -> Color.blue(drawn.getPixel(x, y)) > 60 } }
        }
        val cuts = listOf(0, HUD_CUT_DEFAULT, 100).map { lit(HudLook.ROUTE, it) }
        assertEquals("$cuts", cuts.sortedDescending().distinct(), cuts)
        assertTrue("the car stays", cuts.last() > 0)
        assertEquals("only the route has a cut-off", lit(HudLook.DIM, 0), lit(HudLook.DIM, 100))
    }

    // The readout's own window in Settings: the map is not on the HUD.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun withoutTheMapOnlyTheReadoutIsThere() {
        val view = HudPreview(RuntimeEnvironment.getApplication(), HudLook.FULL, GeelyHudInfo.DEFAULT,
            listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL)), mconfig = false, hasMap = false).apply {
            // Where the map would be is of no interest, off the glass included.
            map = HudRect(1000, 300, 192, 96)
            measure(View.MeasureSpec.makeMeasureSpec(1456, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            layout(0, 0, measuredWidth, measuredHeight)
        }
        fun drawn() = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        val away = drawn()
        view.map = start
        assertTrue(drawn().sameAs(away))
        assertFalse(view.touch(MotionEvent.ACTION_DOWN, 100f, 180f))
        var moved: HudRect? = null
        view.onInfoDrag = { moved = it }
        view.grid = false
        assertTrue(view.touch(MotionEvent.ACTION_DOWN, 1370f, 350f))
        view.touch(MotionEvent.ACTION_MOVE, 1170f, 254f)
        view.touch(MotionEvent.ACTION_UP, 1170f, 254f)
        assertEquals(HudRect(352, 780, 260, 78), moved)
    }

    // Sent there over ADB: in this window it could not be seen, and nothing said where it is.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun aReadoutBesideTheGlassIsTold() {
        val view = preview(listOf(HudInfoLine("5°", HudInfoSeverity.NORMAL)))
        fun warned(): Boolean {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            return (400 until 1000).any { x -> Color.red(bitmap.getPixel(x, bitmap.height * 3 / 4 - 4)) > 128 }
        }
        assertFalse(warned())
        view.infoRect = HudRect(452, 300, 260, 78)
        assertTrue(warned())
        view.info = emptyList()
        assertFalse("nothing is shown at all", warned())
    }

    @Test fun besideTheMapTheFingerScrollsThePage() {
        val context = RuntimeEnvironment.getApplication()
        val view = HudPreview(context, HudLook.FULL, HudRect(452, 828, 260, 78), emptyList(), mconfig = true)
        view.map = start
        view.grid = false
        view.measure(View.MeasureSpec.makeMeasureSpec(1456, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertEquals("the glass keeps its shape", 372, view.height)
        val dragged = mutableListOf<HudRect>()
        var drops = 0
        view.onDrag = { dragged += it }
        view.onDrop = { drops++ }
        fun touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(0, 0, action, x, y, 0).let { event ->
            view.dispatchTouchEvent(event).also { event.recycle() }
        }
        assertFalse(touch(MotionEvent.ACTION_DOWN, 1200f, 40f))
        assertTrue(touch(MotionEvent.ACTION_DOWN, 150f, 180f))
        touch(MotionEvent.ACTION_UP, 150f, 180f)
        assertEquals("a touch alone changes nothing", 0, dragged.size + drops)
        touch(MotionEvent.ACTION_DOWN, 150f, 180f)
        touch(MotionEvent.ACTION_MOVE, 152f, 180f)
        touch(MotionEvent.ACTION_MOVE, 310f, 180f)
        touch(MotionEvent.ACTION_UP, 310f, 180f)
        // The view is twice the glass's size: 160 of its pixels are 80 on the HUD.
        assertEquals(listOf(HudRect(80, 762, 192, 96)), dragged)
        assertEquals(dragged.last(), view.map)
        assertEquals(1, drops)

        // A trembling finger is no drag, even beside a line that would pull.
        view.grid = true
        view.map = HudRect(80, 768, 192, 96)
        touch(MotionEvent.ACTION_DOWN, 310f, 180f)
        touch(MotionEvent.ACTION_MOVE, 311f, 181f)
        touch(MotionEvent.ACTION_UP, 311f, 181f)
        assertEquals(HudRect(80, 768, 192, 96), view.map)
        assertEquals(1 to 1, dragged.size to drops)
        view.grid = false
        view.map = HudRect(80, 762, 192, 96)

        // A second finger beside the map, and the first one lifted: the map stays where the first one left it.
        fun fingers(action: Int, vararg at: Pair<Int, Float>) {
            val ids = at.map { (id, _) -> MotionEvent.PointerProperties().also { it.id = id } }.toTypedArray()
            val places = at.map { (_, x) -> MotionEvent.PointerCoords().also { it.x = x; it.y = 180f } }.toTypedArray()
            val event = MotionEvent.obtain(0, 0, action, at.size, ids, places, 0, 0, 1f, 1f, 0, 0, 0, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        fingers(MotionEvent.ACTION_DOWN, 0 to 300f)
        fingers(MotionEvent.ACTION_POINTER_DOWN or second, 0 to 300f, 1 to 1200f)
        fingers(MotionEvent.ACTION_MOVE, 0 to 332f, 1 to 1200f)
        assertEquals(HudRect(96, 762, 192, 96), view.map)
        fingers(MotionEvent.ACTION_POINTER_UP, 0 to 332f, 1 to 1200f)
        assertEquals("dropped", 2, drops)
        fingers(MotionEvent.ACTION_MOVE, 1 to 1240f)
        fingers(MotionEvent.ACTION_UP, 1 to 1240f)
        assertEquals(HudRect(96, 762, 192, 96), view.map)
        assertEquals(2, drops)
        // Taken away by the system: what is on the glass stays.
        fingers(MotionEvent.ACTION_DOWN, 0 to 332f)
        fingers(MotionEvent.ACTION_MOVE, 0 to 364f)
        fingers(MotionEvent.ACTION_CANCEL, 0 to 364f)
        assertEquals(HudRect(112, 762, 192, 96), view.map)
        assertEquals(3, drops)
    }
}
