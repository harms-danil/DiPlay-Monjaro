package com.shilapi.xcertplay.setup

import android.content.Context
import com.shilapi.xcertplay.host.R

/**
 * The car DiPlay runs in. The driver may choose it; until then DiPlay guesses from the head unit.
 * It decides what the CarPlay car button shows, the steps of the setup guide and the defaults of the settings
 * proven on a Geely (AirPlayPersistence.geelyDefault).
 */
enum class CarMake(val key: String) {
    GEELY("geely"),
    OTHER("other");

    /** The name on CarPlay's "back to the car" button unless the driver typed their own. */
    val carButtonLabel: String get() = when (this) {
        GEELY -> "Geely"
        OTHER -> "Car"
    }

    /** The packaged picture on CarPlay's "back to the car" button unless the driver chose their own. */
    val carButtonIcon: Int get() = when (this) {
        GEELY -> R.raw.ic_car_home_geely
        OTHER -> R.raw.ic_car_home
    }

    companion object {
        private const val PREFS = "diplay"
        private const val KEY = "car_make"

        /** A saved "byd" from an older build is no choice: DiPlay detects the car again. */
        fun fromKey(key: String?): CarMake? = entries.firstOrNull { it.key == key }

        fun detect(geely: Boolean): CarMake = if (geely) GEELY else OTHER

        fun detected(context: Context): CarMake = detect(geely = GeelyEcarxHeadUnit.detected(context))

        fun saved(context: Context): CarMake? =
            fromKey(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

        fun current(context: Context): CarMake = saved(context) ?: detected(context)

        fun save(context: Context, make: CarMake) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, make.key).apply()
        }
    }
}
