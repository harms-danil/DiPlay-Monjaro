package com.shilapi.xcertplay

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Puts each extra display's number on that display for a few seconds, so the driver can see which
 * physical screen is which. On the Monjaro every extra display is called "HDMI", so the numbers are
 * the only way to tell the passenger screen from the others. On a Geely cluster the number is drawn
 * twice: on the dashboard part and below row [DisplayCheck.HUD_TOP_ON_CLUSTER], where DiPlay draws
 * the HUD picture, so the HUD shows whether that part reaches it.
 *
 * Nothing is switched on the cluster: the Monjaro shows display 2 only while its map mode is on, so
 * the number reaches the cluster then, and the card says so.
 */
internal class DisplayNumbers(private val context: Context, private val onHidden: () -> Unit = {}) {

    /** One number to show: the display, and the row below which the HUD part starts (or null). */
    data class Target(val id: Int, val hudTop: Int?)

    private val handler = Handler(Looper.getMainLooper())
    private val closers = mutableListOf<() -> Unit>()
    private val hide = Runnable { dismiss(); onHidden() }

    /** Shows the numbers and returns the displays that got one. Call on the main thread. */
    fun show(result: DisplayCheck.Result): List<Int> {
        dismiss()
        val manager = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        val done = mutableListOf<Int>()
        for (target in targets(result)) {
            val display = manager.getDisplay(target.id) ?: continue
            // The overlay window is how DiPlay draws on the Monjaro's cluster (GeelyClusterMap); a
            // presentation is the fallback without the overlay permission.
            val close = overlay(display, target) ?: presentation(display, target)
            if (close != null) {
                closers += close
                done += target.id
            }
        }
        if (done.isNotEmpty()) handler.postDelayed(hide, SHOW_MILLIS)
        return done
    }

    fun dismiss() {
        handler.removeCallbacks(hide)
        for (close in closers) runCatching { close() }
        closers.clear()
    }

    private fun overlay(display: Display, target: Target): (() -> Unit)? {
        if (!Settings.canDrawOverlays(context)) return null
        return runCatching {
            val windowContext = GeelyClusterMap.windowContext(context.applicationContext, display)
            val windows = windowContext.getSystemService(WindowManager::class.java) ?: error("no window manager")
            val metrics = DisplayMetrics().also { display.getRealMetrics(it) }
            val view = numbers(windowContext, target, metrics.heightPixels)
            windows.addView(view, GeelyClusterMap.windowParams(0, 0, metrics.widthPixels, metrics.heightPixels,
                touchable = false))
            val close: () -> Unit = { windows.removeViewImmediate(view) }
            close
        }.onFailure { Log.w(TAG, "display ${target.id}: number window not added", it) }.getOrNull()
    }

    private fun presentation(display: Display, target: Target): (() -> Unit)? {
        val presentation = NumberPresentation(context, display, target)
        return runCatching { presentation.show() }
            .onFailure { Log.w(TAG, "display ${target.id}: number not shown", it) }
            .map { val close: () -> Unit = { presentation.dismiss() }; close }
            .getOrNull()
    }

    private class NumberPresentation(context: Context, display: Display, private val target: Target) :
        Presentation(context, display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            // The presentation theme brings an opaque window; keep the display's picture visible as with the overlay.
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setContentView(numbers(context, target, context.resources.displayMetrics.heightPixels))
        }
    }

    companion object {
        private const val TAG = "DiPlay-Display"
        const val SHOW_MILLIS = 10_000L

        /**
         * The number over whatever the display shows: the background stays clear so a cluster map, HUD
         * window or dashboard under it stays readable. On the Geely cluster also "HUD n" below the HUD's top row.
         */
        private fun numbers(context: Context, target: Target, height: Int): FrameLayout {
            val root = FrameLayout(context)
            val hudTop = target.hudTop?.takeIf { it in 1 until height }
            val top = hudTop ?: height
            root.addView(number(context, target.id.toString(), top), FrameLayout.LayoutParams(-1, top))
            if (hudTop != null) {
                root.addView(number(context, "HUD ${target.id}", height - hudTop),
                    FrameLayout.LayoutParams(-1, height - hudTop).apply { topMargin = hudTop })
            }
            return root
        }

        private fun number(context: Context, text: String, space: Int) = TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(Color.YELLOW)
            typeface = Typeface.DEFAULT_BOLD
            // 60 % of the band it fills, given in dp so the source rule on pixel sizes holds.
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, space * 0.6f / context.resources.displayMetrics.density)
            // A dark halo keeps the yellow readable over a light map.
            setShadowLayer(space * 0.04f, 0f, 0f, Color.BLACK)
        }

        /** Every extra display apps can draw on; the Geely cluster also gets its HUD part. */
        fun targets(result: DisplayCheck.Result): List<Target> = result.screens
            .filter { it.visibleToApps }
            .mapNotNull { target(it, result.geely) }

        /** The number a display gets, whether or not apps can draw on it; null for the main display. */
        fun target(screen: DisplayCheck.Screen, geely: Boolean): Target? {
            val id = screen.id?.takeIf { it != Display.DEFAULT_DISPLAY } ?: return null
            val cluster = geely && id == DisplayCheck.CLUSTER_DISPLAY_ID &&
                DisplayCheck.roleOf(screen, geely) == DisplayCheck.Role.CLUSTER
            return Target(id, DisplayCheck.HUD_TOP_ON_CLUSTER.takeIf { cluster && screen.height > it })
        }
    }
}
