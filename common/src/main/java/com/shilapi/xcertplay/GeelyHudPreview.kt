package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.CornerPathEffect
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.shilapi.xcertplay.host.R
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** The part of display 2 that the windshield shows: the head unit's own HUD task. */
internal val HUD_GLASS = HudRect(0, 720, 728, 186)

/** The steps of the HUD window's place, both ways, and of its size, as the finger moves them. */
internal const val HUD_STEP = 4
internal const val HUD_STEP_SIZE = 8

/** The middle of the glass, and of MConfig+'s free band: 3 pixels over the glass's own. */
internal val HUD_CENTRE_X = HUD_GLASS.x + HUD_GLASS.width / 2
internal val HUD_CENTRE_Y = GeelyClusterMap.HUD_DEFAULT.let { it.y + it.height / 2 }

/**
 * The side of the grid's square cell: four steps of the map both ways (2026-12-31: 28×24 with unlike steps moved the map
 * an uneven number of times per cell). The lines go from the middle; down, the free band and the lower edge lie on them.
 */
internal const val HUD_CELL = 4 * HUD_STEP
internal val HUD_GRID_X = gridLines(HUD_CENTRE_X, HUD_GLASS.x, HUD_GLASS.width)
internal val HUD_GRID_Y = gridLines(HUD_CENTRE_Y, HUD_GLASS.y, HUD_GLASS.height)

private fun gridLines(centre: Int, from: Int, length: Int): List<Int> =
    (centre - (centre - from) / HUD_CELL * HUD_CELL..from + length step HUD_CELL).toList()

internal fun centredAcross(map: HudRect): Boolean = abs(2 * (HUD_CENTRE_X - map.x) - map.width) <= 1
internal fun centredDown(map: HudRect): Boolean = abs(2 * (HUD_CENTRE_Y - map.y) - map.height) <= 1

/** How near a line and the middle pull the map, in display 2 pixels: under a step, or the steps beside them are lost. */
private const val MAGNET = 3

/** Where a map [length] long stops when the finger brought it to [at]: whole steps from the middle, so that it can stand there. */
private fun stop(at: Float, length: Int, centre: Int, magnet: Boolean): Int {
    val middle = centre - length / 2
    fun toLine(edge: Float) = centre + ((edge - centre) / HUD_CELL).roundToInt() * HUD_CELL
    return listOf(middle, toLine(at), toLine(at + length) - length).minByOrNull { abs(at - it) }
        ?.takeIf { magnet && abs(at - it) <= MAGNET } ?: (middle + ((at - middle) / HUD_STEP).roundToInt() * HUD_STEP)
}

/** The finger makes the map no smaller than this. */
private const val DRAG_MIN_SIZE = 48

/** What a finger holds: the map itself, or the dot in its lower right corner. */
internal enum class HudGrip { MOVE, RESIZE }

/** What a touch at [x], [y] takes hold of, [map] and [reach] in the same units; null leaves the touch to the page. */
internal fun hudGrip(map: RectF, x: Float, y: Float, reach: Float): HudGrip? {
    // On a small map the dot takes no more than its own third, so the rest still moves it.
    val inside = map.contains(x, y)
    val nearDot = hypot(x - map.right, y - map.bottom) <= reach
    return when {
        nearDot && (!inside || (x > map.right - map.width() / 3 && y > map.bottom - map.height() / 3)) -> HudGrip.RESIZE
        x in map.left - reach / 2..map.right + reach / 2 && y in map.top - reach / 2..map.bottom + reach / 2 -> HudGrip.MOVE
        else -> null
    }
}

/**
 * [start] after the finger went [dx], [dy] display 2 pixels from where it took hold: in steps, kept on the glass. With
 * [magnet] a moved map goes to the grid's lines and to the middle sooner than to the steps between them.
 */
