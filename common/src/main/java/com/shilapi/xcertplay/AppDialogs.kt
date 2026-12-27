package com.shilapi.xcertplay

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import android.view.ContextThemeWrapper
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnNextLayout
import com.shilapi.xcertplay.host.R

internal interface AppAppearanceOwner {
    val currentAppNight: Boolean
}

/** A screen that hides system bars: which ones it wants hidden now, whatever the system shows at the moment. */
internal interface SystemBarsOwner {
    /** [WindowInsetsCompat.Type] bits, 0 for none. */
    val hiddenSystemBars: Int
    fun applyFullscreenMode()
}

internal fun Context.appDialogTheme(): Int = if (
    (this as? AppAppearanceOwner)?.currentAppNight ?: resolveAppNightNow()
) {
    R.style.Theme_Xcertplay_Dialog_Dark
} else {
    R.style.Theme_Xcertplay_Dialog_Light
}

internal fun Context.appDialogContext(): Context = ContextThemeWrapper(this, appDialogTheme())

internal fun Context.appDialogBuilder(theme: Int = appDialogTheme()): AlertDialog.Builder =
    object : AlertDialog.Builder(this, theme) {
        override fun create(): AlertDialog = super.create().also { it.keepSystemBarsOf(this@appDialogBuilder) }
    }

internal fun Context.appDialog(): Dialog = object : Dialog(this, appDialogTheme()) {
    // Not on creation: the caller may still ask for window features, which must come before the window's views.
    override fun show() {
        keepSystemBarsOf(this@appDialog)
        super.show()
    }
}

/**
 * A dialog is a window of its own: without this it brings back the bars its screen hides, and the whole screen
 * under it moves down by the status bar (car, 2026-12-24). A bar the screen shows stays as it is.
 */
internal fun Dialog.keepSystemBarsOf(owner: Context) {
    val screen = generateSequence(owner) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? SystemBarsOwner }
    val hidden = screen?.hiddenSystemBars ?: 0
    val dialog = window ?: return
    if (screen == null || hidden == 0) return
    // A foreign window, such as a permission request, clears the screen's flags until it has the focus again.
    screen.applyFullscreenMode()
    WindowInsetsControllerCompat(dialog, dialog.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(hidden)
    }
    // The system learns this with the first layout, but gives a new window the focus before it, and in between it
    // brings the bars back and clears the screen's own flags. So the dialog takes the focus only once laid out.
    dialog.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    dialog.decorView.doOnNextLayout {
        dialog.attributes = dialog.attributes.apply {
            flags = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            // show() gave this bit to the window only once, and new attributes drop it: the keyboard opens by it.
            softInputMode = softInputMode or WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION
        }
    }
}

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
        // Some explanations hold commands to enter in another app: copying beats retyping them.
        setTextIsSelectable(true)
    }
    listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE).mapNotNull(dialog::getButton).forEach { it.apply {
        isAllCaps = false
        setTextColor(accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    } }
}
