package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.widget.FrameLayout
import com.shilapi.xcertplay.airplay.AirPlayInsets
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The cluster map between the round dials of a dashboard app such as mSpeed, instead of over the whole cluster
 * (2026-12-31 request). [width] is the gap at the dials' centre line, where they come closest; above and below it the
 * map widens along their edges. [y] and [height] are its place on the 1920x720 cluster canvas.
 *
 * The default is the place mSpeed 0.15 gives a navigator that stands on the driver display (2027-01-02 request: the
 * map is to sit there as Yandex Navigator does): y 133 to 596, between dials of radius 284.5 centred at 437,360 and
 * 1483,360. The map's window lies over mSpeed, which does not know of it, so the map keeps off what mSpeed draws
 * around that place: the song above it (y 102 to 133), the mileage and the date (y 632) and the song again (y 681)
 * below. A song card in the middle of mSpeed stays under the map.
 */
internal data class DialsWindow(val width: Int, val y: Int, val height: Int) {
    /** The window that holds the map: wider than [width] by a [FLARE] on each side, in the middle of the cluster. */
    val layout: GeelyClusterMap.Layout
        get() = (width + 2 * FLARE).let { GeelyClusterMap.Layout((GeelyClusterMap.CANVAS_WIDTH - it) / 2, y, it, height) }

    /** The dials' centres in the window's own pixels: left x, right x, y. */
    val centres: Triple<Float, Float, Float>
        get() = Triple(FLARE + RIM - RADIUS, width + FLARE - RIM + RADIUS, (GeelyClusterMap.CANVAS_HEIGHT / 2 - y).toFloat())

    /** Where the map begins and ends across its window at the height [at]: at the dials' edges, else at the window's. */
    fun span(at: Float): Pair<Float, Float> {
        val (left, right, middle) = centres
        val reach = sqrt(max(0f, RADIUS * RADIUS - (at - middle) * (at - middle)))
        return max(0f, left + reach) to min(layout.width.toFloat(), right - reach)
    }

    /** Keeps the car and the map's own signs in the gap, off the wider parts above and below the centre line. */
    val safeArea: AirPlayInsets
        get() = (FLARE * 100 / layout.width).let { CarPlayClusterDisplay.VIRTUAL_SAFE_AREA_PERCENT.copy(left = it, right = it) }

    /** The top edge moved, the bottom one kept. */
    fun withTop(top: Int): DialsWindow {
        val bottom = y + height
        val next = top.coerceIn(0, bottom - MIN_HEIGHT)
        return copy(y = next, height = bottom - next)
    }

    /** The bottom edge moved, the top one kept. */
    fun withHeight(next: Int): DialsWindow = copy(height = min(next, GeelyClusterMap.CANVAS_HEIGHT - y))

    companion object {
        /** How far the window reaches past the map's narrowest place, for the map that widens above and below it. */
        const val FLARE = 184
        const val RADIUS = 284.5f
        /** How far the dials stand inside a gap counted in the stream's steps of 8: mSpeed's gap is 477 wide. */
        const val RIM = 1.5f
        /** The map's top in its window: the height goes in steps of 8, and mSpeed's place is 463 high. */
        const val TOP = 1f
        /** The stream against the window: the iPhone draws a little more map than the window's own size would show. */
        const val STREAM_PERCENT = 125
        val DEFAULT = DialsWindow(480, 132, 464)
        const val MIN_WIDTH = 240
        const val MAX_WIDTH = 1000
        const val MIN_HEIGHT = 200

        /** Sizes in the stream's steps of 8, the window kept on the cluster. */
        fun sanitize(width: Int, y: Int, height: Int): DialsWindow {
            val h = height.coerceIn(MIN_HEIGHT, GeelyClusterMap.CANVAS_HEIGHT) / 8 * 8
            return DialsWindow(width.coerceIn(MIN_WIDTH, MAX_WIDTH) / 8 * 8, y.coerceIn(0, GeelyClusterMap.CANVAS_HEIGHT - h), h)
        }
    }
}

/**
 * The zoom of the picture in the map's place between the dials, percent (2027-01-02 request). Under 100 the map and the
 * car on it are smaller and more of the picture's sides comes in; what is left free above and below stays black.
 */
internal val DIALS_ZOOMS = (50..150 step 5).toList()

/**
 * Whether the navigator that guides now draws the car in the middle of its picture and not where the stream asked for
 * it. Yandex Navigator does while it guides a route, and it is the one known by a route without turns (2026-12-15): with
 * the car asked for at 36 %, it stood at 50 % of the picture, and between the dials at 74 % of the map (2027-01-02
 * photo). Without a route Yandex draws the car left of the place asked for, so nothing changes there.
 *
 * A route's turns come after its state, and a navigator that has them sends none for seconds while the route loads or
 * is built again. So a route begins as the last one was: a driver mostly keeps to one navigator, and the picture must
 * not move aside seconds into every route. Then it goes by what it shows: a turn makes it a route with turns for good,
 * [WAIT_MILLIS] without one a route without.
 */