internal fun dragHud(start: HudRect, grip: HudGrip, dx: Float, dy: Float, magnet: Boolean = false): HudRect {
    fun size(value: Float, from: Int, to: Int): Int {
        val last = to / HUD_STEP_SIZE * HUD_STEP_SIZE
        return ((value / HUD_STEP_SIZE).roundToInt() * HUD_STEP_SIZE).coerceIn(from, last.coerceAtLeast(from))
    }
    val right = HUD_GLASS.x + HUD_GLASS.width
    val bottom = HUD_GLASS.y + HUD_GLASS.height
    return when (grip) {
        HudGrip.MOVE -> {
            // A command or a window from before 1.16 can be larger than the glass, and then its dot is out of reach.
            val width = min(start.width, HUD_GLASS.width / HUD_STEP_SIZE * HUD_STEP_SIZE)
            val height = min(start.height, HUD_GLASS.height / HUD_STEP_SIZE * HUD_STEP_SIZE)
            HudRect(stop(start.x + dx, width, HUD_CENTRE_X, magnet).coerceIn(HUD_GLASS.x, right - width),
                stop(start.y + dy, height, HUD_CENTRE_Y, magnet).coerceIn(HUD_GLASS.y, bottom - height), width, height)
        }
        HudGrip.RESIZE -> start.copy(
            width = size(start.width + dx, min(DRAG_MIN_SIZE, start.width), right - start.x),
            height = size(start.height + dy, min(DRAG_MIN_SIZE, start.height), bottom - start.y))
    }
}

/** What the readout's text may take: two lines of its longest one, "-28° ЛЁД", eight cells wide. */
private const val INFO_WIDTH = 8 * HUD_CELL
private const val INFO_HEIGHT = 54

/** The place in the readout's window [rect] that its text may take: it hangs in the lower right corner. */
internal fun hudInfoPlace(rect: HudRect): HudRect {
    val width = min(rect.width, INFO_WIDTH)
    val height = min(rect.height, INFO_HEIGHT)
    return HudRect(rect.x + rect.width - width, rect.y + rect.height - height, width, height)
}

/**
 * The window of the temperature and the range after the finger moved it [dx], [dy] display 2 pixels from [start]. Its
 * text's corner goes by the steps and the lines; near the left and the upper edge of the glass the window gets smaller,
 * down to [hudInfoPlace], or its free part would keep the text away from them.
 */
internal fun dragHudInfo(start: HudRect, dx: Float, dy: Float, magnet: Boolean = false): HudRect {
    val right = stop(start.x + start.width + dx, 0, HUD_CENTRE_X, magnet)
        .coerceIn(HUD_GLASS.x + INFO_WIDTH, HUD_GLASS.x + HUD_GLASS.width)
    val bottom = stop(start.y + start.height + dy, 0, HUD_CENTRE_Y, magnet)
        .coerceIn(HUD_GLASS.y + INFO_HEIGHT, HUD_GLASS.y + HUD_GLASS.height)
    val width = min(maxOf(start.width, GeelyHudInfo.DEFAULT.width), right - HUD_GLASS.x)
    val height = min(maxOf(start.height, GeelyHudInfo.DEFAULT.height), bottom - HUD_GLASS.y)
    return HudRect(right - width, bottom - height, width, height)
}

/** Whether all of [rect] is on the part of display 2 that the windshield shows. */
internal fun onHudGlass(rect: HudRect): Boolean = rect.x >= HUD_GLASS.x && rect.y >= HUD_GLASS.y &&
    rect.x + rect.width <= HUD_GLASS.x + HUD_GLASS.width && rect.y + rect.height <= HUD_GLASS.y + HUD_GLASS.height

/** Whether any of [rect] is on it: only then can the finger take hold of the map in Settings. */
internal fun touchesHudGlass(rect: HudRect): Boolean = rect.x < HUD_GLASS.x + HUD_GLASS.width && rect.x + rect.width > HUD_GLASS.x &&
    rect.y < HUD_GLASS.y + HUD_GLASS.height && rect.y + rect.height > HUD_GLASS.y

