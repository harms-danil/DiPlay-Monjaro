package com.shilapi.xcertplay.setup

import android.content.Context
import com.shilapi.xcertplay.CarHotspotSetup
import com.shilapi.xcertplay.host.R

/**
 * The car DiPlay runs in. The driver may choose it; until then DiPlay guesses from the head unit.
 * It decides which car-specific settings appear and what the CarPlay car button shows.
 */
enum class CarMake(val key: String) {
    BYD("byd"),
    GEELY("geely"),
    OTHER("other");

    /** The name on CarPlay's "back to the car" button unless the driver typed their own. */
    val carButtonLabel: String get() = when (this) {
        GEELY -> "Geely"
        else -> "BYD"
    }

    /** The packaged picture on CarPlay's "back to the car" button unless the driver chose their own. */
    val carButtonIcon: Int get() = when (this) {
        GEELY -> R.raw.ic_car_home_geely
        else -> R.raw.ic_car_home
    }

    companion object {
        private const val PREFS = "diplay"
        private const val KEY = "car_make"

        fun fromKey(key: String?): CarMake? = entries.firstOrNull { it.key == key }

        /** Geely first: [GeelyEcarxHeadUnit] already refuses a BYD firmware. */
        fun detect(geely: Boolean, byd: Boolean): CarMake = when {
            geely -> GEELY
            byd -> BYD
            else -> OTHER
        }

        fun detected(context: Context): CarMake = detect(
            geely = GeelyEcarxHeadUnit.detected(context),
            // A DiLink version the driver confirmed before this choice existed also means BYD.
            byd = DiLinkGeneration.detect().source != DiLinkGeneration.Source.NONE ||
                DiLinkGeneration.confirmed(context).let { it != null && it != DiLinkGeneration.UNKNOWN } ||
                runCatching { CarHotspotSetup.isBydHeadUnit(context) }.getOrDefault(false),
        )

        fun saved(context: Context): CarMake? =
            fromKey(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

        fun current(context: Context): CarMake = saved(context) ?: detected(context)

        fun save(context: Context, make: CarMake) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, make.key).apply()
        }
    }
}
