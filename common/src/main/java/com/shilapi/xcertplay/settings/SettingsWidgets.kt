package com.shilapi.xcertplay.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.shilapi.xcertplay.host.R
import kotlin.math.roundToInt

object SettingsWidgets {

    private fun TextView.applyTextStyle(context: Context, theme: SettingsTheme, bold: Boolean = false) {
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
        setLineSpacing(theme.dp(context, 3).toFloat(), 1f)
    }

    data class SwitchRowResult(
        val rowView: View,
        val switch: Switch,
    )

    /**
     * Replaces the platform switch (about a 36x14dp track) with a 60x34dp track and a 28dp thumb,
     * so the state reads at arm's length on a head unit.
     */
    fun applyLargeSwitchStyle(switch: Switch, thumbOn: Int, thumbOff: Int, trackOn: Int, trackOff: Int) {
        val density = switch.resources.displayMetrics.density
        fun px(value: Int) = (value * density).roundToInt()
        // Switch stretches the thumb to the full track height, so the inset keeps a margin around it.
        val thumbInset = px(3)
        switch.thumbDrawable = InsetDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(px(28), px(28))
                setColor(Color.WHITE)
            },
            thumbInset,
        )
        switch.trackDrawable = GradientDrawable().apply {
            cornerRadius = px(17).toFloat()
            setSize(px(60), px(34))
            setColor(Color.WHITE)
            // Same 30% track as the platform switch, so the colours match the smaller switches.
            alpha = (0.3f * 255).roundToInt()
        }
        switch.switchMinWidth = px(60)
        switch.showText = false
        switch.thumbTintList = switchStates(thumbOn, thumbOff)
        switch.trackTintList = switchStates(trackOn, trackOff)
    }

    private fun switchStates(on: Int, off: Int) = ColorStateList(
        arrayOf(
            intArrayOf(-android.R.attr.state_enabled),
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(),
        ),
        intArrayOf(ColorUtils.setAlphaComponent(off, 0x61), on, off),
    )

    fun createSwitchRow(
        context: Context,
        label: String,
        description: String,
        checked: Boolean,
        theme: SettingsTheme,
        contentDescription: String = label,
        enabled: Boolean = true,
        labelSizeSp: Float = 18f,
        /** Opens the longer explanation; adds an "i" button before the switch. */
        onDetails: (() -> Unit)? = null,
        detailsDescription: String = "",
        onChanged: (Boolean) -> Unit,
    ): SwitchRowResult {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val switch = Switch(context).apply {
            isChecked = checked
            this.contentDescription = contentDescription
            isEnabled = enabled
            applyLargeSwitchStyle(this, theme.accent, theme.textSecondary, theme.accentTrack, theme.trackOff)
            minHeight = theme.dp(context, 56)
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }

        row.setPadding(0, theme.dp(context, 12), 0, theme.dp(context, 12))
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val labelView = TextView(context).apply {
            text = label
            textSize = labelSizeSp
            setTextColor(theme.textPrimary)
            applyTextStyle(context, theme, bold = true)
        }
        val descView = TextView(context).apply {
            text = description
            textSize = 14f
            setTextColor(theme.textSecondary)
            setPadding(0, theme.dp(context, 6), theme.dp(context, 16), 0)
            applyTextStyle(context, theme)
        }
        textCol.addView(labelView)
        textCol.addView(descView)
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (onDetails != null) {
            val size = detailsButtonSize(context, theme)
            row.addView(createDetailsButton(context, theme, detailsDescription, onDetails),
                LinearLayout.LayoutParams(size, size).apply { marginEnd = theme.dp(context, 8) })
        }
        row.addView(switch)
        // The whole row is the target; the switch stays out of the focus order so D-pad stops once.
        switch.isFocusable = false
        row.isFocusable = true
        row.background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(theme.ripple), null, android.graphics.drawable.ColorDrawable(Color.WHITE))
        row.foreground = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = theme.dp(context, 12).toFloat()
                setStroke(theme.dp(context, 3), theme.focusRing)
            })
        }
        row.setOnClickListener { if (switch.isEnabled) switch.toggle() }
        switch.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                info.isChecked = switch.isChecked
                info.isEnabled = switch.isEnabled
            }
        }

        return SwitchRowResult(row, switch)
    }

    /** As tall as a switch row's minimum, and round: the radius follows the height. */
    fun detailsButtonSize(context: Context, theme: SettingsTheme): Int = theme.dp(context, 56)

    /** The "i" button that opens a longer explanation, on a switch row or after a short note. */
    fun createDetailsButton(context: Context, theme: SettingsTheme, description: String, onClick: () -> Unit) =
        android.widget.ImageButton(context).apply {
            setImageResource(R.drawable.ic_dp_about)
            imageTintList = ColorStateList.valueOf(theme.textSecondary)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(theme.ripple), null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
            contentDescription = description
            setOnClickListener { onClick() }
        }
}