internal fun HudRect.toRectF() = RectF(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

/**
 * The windshield in Settings (2026-12-31 request: moving the map by sliders meant looking up at the glass after
 * every step). With a [shot] it shows what is there now, the map and DiPlay's temperature and range apart from the rest,
 * as the finger moves them. Without one it is a drawing: the map, the readout, and where MConfig+ writes the street and
 * the track. The speed is missing from both: the car draws it itself and nobody has measured where.
 */
@SuppressLint("ViewConstructor")
internal class HudPreview(
    context: Context,
    private val look: HudLook,
    infoRect: HudRect,
    info: List<HudInfoLine>,
    private val mconfig: Boolean,
    /** Without it only the temperature and the range are here to be moved. */
    private val hasMap: Boolean = true,
) : View(context) {
    var map = HUD_GLASS
        set(value) {
            field = value
            invalidate()
        }
    /** The window of the temperature and the range, and what stands in it. */
    var infoRect = infoRect
        set(value) {
            field = value
            invalidate()
        }
    var info = info
        set(value) {
            field = value
            invalidate()
        }
    /** What the apps show on the glass now. */
    var shot: HudShot? = null
        set(value) {
            field = value
            invalidate()
        }
    /** A darkened look's zoom, percent. */
    var zoom = 100
        set(value) {
            field = value
            invalidate()
        }
    /** The cut-off of [HudLook.ROUTE], 0..100. */
    var cut = HUD_CUT_DEFAULT
        set(value) {
            field = value
            invalidate()
        }
    /** A darkened look's brightness, percent. */
    var bright = 100
        set(value) {
            field = value
            invalidate()
        }
    /** The full map's window, whose shape the iPhone's picture has: a darkened look shows a part of it. */
    var full = GeelyClusterMap.HUD_DEFAULT
        set(value) {
            field = value
            invalidate()
        }
    /** Where the iPhone puts the car on its picture, percent from the left and from the top. */
    var car = 50 to 50
        set(value) {
            field = value
            invalidate()
        }
    /** The grid with its middle lines, and the pull of both. */
    var grid = true
        set(value) {
            field = value
            invalidate()
        }
    /** Every step of the finger. */
    var onDrag: (HudRect) -> Unit = {}
    /** Every step of the finger that holds the temperature and the range. */
    var onInfoDrag: (HudRect) -> Unit = {}
    /** The finger is off the map. */
    var onDrop: () -> Unit = {}

    private val palette = DiPlayPalette.DARK
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val infoPaint = hudInfoPaint()
    private val dashes = DashPathEffect(floatArrayOf(6 * density, 5 * density), 0f)
    private val sample = SampleMap()
    private val mapOnView = RectF()
    private val picture = RectF()
    private val infoOnView = RectF()
    private val part = Rect()
    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private var grip: HudGrip? = null
    private var holdsInfo = false
    private var infoStart = infoRect
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var moving = false
    private var finger = 0
    private var start = map
    private var downX = 0f
    private var downY = 0f

    init {
        contentDescription = context.getString(if (hasMap) R.string.settings_hud_window else R.string.settings_hud_info)
    }

    private val scale get() = width.toFloat() / HUD_GLASS.width

    /** [rect] of display 2 on this view. */
    private fun place(rect: RectF, out: RectF) = out.apply {
        set((rect.left - HUD_GLASS.x) * scale, (rect.top - HUD_GLASS.y) * scale,
            (rect.right - HUD_GLASS.x) * scale, (rect.bottom - HUD_GLASS.y) * scale)
    }

    /** Where the iPhone's picture lies in the window [at]: a darkened look keeps its shape and crops it. */
    private fun crop(at: HudRect, zoom: Int) = if (look == HudLook.FULL) PictureCrop(1f, 1f, 0f, 0f)
        else fillCrop(at.width, at.height, full.width, full.height, car.first, car.second, zoom)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, width * HUD_GLASS.height / HUD_GLASS.width)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        if (mconfig) {
            // Its lines lie over and under the free band that the default window takes.
            val band = GeelyClusterMap.HUD_DEFAULT
            strip(canvas, HUD_GLASS.y, band.y, R.string.settings_hud_window_street, shot?.street)
            strip(canvas, band.y + band.height, HUD_GLASS.y + HUD_GLASS.height, R.string.settings_hud_window_track, shot?.track)
        }
        if (grid) {
            line.color = Color.argb(48, 255, 255, 255)
            line.strokeWidth = density
            HUD_GRID_X.forEach { across(canvas, it) }
            HUD_GRID_Y.forEach { down(canvas, it) }
        }
        val shot = shot
        if (shot != null) drawGlass(canvas, shot)
        place(map.toRectF(), mapOnView)
        if (hasMap) {
            canvas.save()
            canvas.clipRect(mapOnView)
            canvas.drawColor(Color.BLACK)
            if (shot == null || !drawMapOf(canvas, shot)) drawSample(canvas)
            canvas.restore()
        }
        // Over the map, as GeelyClusterMap raises it on the glass.
        if (info.isNotEmpty()) {
            canvas.save()
            canvas.translate((infoRect.x - HUD_GLASS.x) * scale, (infoRect.y - HUD_GLASS.y) * scale)
            canvas.scale(scale, scale)
            drawHudInfo(canvas, infoPaint, infoRect.width, infoRect.height, info)
            canvas.restore()
            line.color = Color.argb(150, 255, 255, 255)
            line.strokeWidth = density
            line.pathEffect = dashes
            canvas.drawRect(place(hudInfoPlace(infoRect).toRectF(), infoOnView), line)
            line.pathEffect = null
        }
        if (hasMap) {
            line.color = palette.overlayAccent
            line.strokeWidth = 2 * density
            // A darkened map has no frame on the glass; here it still needs one to be held by.
            line.pathEffect = if (look == HudLook.FULL) null else dashes
            canvas.drawRect(mapOnView, line)
            line.pathEffect = null
        }
        if (grid) {
            // Over the map: they light up when it stands in the middle.
            middleLine(hasMap && centredAcross(map))
            across(canvas, HUD_CENTRE_X)
            middleLine(hasMap && centredDown(map))
            down(canvas, HUD_CENTRE_Y)
            line.pathEffect = null
        }
        fill.color = palette.overlayAccent
        if (hasMap) canvas.drawCircle(mapOnView.right, mapOnView.bottom, DOT_DP * density, fill)
        line.color = Color.argb(90, 255, 255, 255)
        line.strokeWidth = density
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), line)
        // Over the middle line, which would cross it out.
        if (hasMap && !onHudGlass(map)) warn(canvas, R.string.settings_hud_window_off_glass, height * 3 / 8f)
        // Only a command over ADB takes it there; under the map's warning.
        if (info.isNotEmpty() && !onHudGlass(hudInfoPlace(infoRect))) {
            warn(canvas, R.string.settings_hud_window_info_off_glass, height * 3 / 4f)
        }
    }

    private fun warn(canvas: Canvas, message: Int, y: Float) {
        val warning = context.getString(message)
        text.color = palette.overlayPrimaryText
        text.textSize = 16 * density * resources.configuration.fontScale
        text.textAlign = Paint.Align.CENTER
        text.textSize *= min(1f, (width - 16 * density) / text.measureText(warning))
        canvas.drawText(warning, width / 2f, y, text)
    }

    /**
     * The picture of the glass without DiPlay's own windows: black, which does not light up, where they were. A readout that
     * has not moved stays on it: its window has no background, and another app's line that runs under it is seen there too.
     */
    private fun drawGlass(canvas: Canvas, shot: HudShot) {
        canvas.save()
        val stays = shot.scene.info == infoRect && shot.scene.lines == info
        (if (stays) listOfNotNull(shot.scene.map?.toRectF()) else shot.scene.own).forEach { canvas.cut(place(it, picture)) }
        picture.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(shot.glass, null, picture, light)
        canvas.restore()
    }

    /** With a pixel around it, or enlarging the picture leaves a thin line of what was there. */
    @Suppress("DEPRECATION") // clipOutRect is Android 8's.
    private fun Canvas.cut(hole: RectF) = clipRect(hole.apply { inset(-scale, -scale) }, Region.Op.DIFFERENCE)

    /**
     * The map as it stood on the glass, as its present window and zoom show it; what they newly take in is black until the
     * next picture. False if this one has no map, or one of another look.
     */
    private fun drawMapOf(canvas: Canvas, shot: HudShot): Boolean {
        val at = shot.scene.map?.takeIf { shot.scene.look == look } ?: return false
        part.set(at.x - HUD_GLASS.x, at.y - HUD_GLASS.y, at.x - HUD_GLASS.x + at.width, at.y - HUD_GLASS.y + at.height)
        // The picture ends with the glass: of a map past its edge there is only the part that is still on it.
        if (!part.intersect(0, 0, HUD_GLASS.width, HUD_GLASS.height)) return false
        val was = crop(at, shot.scene.zoom)
        val now = crop(map, zoom)
        // How much larger the iPhone's picture has become, and where that takes the part of it that was on the glass.
        val growX = map.width * now.scaleX / (at.width * was.scaleX)
        val growY = map.height * now.scaleY / (at.height * was.scaleY)
        inMap(now.dx + (part.left + HUD_GLASS.x - at.x - was.dx) * growX, now.dy + (part.top + HUD_GLASS.y - at.y - was.dy) * growY,
            part.width() * growX, part.height() * growY)
        canvas.drawBitmap(shot.glass, part, picture, filter)
        return true
    }

    /** Puts [picture] into the map's window, in display 2 pixels from its corner. */
    private fun inMap(x: Float, y: Float, width: Float, height: Float) {
        picture.set(0f, 0f, width * scale, height * scale)
        picture.offset(mapOnView.left + x * scale, mapOnView.top + y * scale)
    }

    private fun drawSample(canvas: Canvas) {
        crop(map, zoom).run { inMap(dx, dy, map.width * scaleX, map.height * scaleY) }
        canvas.clipRect(picture)
        // Darkened as the map itself is, so the cut-off and the brightness show here too.
        val darkened = hudLookMatrix(look, cut, bright)?.let { matrix ->
            canvas.saveLayer(picture, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
        }
        sample.draw(canvas, picture, car.first / 100f, car.second / 100f)
        darkened?.let(canvas::restoreToCount)
    }

    private fun across(canvas: Canvas, x: Int) = ((x - HUD_GLASS.x) * scale).let { canvas.drawLine(it, 0f, it, height.toFloat(), line) }

    private fun down(canvas: Canvas, y: Int) = ((y - HUD_GLASS.y) * scale).let { canvas.drawLine(0f, it, width.toFloat(), it, line) }

    private fun middleLine(met: Boolean) {
        line.color = if (met) MIDDLE else Color.argb(150, Color.red(MIDDLE), Color.green(MIDDLE), Color.blue(MIDDLE))
        line.strokeWidth = (if (met) 3 else 1) * density
        line.pathEffect = if (met) null else dashes
    }

    /** A place where MConfig+ writes, unless the picture has its line there: [seen]. */
    private fun strip(canvas: Canvas, top: Int, bottom: Int, label: Int, seen: Boolean?) {
        if (seen == true) return
        val y = (top - HUD_GLASS.y) * scale
        val end = (bottom - HUD_GLASS.y) * scale
        fill.color = Color.argb(26, 255, 255, 255)
        canvas.drawRect(0f, y, width.toFloat(), end, fill)
        text.color = Color.argb(150, 255, 255, 255)
        text.textSize = HUD_TEXT_SIZE * scale
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(context.getString(label), 12 * scale, (y + end - text.ascent() - text.descent()) / 2, text)
    }

    @SuppressLint("ClickableViewAccessibility") // The map and the readout go by the finger alone.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val held = if (hasMap) hudGrip(place(map.toRectF(), mapOnView), event.x, event.y, 40 * density) else null
                // The readout lies over the map; beside both the finger scrolls the page.
                val reach = if (held == null) 20 * density else 0f
                place(hudInfoPlace(infoRect).toRectF(), infoOnView)
                // The map's dot is drawn over the readout's frame and keeps a place of its own there: as large as a finger
                // needs, but never most of a small frame.
                val dot = (infoOnView.height() / 4).coerceIn(DOT_DP * density, 24 * density)
                val onDot = held == HudGrip.RESIZE && hypot(event.x - mapOnView.right, event.y - mapOnView.bottom) <= dot
                infoOnView.inset(-reach, -reach)
                holdsInfo = info.isNotEmpty() && !onDot && infoOnView.contains(event.x, event.y)
                grip = held.takeUnless { holdsInfo }
                if (held == null && !holdsInfo) return false
                parent?.requestDisallowInterceptTouchEvent(true)
                infoStart = infoRect
                finger = event.getPointerId(0)
                moving = false
                start = map
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val at = event.findPointerIndex(finger)
                if (at < 0) return true
                val dx = event.getX(at) - downX
                val dy = event.getY(at) - downY
                // A finger that only touches the map trembles too: that would already pull it to a line.
                moving = moving || hypot(dx, dy) > slop
                if (moving && holdsInfo) {
                    val next = dragHudInfo(infoStart, dx / scale, dy / scale, grid)
                    if (next != infoRect) {
                        infoRect = next
                        onInfoDrag(next)
                    }
                    return true
                }
                val next = dragHud(start, grip?.takeIf { moving } ?: return true, dx / scale, dy / scale, grid)
                if (next != map) {
                    map = next
                    onDrag(next)
                }
            }
            // A second finger does not take the map over when the first one leaves.
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == finger) drop()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop()
        }
        return true
    }

    private fun drop() {
        val moved = grip != null && map != start
        grip = null
        holdsInfo = false
        if (moved) onDrop()
    }

    private companion object {
        /** The radius of the dot in the map's corner. */
        const val DOT_DP = 9
        val MIDDLE = Color.rgb(255, 128, 171)
    }
}

