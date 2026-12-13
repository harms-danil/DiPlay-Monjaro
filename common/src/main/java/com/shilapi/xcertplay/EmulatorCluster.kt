package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Lets the Android emulator stand in for a Geely Monjaro's display 2, so the cluster map window, the HUD
 * map and their test windows can be checked without the car.
 *
 * On: `adb shell setprop debug.diplay.emulate_cluster 1`, plus a second simulated screen so that display 2
 * is 1920x1080, as on the car:
 * `adb shell "settings put global overlay_display_devices '1920x720/160;1920x1080/160'"`.
 * Off: `adb shell setprop debug.diplay.emulate_cluster 0` (a reboot also clears it).
 *
 * The mode works only on an emulator (`ro.kernel.qemu` is 1), so a car never enters it, whatever its
 * properties say. In it DiPlay does not wait for the ECARX DIM SDK or MConfig+, opens the cluster map
 * without an iPhone, never switches the DIM, and draws [TestPattern] under the map until a real stream
 * comes.
 */
internal object EmulatorCluster {
    const val PROPERTY = "debug.diplay.emulate_cluster"
    private const val QEMU_PROPERTY = "ro.kernel.qemu"

    /** Whether DiPlay runs on an emulator that was asked to act as the car's display 2. */
    fun active(): Boolean = active(property(QEMU_PROPERTY), property(PROPERTY))

    internal fun active(qemu: String?, flag: String?): Boolean = qemu?.trim() == "1" && flag?.trim() == "1"

    private fun property(name: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, name, "")?.toString()
    }.getOrNull()

    /**
     * A grid with a ruler in display 2 pixels and the window's own size and place, so a screenshot shows
     * where a window lands and how big it is. [originX] and [originY] are the window's place on display 2.
     */
    class TestPattern(context: Context, private var originX: Int, private var originY: Int,
        private val title: String) : View(context) {
        private val fine = Paint().apply { color = Color.rgb(40, 60, 80); strokeWidth = 1f }
        private val coarse = Paint().apply { color = Color.rgb(70, 110, 150); strokeWidth = 2f }
        private val border = Paint().apply {
            color = Color.rgb(90, 200, 120)
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 190, 230) }
        private val headline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            isFakeBoldText = true
        }

        init { setBackgroundColor(Color.rgb(12, 18, 26)) }

        /** The window moved on display 2 (GEELY_CLUSTER_MAP_LAYOUT): the caption and the ruler follow it. */
        fun moveTo(x: Int, y: Int) {
            if (x == originX && y == originY) return
            originX = x
            originY = y
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            // Lines on display 2's own grid, so they line up across windows.
            for (step in listOf(FINE_STEP to fine, COARSE_STEP to coarse)) {
                val (spacing, paint) = step
                var x = firstLine(originX, spacing)
                while (x < w) { canvas.drawLine(x, 0f, x, h, paint); x += spacing }
                var y = firstLine(originY, spacing)
                while (y < h) { canvas.drawLine(0f, y, w, y, paint); y += spacing }
            }
            label.textSize = (h / 30f).coerceIn(9f, 20f)
            var x = firstLine(originX, COARSE_STEP)
            while (x < w) {
                canvas.drawText("${(originX + x).toInt()}", x + 4f, label.textSize + 2f, label)
                x += COARSE_STEP
            }
            var y = firstLine(originY, COARSE_STEP)
            while (y < h) {
                if (y > label.textSize * 2) canvas.drawText("${(originY + y).toInt()}", 4f, y - 4f, label)
                y += COARSE_STEP
            }
            canvas.drawLine(w / 2, h / 2 - CROSS, w / 2, h / 2 + CROSS, border)
            canvas.drawLine(w / 2 - CROSS, h / 2, w / 2 + CROSS, h / 2, border)
            canvas.drawRect(2f, 2f, w - 2f, h - 2f, border)
            headline.textSize = (h / 12f).coerceIn(10f, 48f)
            val lines = listOf(title, "${width}x$height at $originX,$originY · display 2")
            var baseline = h / 2 - headline.textSize * 0.6f
            for (line in lines) {
                val textWidth = headline.measureText(line)
                if (textWidth < w - 8f) canvas.drawText(line, (w - textWidth) / 2, baseline, headline)
                baseline += headline.textSize * 1.3f
            }
        }

        private fun firstLine(origin: Int, spacing: Float): Float {
            val offset = origin % spacing.toInt()
            return if (offset == 0) 0f else spacing - offset
        }

        private companion object {
            const val FINE_STEP = 40f
            const val COARSE_STEP = 240f
            const val CROSS = 24f
        }
    }
}
