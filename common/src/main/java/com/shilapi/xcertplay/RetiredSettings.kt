package com.shilapi.xcertplay

import android.content.Context

/**
 * Settings taken out of DiPlay. 1.5.0: the music and call cards on the dashboard: the car's own cluster skin
 * and HUD show the track and the caller already. Their code stays; a car that had them on has them off once,
 * since no switch is left to turn them off.
 */
internal object RetiredSettings {
    private const val PREFS = "diplay_retired_settings"
    private const val CLUSTER_CARDS_OFF = "cluster_cards_off_1_5"

    fun apply(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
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
}
