package com.shilapi.xcertplay.climate

/** The climate controls DiPlay can show. Each is read and set through the car's own climate service. */
enum class ClimateFunction { TEMP, SEAT_HEAT, SEAT_VENT, WHEEL_HEAT, FAN, AUTO, AC, RECIRCULATION, DEFROST_FRONT, DEFROST_REAR }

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
