package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.host.R
import kotlin.math.abs
import kotlin.math.hypot

/** Where a gesture of the chosen number of fingers is made on the CarPlay screen. */
internal enum class ScreenGestureSlot(val key: String, val title: Int) {
    DOWN("down", R.string.settings_screen_gesture_down),
    UP("up", R.string.settings_screen_gesture_up),
    EDGE_LEFT("edge_left", R.string.settings_screen_gesture_edge_left),
    EDGE_RIGHT("edge_right", R.string.settings_screen_gesture_edge_right),
    LONG_PRESS("long_press", R.string.settings_screen_gesture_long_press),
}

/** What a gesture does. Each reuses what a menu, a key or a setting already does. */
internal enum class ScreenGestureAction(val key: String, val title: Int) {
    OFF("off", R.string.settings_screen_gesture_action_off),
    MENU("menu", R.string.settings_screen_gesture_action_menu),
    DIPLAY_SETTINGS("diplay_settings", R.string.settings_screen_gesture_action_diplay_settings),
    CLUSTER_MAP("cluster_map", R.string.settings_screen_gesture_action_cluster_map),
    SYSTEM_BARS("system_bars", R.string.settings_screen_gesture_action_system_bars),
    FULL_SCREEN("full_screen", R.string.settings_screen_gesture_action_full_screen),
    DIM("dim", R.string.settings_screen_gesture_action_dim),
    DAY_NIGHT("day_night", R.string.settings_screen_gesture_action_day_night),
    SIRI("siri", R.string.settings_screen_gesture_action_siri),
    PLAY_PAUSE("play_pause", R.string.settings_screen_gesture_action_play_pause),
    MUTE("mute", R.string.settings_screen_gesture_action_mute),
    RECONNECT("reconnect", R.string.settings_screen_gesture_action_reconnect),
    CAR_HOME("car_home", R.string.settings_screen_gesture_action_car_home),
    EXIT("exit", R.string.settings_screen_gesture_action_exit),
}

/**
 * Experiment screen_gestures. Off, the gestures do what they always did: down opens the CarPlay menu and up shows
 * the system bars. On, each of the five gestures runs the action chosen for it.
 */
internal object ScreenGestureSettings {
    private const val PREFS = "diplay_screen_gestures"
    private const val ENABLED = "enabled"
    private const val SLOT = "slot."

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
    }

    fun defaultAction(slot: ScreenGestureSlot): ScreenGestureAction = when (slot) {
        ScreenGestureSlot.DOWN -> ScreenGestureAction.MENU
        ScreenGestureSlot.UP -> ScreenGestureAction.SYSTEM_BARS
        else -> ScreenGestureAction.OFF
    }

    fun action(context: Context, slot: ScreenGestureSlot): ScreenGestureAction {
        val saved = prefs(context).getString(SLOT + slot.key, null)
        return ScreenGestureAction.entries.firstOrNull { it.key == saved } ?: defaultAction(slot)
    }

    fun setAction(context: Context, slot: ScreenGestureSlot, action: ScreenGestureAction) {
        prefs(context).edit().putString(SLOT + slot.key, action.key).apply()
    }

    /** What each gesture does now: the chosen actions while the experiment is on, the usual two while it is off. */
    fun actions(context: Context): Map<ScreenGestureSlot, ScreenGestureAction> =
        ScreenGestureSlot.entries.associateWith { slot ->
            if (enabled(context)) action(context, slot) else defaultAction(slot)
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Recognises the five gestures from the fingers' centre. Distances are in pixels; [density] converts the dp below. */
internal object ScreenGestureDetector {
    const val SWIPE_DP = 72f
    const val EDGE_DP = 110f
    const val DIRECTION_RATIO = 1.15f
    const val LONG_PRESS_MILLIS = 700L
    const val LONG_PRESS_SLOP_DP = 24f

    /**
     * A swipe of at least [SWIPE_DP] that is mostly vertical is down or up. One that is mostly horizontal and starts
     * within [EDGE_DP] of the left edge going right is edge_left; from the right edge going left, edge_right.
     * Null while the fingers have not gone far enough. [edges]: horizontal swipes count.
     */
    fun swipe(startX: Float, startY: Float, x: Float, y: Float, width: Float, density: Float, edges: Boolean): ScreenGestureSlot? {
        val dx = x - startX
        val dy = y - startY
        val distance = SWIPE_DP * density
        if (abs(dy) >= distance && abs(dy) >= abs(dx) * DIRECTION_RATIO) {
            return if (dy > 0) ScreenGestureSlot.DOWN else ScreenGestureSlot.UP
        }
        if (edges && abs(dx) >= distance && abs(dx) >= abs(dy) * DIRECTION_RATIO) {
            val edge = EDGE_DP * density
            if (dx > 0 && startX <= edge) return ScreenGestureSlot.EDGE_LEFT
            if (dx < 0 && startX >= width - edge) return ScreenGestureSlot.EDGE_RIGHT
        }
        return null
    }

    /** The fingers moved too far for a long press. */
    fun moved(startX: Float, startY: Float, x: Float, y: Float, density: Float): Boolean =
        hypot(x - startX, y - startY) > LONG_PRESS_SLOP_DP * density
}
