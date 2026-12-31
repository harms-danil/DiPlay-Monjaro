package com.shilapi.xcertplay.setup

import android.content.Context
import com.shilapi.xcertplay.host.R

/**
 * The car DiPlay runs in, guessed from the head unit. The driver could choose it up to 1.13.1; that choice is no
 * longer read.
 * It decides what the CarPlay car button shows, the steps of the setup guide and the defaults of the settings
 * proven on a Geely (AirPlayPersistence.geelyDefault).
 */
enum class CarMake {
    GEELY,
    OTHER;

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
        fun detect(geely: Boolean): CarMake = if (geely) GEELY else OTHER

        fun current(context: Context): CarMake = detect(geely = GeelyEcarxHeadUnit.detected(context))
    }
}