internal class TurnlessRoute(last: Boolean = false) {
    /** What the last route turned out to be, and so far the one that is guided now. */
    var last = last
        private set
    private var since: Long? = null
    private var turned = false

    /** One look at the route; [now] in milliseconds of a clock that only goes forward. */
    fun step(guided: Boolean, turn: Boolean, now: Long): Boolean {
        if (!guided) {
            since = null
            turned = false
            return false
        }
        val start = since ?: now.also { since = it }
        if (turn) turned = true
        if (turned) last = false else if (now - start >= WAIT_MILLIS) last = true
        return last
    }

    companion object {
        const val WAIT_MILLIS = 10_000L
    }
}

/** How the iPhone's picture is put into a map window. */
internal enum class PictureFit {
    /** Over the whole window: the stream was asked for it. */
    STRETCH,
    /** Whole and in its own shape, with black bars. */
    WHOLE,
    /** Over the whole window in its own shape, cut around the car ([fillCrop]). */
    FILL,
}

/**
 * [onHud] and [dials] say what the window is, [hudStream] and [dialsStream] what the stream was asked for: a setting
 * or the key may have changed the window since. [darkened] is a HUD map without its background.
 */
internal fun pictureFit(onHud: Boolean, darkened: Boolean, dials: Boolean, hudStream: Boolean, dialsStream: Boolean): PictureFit = when {
    if (onHud) darkened else dials -> PictureFit.FILL
    onHud != hudStream || (!onHud && dialsStream) -> PictureFit.WHOLE
    else -> PictureFit.STRETCH
}

/** How a picture stretched over a view is scaled and moved: x' = [scaleX]·x + [dx], and so for y. */
internal data class PictureCrop(val scaleX: Float, val scaleY: Float, val dx: Float, val dy: Float)

/**
 * Fills a [width]×[height] view with a [streamWidth]×[streamHeight] picture, its shape kept and what does not fit cut
 * off. The car, at [markerX] and [markerY] percent of the picture, stays as near the middle as the picture allows.
 * [zoom] percent enlarges the picture further, around the car, or makes it smaller: a side that is then shorter than the
 * window's stands in its middle.
 */
internal fun fillCrop(width: Int, height: Int, streamWidth: Int, streamHeight: Int, markerX: Int, markerY: Int,
    zoom: Int = 100): PictureCrop {
    if (width <= 0 || height <= 0 || streamWidth <= 0 || streamHeight <= 0) return PictureCrop(1f, 1f, 0f, 0f)
    val ratio = (streamWidth.toFloat() / streamHeight) / (width.toFloat() / height)
    val scaleX = max(1f, ratio) * zoom / 100f
    val scaleY = max(1f, 1 / ratio) * zoom / 100f
    fun move(size: Int, scale: Float, marker: Int) =
        if (scale <= 1) size * (1 - scale) / 2 else (size * (0.5f - scale * marker / 100f)).coerceIn(size * (1 - scale), 0f)
    return PictureCrop(scaleX, scaleY, move(width, scaleX, markerX), move(height, scaleY, markerY))
}

/** The map window's root: black under the map, and with [dials] see-through where the dials are. */
internal class MapFrame(context: Context) : FrameLayout(context) {
    var dials: DialsWindow? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val around = DialsCut()

    init { setBackgroundColor(Color.BLACK) }

    // The background makes the framework call draw(), so the black is cut out together with the map.
    override fun draw(canvas: Canvas) {
        val cut = dials ?: return super.draw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val saved = canvas.saveLayer(0f, 0f, w, h, null)
        super.draw(canvas)
        around.erase(canvas, w, cut)
        canvas.restoreToCount(saved)
    }
}

/** Takes what is not the map out of a window between the dials: the dials themselves and the line above the map's top. */
private class DialsCut {
    private val eraser = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }

    /** On a layer of its own, whose corner is the window's, [w] wide. */
    fun erase(canvas: Canvas, w: Float, dials: DialsWindow) {
        val (left, right, middle) = dials.centres
        canvas.drawCircle(left, middle, DialsWindow.RADIUS, eraser)
        canvas.drawCircle(right, middle, DialsWindow.RADIUS, eraser)
        canvas.drawRect(0f, 0f, w, DialsWindow.TOP, eraser)
    }
}

/**
 * How the cluster looks with the map in [map], for the choice in Settings: under the readings the car itself draws, or,
 * with [between], in the gap of [dials] of a dashboard app. A drawing, [width] pixels wide: that the car's readings lie
 * over the map is true, their shape and place are made up.
 */
