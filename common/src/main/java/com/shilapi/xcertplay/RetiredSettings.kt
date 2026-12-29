package com.shilapi.xcertplay

import android.content.Context
import android.content.SharedPreferences

/**
 * Settings taken out of DiPlay. 1.5.0: the music and call cards on the dashboard: the car's own cluster skin
 * and HUD show the track and the caller already. Their code stays; a car that had them on has them off once,
 * since no switch is left to turn them off.
 *
 * After 1.6.2: "Keep the home-screen map in sync with the dashboard" under the centre-screen card. Off, it only
 * hid the card, so it repeated the card's own switch (2026-12-15: a driver could not tell the two apart).
 * A car that had it off has the card off once instead, which shows the same as before.
 *
 * 1.13.0: the HUD map's scale and the car's place on it, saved as they were by default until then.
 */
internal object RetiredSettings {
    private const val PREFS = "diplay_retired_settings"
    private const val CLUSTER_CARDS_OFF = "cluster_cards_off_1_5"
    private const val CENTER_MAP_FOLLOWS_MERGED = "center_map_follows_merged"
    private const val HUD_DEFAULTS = "hud_defaults_1_13"

    fun apply(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mergeCenterMapFollows(context, prefs)
        if (!prefs.getBoolean(HUD_DEFAULTS, false)) {
            GeelyClusterMap.forgetOldHudDefaults(context)
            prefs.edit().putBoolean(HUD_DEFAULTS, true).apply()
        }
        if (prefs.getBoolean(CLUSTER_CARDS_OFF, false)) return
        if (ClusterMusicSettings.enabled(context)) {
            ClusterMusicSettings.saveEnabled(context, false)
            ExperimentLog.event(context, ExperimentKeys.CLUSTER_MUSIC, "retired: turned off with the setting")
        }
        if (CallCardSettings.enabled(context)) {
            CallCardSettings.setEnabled(context, false)
            ExperimentLog.event(context, ExperimentKeys.CALL_CARD, "retired: turned off with the setting")
        }
        prefs.edit().putBoolean(CLUSTER_CARDS_OFF, true).apply()
    }

    private fun mergeCenterMapFollows(context: Context, prefs: SharedPreferences) {
        if (prefs.getBoolean(CENTER_MAP_FOLLOWS_MERGED, false)) return
        if (!AirPlayPersistence.loadCenterMapFollowsDashboard(context)) {
            AirPlayPersistence.saveCenterMapOverlay(context, false)
            AirPlayPersistence.saveCenterMapFollowsDashboard(context, true)
        }
        prefs.edit().putBoolean(CENTER_MAP_FOLLOWS_MERGED, true).apply()
    }
}
