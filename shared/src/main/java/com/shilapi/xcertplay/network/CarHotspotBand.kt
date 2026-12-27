package com.shilapi.xcertplay.network

import android.content.Context

/**
 * Whether the car's own hotspot was on 2.4 GHz in the last CarPlay session. A head unit's reset puts it back there,
 * and CarPlay then kept dropping with nothing on screen to say why. The driver can hide the warning, for a car
 * without 5 GHz; a session on 5 GHz clears both, so a later return to 2.4 GHz is told again.
 */
object CarHotspotBand {
    private const val KEY_SLOW = "band_24_seen"
    private const val KEY_HIDDEN = "band_24_hidden"

    private fun prefs(context: Context) = context.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE)

    /** [reading] as [CarWifiWatch] logs it: "2412(ADB)", "5180(wlan1)"; several access points or "unknown(…)" say nothing. */
    internal fun frequencyMHz(reading: String): Int? =
        Regex("(\\d{4})\\([^,]*\\)").matchEntire(reading)?.groupValues?.get(1)?.toInt()

    /** The last reading of this process, for the menu over CarPlay; null before one. */
    @Volatile var lastFrequencyMHz: Int? = null
        private set

    fun record(context: Context, frequencyMHz: Int) {
        lastFrequencyMHz = frequencyMHz
        val prefs = prefs(context)
        when (CarWifiClientState.band(frequencyMHz)) {
            "2.4GHz" -> if (!prefs.getBoolean(KEY_SLOW, false)) prefs.edit().putBoolean(KEY_SLOW, true).apply()
            "5GHz", "6GHz" -> if (prefs.contains(KEY_SLOW) || prefs.contains(KEY_HIDDEN))
                prefs.edit().remove(KEY_SLOW).remove(KEY_HIDDEN).apply()
        }
    }

    fun warn(context: Context): Boolean = prefs(context).run { getBoolean(KEY_SLOW, false) && !getBoolean(KEY_HIDDEN, false) }

    fun hide(context: Context) = prefs(context).edit().putBoolean(KEY_HIDDEN, true).apply()
}
