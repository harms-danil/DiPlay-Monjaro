package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.TextureView
import android.view.View
import com.shilapi.xcertplay.host.R

/**
 * How much of the map's background the HUD shows (2026-12-31 request). The iPhone sends the map as one finished
 * picture, so the route is told from the rest by brightness only. Black does not light up on the windshield, so
 * what is darkened here is see-through there. It works on the dark map; on a light one most of it stays.
 */
internal enum class HudLook(val label: Int) {
    FULL(R.string.settings_hud_look_full),
    DIM(R.string.settings_hud_look_dim),
    ROUTE(R.string.settings_hud_look_route),
}

/**
 * A darkened look's picture against one that just fills the window, percent. Under 100 more of the map's sides comes
 * in, and the window's edges left over stay black, which the windshield does not show.
 */
internal val HUD_ZOOMS = (50..250 step 10).toList()

/** A darkened look's window until the driver sets one: narrower than the full map's, in its middle, as tall. */
internal fun narrowHudRect(full: HudRect): HudRect {
    val width = (full.width * 3 / 5 / 8 * 8).coerceAtLeast(16)
    return clampHudRect(full.x + (full.width - width) / 2, full.y, width, full.height)
}

/**
 * How light a darkened look's lines are against the iPhone's own colours, percent (2027-01-02: on the windshield the
 * map without its background was too faint to read).
 */
internal val HUD_BRIGHTS = (50..300 step 10).toList()

/** The default of [hudLookMatrix]'s cut: above a dark map's roads, below the colours of a route. */
internal const val HUD_CUT_DEFAULT = 60

/** From fully dark to fully lit, in shares of the brightness. */
private const val CUT_SOFTNESS = 0.12f
private const val DIM_GAIN = 1.4f

/**
 * The colour matrix of a look, null for the picture as it is. It keeps the colours and turns brightness into
 * opacity over the window's black. Red, green and blue count alike: Apple Maps' route is blue, which the usual
 * luminance weights would take for dark. [cut] is 0..100, higher leaves only brighter lines, for [HudLook.ROUTE].
 * [bright] percent makes the colours lighter or darker; what stays is still told by the iPhone's own brightness.
 */
internal fun hudLookMatrix(look: HudLook, cut: Int, bright: Int = 100): FloatArray? {
    val (gain, offset) = when (look) {
        HudLook.FULL -> return null
        HudLook.DIM -> DIM_GAIN to 0f
        HudLook.ROUTE -> {
            val from = 0.04f + 0.6f * cut.coerceIn(0, 100) / 100f
            1 / CUT_SOFTNESS to -from / CUT_SOFTNESS
        }
    }
    val light = bright.coerceIn(HUD_BRIGHTS.first(), HUD_BRIGHTS.last()) / 100f
    return floatArrayOf(
        light, 0f, 0f, 0f, 0f,
        0f, light, 0f, 0f, 0f,
        0f, 0f, light, 0f, 0f,
        gain / 3, gain / 3, gain / 3, 0f, offset * 255f,
    )
}

internal fun applyHudLook(texture: TextureView, look: HudLook, cut: Int, bright: Int = 100) {
    val matrix = hudLookMatrix(look, cut, bright)
    texture.isOpaque = matrix == null
    texture.setLayerPaint(matrix?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(it) } })
}

/** Fades the HUD map into black at its edges, so on the windshield it has no frame. */
internal class SoftEdges(context: Context) : View(context) {
    private val sides = Paint()
    private val ends = Paint()
    private var side = 0f
    private var end = 0f

    /** A picture smaller than the window leaves [side] pixels free on the left and the right, [end] above and below. */
    fun fit(side: Float, end: Float) {
        if (this.side == side && this.end == end) return
        this.side = side
        this.end = end
        shade()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = shade()

    private fun shade() {
        sides.shader = fade(side, 0f, width - side, 0f, SIDE)
        ends.shader = fade(0f, end, 0f, height - end, END)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(sides)
        canvas.drawPaint(ends)
    }

    private fun fade(x0: Float, y0: Float, x1: Float, y1: Float, share: Float) = LinearGradient(x0, y0, x1, y1,
        intArrayOf(Color.BLACK, Color.TRANSPARENT, Color.TRANSPARENT, Color.BLACK),
        floatArrayOf(0f, share, 1 - share, 1f), Shader.TileMode.CLAMP)

    private companion object {
        const val SIDE = 0.12f
        const val END = 0.16f
    }
}
