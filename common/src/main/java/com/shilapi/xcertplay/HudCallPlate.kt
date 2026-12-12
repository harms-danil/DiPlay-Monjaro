package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Experiment call_card over the small HUD map: the caller's name on one line, then the call's state or time on
 * its own line, so a long name cannot push the state out. Each line is about a quarter of the window's height.
 */
internal class HudCallPlate(context: Context, windowHeight: Int) : LinearLayout(context) {
    private val lineDip = windowHeight * 0.28f / context.resources.displayMetrics.density
    val name: TextView = line()
    val state: TextView = line()

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(state, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** Shows the call, or hides the plate when there is none. Main thread. */
    fun show(lines: CallCardLines?) {
        name.text = lines?.name
        state.text = lines?.state
        visibility = if (lines == null) View.GONE else View.VISIBLE
    }

    private fun line() = TextView(context).apply {
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, lineDip)
    }
}
