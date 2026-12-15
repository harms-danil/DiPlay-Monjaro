package com.shilapi.xcertplay

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import android.view.ContextThemeWrapper
import com.shilapi.xcertplay.host.R

internal interface AppAppearanceOwner {
    val currentAppNight: Boolean
}

internal fun Context.appDialogTheme(): Int = if (
    (this as? AppAppearanceOwner)?.currentAppNight ?: resolveAppNightNow()
) {
    R.style.Theme_Xcertplay_Dialog_Dark
} else {
    R.style.Theme_Xcertplay_Dialog_Light
}

internal fun Context.appDialogContext(): Context = ContextThemeWrapper(this, appDialogTheme())

internal fun Context.appDialogBuilder(): AlertDialog.Builder = AlertDialog.Builder(this, appDialogTheme())

internal fun Context.appDialog(): Dialog = Dialog(this, appDialogTheme())

/**
 * The "i" explanation of a setting. The head unit's ROM restyles the stock alert: a title dark on dark, a large
 * message and an all-caps button (2026-12-15 photo). This keeps the alert and sets its text as DiPlay's cards do.
 */
internal fun Context.showDetailsDialog(title: String?, text: String): AlertDialog {
    val dialog = appDialogBuilder().apply { title?.let(::setTitle) }.setMessage(text)
        .setPositiveButton(getString(R.string.close), null).show()
    styleDetailsDialog(dialog, appDialogTheme() == R.style.Theme_Xcertplay_Dialog_Dark)
    return dialog
}

internal fun Context.styleDetailsDialog(dialog: AlertDialog, night: Boolean) {
    val text = if (night) 0xFFE8EEF7.toInt() else 0xFF1B2430.toInt()
    val accent = if (night) 0xFFA6C8FF.toInt() else 0xFF245A9C.toInt()
    // The ROM may also paint its own panel colour: set DiPlay's, rounded like its cards.
    val density = resources.displayMetrics.density
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(
        android.graphics.drawable.GradientDrawable().apply {
            setColor(getColor(if (night) R.color.dialog_background_dark else R.color.dialog_background_light))
            cornerRadius = 16 * density
            setStroke((1 * density).toInt().coerceAtLeast(1), if (night) 0x33FFFFFF else 0x22000000)
        }, (16 * density).toInt()))
    val titleId = resources.getIdentifier("alertTitle", "id", "android")
    if (titleId != 0) dialog.findViewById<TextView>(titleId)?.apply {
        setTextColor(text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    dialog.findViewById<TextView>(android.R.id.message)?.apply {
        setTextColor(text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3f, resources.displayMetrics), 1f)
    }
    listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE).mapNotNull(dialog::getButton).forEach { it.apply {
        isAllCaps = false
        setTextColor(accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    } }
}