internal class ClusterPicture(private val map: GeelyClusterMap.Layout, private val dials: DialsWindow,
    private val between: Boolean, private val width: Int) : Drawable() {
    private val wide = GeelyClusterMap.CANVAS_WIDTH.toFloat()
    private val high = GeelyClusterMap.CANVAS_HEIGHT.toFloat()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val digits = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 136f
        typeface = Typeface.DEFAULT_BOLD
    }
    private val sample = SampleMap()
    private val around = DialsCut()
    private val card = RectF(0f, 0f, wide, high)
    private val edge = Path().apply { addRoundRect(card, CORNER, CORNER, Path.Direction.CW) }
    /**
     * The picture as it was drawn for the size it has. It is drawn off the screen: on the head unit the screen's own
     * canvas showed the whole cluster's map as rows of dots on black (2027-01-02 photo).
     */
    private var drawn: Bitmap? = null

    override fun getIntrinsicWidth() = width
    override fun getIntrinsicHeight() = width * GeelyClusterMap.CANVAS_HEIGHT / GeelyClusterMap.CANVAS_WIDTH

    override fun draw(canvas: Canvas) {
        val area = bounds
        if (area.isEmpty) return
        val picture = drawn?.takeIf { it.width == area.width() && it.height == area.height() }
            ?: Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888).also {
                render(Canvas(it))
                drawn = it
            }
        canvas.drawBitmap(picture, area.left.toFloat(), area.top.toFloat(), null)
    }

    private fun render(canvas: Canvas) {
        val saved = canvas.save()
        canvas.scale(canvas.width / wide, canvas.height / high)
        val clipped = canvas.save()
        canvas.clipPath(edge)
        if (between) {
            fade(canvas, 0f, high, Color.rgb(58, 88, 130), Color.rgb(26, 40, 64))
            drawMap(canvas)
            // After the map: their rims lie on its edge.
            val gap = dials.layout
            val (left, right, middle) = dials.centres
            drawDial(canvas, gap.x + left, gap.y + middle, RPM_SHARE, RPM)
            drawDial(canvas, gap.x + right, gap.y + middle, SPEED_SHARE, SPEED)
        } else {
            canvas.drawColor(Color.BLACK)
            drawMap(canvas)
            fade(canvas, high - 200, high, Color.TRANSPARENT, Color.argb(235, 8, 12, 20))
            drawReading(canvas, 300f, RPM_SHARE, RPM)
            drawReading(canvas, wide - 300, SPEED_SHARE, SPEED)
        }
        canvas.restoreToCount(clipped)
        line.color = Color.argb(70, 255, 255, 255)
        line.strokeWidth = 8f
        canvas.drawRoundRect(card, CORNER, CORNER, line)
        canvas.restoreToCount(saved)
    }

    private fun fade(canvas: Canvas, top: Float, bottom: Float, from: Int, to: Int) {
        fill.shader = LinearGradient(0f, top, 0f, bottom, from, to, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, top, wide, bottom, fill)
        fill.shader = null
    }

    /** One of the car's own readings over the map: a low arc at the bottom with the number in it. */
    private fun drawReading(canvas: Canvas, x: Float, share: Float, value: String) {
        val y = high - 50
        drawScale(canvas, RectF(x - 190, y - 190, x + 190, y + 190), from = 180f, sweep = 180f, share)
        canvas.drawText(value, x, y, digits)
    }

    private fun drawScale(canvas: Canvas, at: RectF, from: Float, sweep: Float, share: Float) {
        line.strokeWidth = 36f
        line.color = Color.argb(70, 255, 255, 255)
        canvas.drawArc(at, from, sweep, false, line)
        line.color = Color.rgb(96, 196, 255)
        canvas.drawArc(at, from, sweep * share, false, line)
    }

    private fun drawMap(canvas: Canvas) {
        val saved = canvas.save()
        canvas.translate(map.x.toFloat(), map.y.toFloat())
        val at = RectF(0f, 0f, map.width.toFloat(), map.height.toFloat())
        if (between) {
            val layer = canvas.saveLayer(at, null)
            sample.draw(canvas, at)
            around.erase(canvas, at.width(), dials)
            canvas.restoreToCount(layer)
            // The map's upper and lower edge; at the sides the dials' rims end it.
            line.color = RIM
            line.strokeWidth = 8f
            for (y in listOf(DialsWindow.TOP, at.height())) dials.span(y).let { (from, to) -> canvas.drawLine(from, y, to, y, line) }
        } else {
            canvas.clipRect(at)
            sample.draw(canvas, at)
        }
        canvas.restoreToCount(saved)
    }

    private fun drawDial(canvas: Canvas, x: Float, y: Float, share: Float, value: String) {
        val radius = DialsWindow.RADIUS
        fill.shader = RadialGradient(x, y, radius, intArrayOf(Color.rgb(24, 40, 66), Color.rgb(34, 56, 90), Color.rgb(74, 116, 168)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, radius, fill)
        fill.shader = null
        line.color = RIM
        line.strokeWidth = 10f
        canvas.drawCircle(x, y, radius - 5, line)
        drawScale(canvas, RectF(x - 215, y - 215, x + 215, y + 215), from = 150f, sweep = 240f, share)
        fill.color = Color.rgb(13, 20, 33)
        canvas.drawCircle(x, y, 150f, fill)
        canvas.drawText(value, x, y - (digits.ascent() + digits.descent()) / 2, digits)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val CORNER = 64f
        const val RPM = "2"
        const val RPM_SHARE = 0.3f
        const val SPEED = "60"
        const val SPEED_SHARE = 0.4f
        val RIM = Color.rgb(176, 208, 240)
    }
}