/** Stands for the iPhone's map on a picture in Settings: streets, a route along them and the car. */
internal class SampleMap {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    /** Over [at], which the caller clips to, with the car at [carX] and [carY] of its width and height. */
    fun draw(canvas: Canvas, at: RectF, carX: Float = 0.5f, carY: Float = 0.62f) {
        fill.color = GROUND
        canvas.drawRect(at, fill)
        val unit = min(at.width(), at.height())
        val x = at.left + at.width() * carX
        val y = at.top + at.height() * carY
        // The street the route turns into, and how much the streets across lean.
        val turn = y - unit * 0.36f
        fun across(from: Float, to: Float) = from - (to - x) * 0.05f
        val block = unit * 0.34f
        fill.color = Color.rgb(34, 62, 52)
        canvas.drawRect(x + block, at.top, x + 2 * block, across(turn, x + block), fill)
        fill.color = Color.rgb(28, 54, 84)
        canvas.drawRect(at.left, across(turn, at.left) + block, x - 2 * block, at.bottom, fill)
        line.color = Color.rgb(58, 65, 77)
        line.strokeWidth = unit * 0.02f
        val wide = (at.width() / block).toInt() + 1
        for (street in -wide..wide) canvas.drawLine(x + street * block, at.top, x + street * block, at.bottom, line)
        val high = (at.height() / block).toInt() + 1
        for (street in -high..high) canvas.drawLine(at.left, across(turn, at.left) + street * block, at.right,
            across(turn, at.right) + street * block, line)
        line.color = Color.rgb(92, 101, 117)
        line.strokeWidth = unit * 0.05f
        canvas.drawLine(x, at.top, x, at.bottom, line)
        canvas.drawLine(at.left, across(turn, at.left), at.right, across(turn, at.right), line)
        path.rewind()
        path.moveTo(x, at.bottom)
        path.lineTo(x, turn)
        path.lineTo(at.right, across(turn, at.right))
        line.pathEffect = CornerPathEffect(unit * 0.12f)
        line.color = Color.rgb(24, 92, 184)
        line.strokeWidth = unit * 0.12f
        canvas.drawPath(path, line)
        line.color = Color.rgb(74, 158, 255)
        line.strokeWidth = unit * 0.08f
        canvas.drawPath(path, line)
        line.pathEffect = null
        fill.color = Color.WHITE
        canvas.drawCircle(x, y, unit * 0.12f, fill)
        fill.color = Color.rgb(36, 116, 224)
        path.rewind()
        path.moveTo(x, y - unit * 0.08f)
        path.lineTo(x + unit * 0.06f, y + unit * 0.06f)
        path.lineTo(x, y + unit * 0.03f)
        path.lineTo(x - unit * 0.06f, y + unit * 0.06f)
        path.close()
        canvas.drawPath(path, fill)
    }

    companion object {
        val GROUND = Color.rgb(30, 35, 43)
    }
}
