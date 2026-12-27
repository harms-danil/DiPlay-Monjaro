package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R

/**
 * What the settings swipe opens over CarPlay (2026-12-27 request): the few things wanted while driving, as large
 * buttons that apply at once. The old menu there was a copy of the settings that a save applied by reconnecting.
 * CarPlay keeps running under it: unlike the parameters screen, it holds no connection work back.
 */
@SuppressLint("ViewConstructor")
internal class QuickMenu(context: Context, private val palette: DiPlayPalette, private val actions: Actions) :
    FrameLayout(context) {

    /** [mapPlaces] is empty, and the nullable actions null, where this car or session does not have them. */
    class Actions(
        val status: String,
        val mapPlaces: List<GeelyClusterMap.Place>,
        val mapPlace: GeelyClusterMap.Place,
        val moveMap: (GeelyClusterMap.Place) -> Unit,
        val sidePanelShown: Boolean,
        val sidePanel: (() -> Unit)?,
        val dimmed: Boolean,
        val dim: () -> Unit,
        val night: Boolean,
        val dayNight: () -> Unit,
        val fullScreen: Boolean,
        val toggleFullScreen: (() -> Unit)?,
        val reconnect: () -> Unit,
        val settings: () -> Unit,
        val disconnect: () -> Unit,
        val close: () -> Unit,
    )

    init {
        setBackgroundColor(SCRIM)
        contentDescription = context.getString(R.string.quick_menu_title)
        setOnClickListener { actions.close() }
        // Clickable is focusable too: a knob would stop on the whole screen and never reach the buttons.
        isFocusable = false
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(PADDING_DP), dp(PADDING_DP), dp(PADDING_DP), dp(PADDING_DP))
        }
        content.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(context.getString(R.string.quick_menu_title), 20f, palette.overlayPrimaryText, bold = true))
                addView(text(actions.status, 15f, palette.overlaySecondaryText).apply { tag = STATUS_TAG })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button(R.string.disconnect, DiPlayButtonKind.TONAL_DANGER, actions.disconnect).apply {
                contentDescription = context.getString(R.string.quick_menu_disconnect)
            }, LinearLayout.LayoutParams(-2, dp(BUTTON_DP)).apply { marginStart = dp(GAP_DP) })
            addView(button(R.string.close, DiPlayButtonKind.SECONDARY, actions.close),
                LinearLayout.LayoutParams(-2, dp(BUTTON_DP)).apply { marginStart = dp(GAP_DP) })
        })
        if (actions.mapPlaces.isNotEmpty()) {
            content.addView(text(context.getString(R.string.quick_menu_map), 15f, palette.overlaySecondaryText),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(GAP_DP) })
            addRow(content, actions.mapPlaces.map { place ->
                button(when (place) {
                    GeelyClusterMap.Place.HUD -> R.string.quick_menu_map_hud
                    GeelyClusterMap.Place.CLUSTER -> R.string.quick_menu_map_cluster
                    GeelyClusterMap.Place.OFF -> R.string.quick_menu_map_off
                }, if (place == actions.mapPlace) DiPlayButtonKind.PRIMARY else DiPlayButtonKind.SECONDARY) {
                    actions.moveMap(place)
                }.apply { isSelected = place == actions.mapPlace }
            }, topGapDp = GAP_DP / 2)
        }
        val picture = listOfNotNull(
            button(if (actions.dimmed) R.string.quick_menu_dim_off else R.string.quick_menu_dim, DiPlayButtonKind.SECONDARY, actions.dim),
            button(if (actions.night) R.string.quick_menu_day else R.string.quick_menu_night, DiPlayButtonKind.SECONDARY, actions.dayNight),
            actions.sidePanel?.let {
                button(if (actions.sidePanelShown) R.string.side_panel_full_screen else R.string.side_panel_show,
                    DiPlayButtonKind.SECONDARY, it)
            },
        )
        val session = listOfNotNull(
            actions.toggleFullScreen?.let {
                button(R.string.quick_menu_full_screen, if (actions.fullScreen) DiPlayButtonKind.PRIMARY
                    else DiPlayButtonKind.SECONDARY, it).apply { isSelected = actions.fullScreen }
            },
            button(R.string.quick_menu_reconnect, DiPlayButtonKind.SECONDARY, actions.reconnect),
            button(R.string.quick_menu_settings, DiPlayButtonKind.SECONDARY, actions.settings),
        )
        val rows = if (resources.configuration.screenWidthDp >= WIDE_DP) listOf(picture, session)
            else (picture + session).chunked(2)
        rows.forEach { addRow(content, it, GAP_DP) }
        addView(ScrollView(context).apply {
            background = GradientDrawable().apply {
                setColor(palette.overlayBackground)
                cornerRadius = dp(RADIUS_DP).toFloat()
                setStroke(dp(1), palette.outline)
            }
            clipToOutline = true
            isClickable = true // a press between the buttons does not close the menu
            isFocusable = false
            addView(content)
        }, LayoutParams(-1, -2, Gravity.CENTER))
    }

    /** For a knob or a remote: the button named [text], or the first one of the map or the picture. */
    fun focusButton(text: CharSequence?) {
        val buttons = descendants(this).filterIsInstance<DiPlayButton>().toList()
        (buttons.firstOrNull { it.text == text } ?: buttons.getOrNull(HEADER_BUTTONS))?.requestFocus()
    }

    fun focusedButton(): CharSequence? = (findFocus() as? DiPlayButton)?.text

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is android.view.ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val panel = getChildAt(0)
        val margin = dp(MARGIN_DP)
        val width = minOf(dp(MAX_WIDTH_DP), (MeasureSpec.getSize(widthMeasureSpec) - margin * 2).coerceAtLeast(1))
        panel.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        panel.layoutParams.width = width
        panel.layoutParams.height = minOf(panel.measuredHeight,
            (MeasureSpec.getSize(heightMeasureSpec) - margin * 2).coerceAtLeast(1))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun addRow(content: LinearLayout, buttons: List<View>, topGapDp: Int) {
        content.addView(LinearLayout(context).apply {
            buttons.forEachIndexed { index, button ->
                addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (index > 0) marginStart = dp(GAP_DP)
                })
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(topGapDp) })
    }

    private fun button(title: Int, kind: DiPlayButtonKind, click: () -> Unit) = DiPlayButton(context).apply {
        text = context.getString(title)
        textSize = 17f
        minHeight = dp(BUTTON_DP)
        minimumHeight = dp(BUTTON_DP)
        setPadding(dp(GAP_DP), 0, dp(GAP_DP), 0)
        style(kind, palette, overlay = true)
        setOnClickListener { click() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val HEADER_BUTTONS = 2
        const val STATUS_TAG = "quick_menu_status"
        private const val SCRIM = 0x99000000.toInt()
        private const val MAX_WIDTH_DP = 860
        private const val WIDE_DP = 640
        private const val MARGIN_DP = 16
        private const val PADDING_DP = 16
        private const val GAP_DP = 10
        private const val BUTTON_DP = 52
        private const val RADIUS_DP = 28
    }
}
