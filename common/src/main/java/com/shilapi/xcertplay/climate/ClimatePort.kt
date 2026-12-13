package com.shilapi.xcertplay.climate

/**
 * The climate functions DiPlay knows. [global] ones belong to the whole car: the SDK may want `ZONE_ALL` or no
 * zone for them (MConfig+ and MPlay differ). Only [control] ones are read for the climate controls; the rest
 * are asked by the diagnostic probe alone, until climate learns what they answer on the car.
 */
enum class ClimateFunction(val global: Boolean, val control: Boolean = true) {
    TEMP(global = false), SEAT_HEAT(global = false), SEAT_VENT(global = false), WHEEL_HEAT(global = true),
    FAN(global = false), AUTO(global = true), AC(global = true), RECIRCULATION(global = true),
    DEFROST_FRONT(global = true), DEFROST_REAR(global = true),
    POWER(global = true, control = false), TEMP_DUAL(global = true, control = false),
    TEMP_UNIT(global = true, control = false), AUTO_FAN_SETTING(global = true, control = false),
    DEFROST_FRONT_MAX(global = true, control = false), BLOWING_MODE(global = false, control = false);

    companion object {
        /** What the climate controls read and set. */
        val controls: List<ClimateFunction> = entries.filter { it.control }
    }
}

/** Whose control: the driver's side follows the steering wheel, so it is the right seat in a right-hand-drive car. */
enum class ClimateZone { DRIVER, PASSENGER, ALL }

/**
 * The car's climate as DiPlay sees it. A value is a [Double]: the temperature in degrees, or the car's own
 * number for a level or a switch (ECARX's level numbers reach 2.7 × 10⁸, past what a Float keeps exactly).
 * [read] and [write] throw [SecurityException] when the car refuses DiPlay.
 */
interface ClimatePort {
    fun available(): Boolean
    fun supported(f: ClimateFunction, z: ClimateZone): Boolean
    fun read(f: ClimateFunction, z: ClimateZone): Double?
    fun write(f: ClimateFunction, z: ClimateZone, value: Double)
    /** The values the car offers for a level, in its order; empty when it does not say. */
    fun levels(f: ClimateFunction, z: ClimateZone): List<Double>
    fun tempRange(): ClosedFloatingPointRange<Double>?
    fun tempStep(): Double?
}
