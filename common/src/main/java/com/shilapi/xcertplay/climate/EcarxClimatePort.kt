package com.shilapi.xcertplay.climate

import android.content.Context
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Climate through the ECARX car SDK (`ICarFunction`), which ECARX head units (Geely Monjaro, KX11) keep in
 * their boot classpath; it is reached by reflection, as [com.shilapi.xcertplay.EcarxWheelSpeed] reaches the
 * sensors. Function and zone numbers are looked up by name in `IHvac` and `VehicleZone`, never hard-coded.
 * Whether the car lets a third-party app change its climate is what experiment climate finds out: a
 * refusal arrives as [SecurityException].
 */
class EcarxClimatePort internal constructor(
    private val context: Context,
    private val rightHandDrive: Boolean,
    private val names: SdkNames,
) : ClimatePort {
    constructor(context: Context, rightHandDrive: Boolean) : this(context, rightHandDrive, SdkNames.ECARX)

    /** Where the SDK's classes are; tests point it at a stand-in. */
    internal data class SdkNames(
        val car: String,
        val iCarFunction: String,
        val hvac: String,
        val zone: String,
        val sensor: String = SENSOR,
    ) {
        companion object {
            val ECARX = SdkNames(CAR, ICAR_FUNCTION, HVAC, ZONE)
        }
    }

    private val sdkResult: Result<Sdk> by lazy { runCatching { Sdk(context.applicationContext, names) } }
    private val sdk: Sdk? get() = sdkResult.getOrNull()

    override fun available(): Boolean = sdk != null

    /** Why the SDK could not be reached (the missing class or member), or null when it was. */
    internal fun unavailableReason(): String? = sdkResult.exceptionOrNull()?.let { error ->
        val cause = (error as? InvocationTargetException)?.cause ?: error
        listOfNotNull(cause.javaClass.simpleName, cause.message).joinToString(": ")
    }

    /** The SDK's optional methods this firmware lacks; the controls that need them do nothing. */
    internal fun missingMethods(): List<String> = sdk?.missing.orEmpty()

    override fun supported(f: ClimateFunction, z: ClimateZone): Boolean =
        status(f, z) in SUPPORTED

    /** The car's word for this control (`active`, `notactive`, `notavailable`, `error`), or why there is none. */
    internal fun status(f: ClimateFunction, z: ClimateZone): String {
        val sdk = sdk ?: return "no sdk"
        val id = sdk.function(f) ?: return "no function"
        return try {
            sdk.call(sdk.isSupported, id, zone(sdk, z)).toString()
        } catch (refused: SecurityException) {
            "refused"
        } catch (error: RuntimeException) {
            error.javaClass.simpleName
        }
    }

    override fun read(f: ClimateFunction, z: ClimateZone): Double? {
        val sdk = sdk ?: return null
        val id = sdk.function(f) ?: return null
        val zone = zone(sdk, z)
        return if (f == ClimateFunction.TEMP) {
            (sdk.call(sdk.getCustom, id, zone) as? Float)?.toDouble()
        } else {
            (sdk.call(sdk.getValue, id, zone) as? Int)?.toDouble()
        }
    }

    override fun write(f: ClimateFunction, z: ClimateZone, value: Double) {
        val sdk = sdk ?: return
        val id = sdk.function(f) ?: return
        val zone = zone(sdk, z)
        val accepted = if (f == ClimateFunction.TEMP) {
            sdk.call(sdk.setCustom, id, zone, value.toFloat())
        } else {
            sdk.call(sdk.setValue, id, zone, value.toInt())
        }
        if (accepted == false) throw IllegalStateException("the car did not take the value")
    }

    override fun levels(f: ClimateFunction, z: ClimateZone): List<Double> {
        val sdk = sdk ?: return emptyList()
        val id = sdk.function(f) ?: return emptyList()
        return runCatching { (sdk.call(sdk.getLevels, id, zone(sdk, z)) as? IntArray)?.map { it.toDouble() } }
            .getOrNull().orEmpty()
    }

    override fun tempRange(): ClosedFloatingPointRange<Double>? {
        val min = custom("HVAC_FUNC_TEMP_MIN") ?: return null
        val max = custom("HVAC_FUNC_TEMP_MAX") ?: return null
        return if (min < max) min..max else null
    }

    override fun tempStep(): Double? = custom("HVAC_FUNC_TEMP_STEP")?.takeIf { it > 0.0 }

    private fun custom(name: String): Double? {
        val sdk = sdk ?: return null
        val id = sdk.constant(names.hvac, name) ?: return null
        return runCatching { (sdk.call(sdk.getCustom, id, zone(sdk, ClimateZone.DRIVER)) as? Float)?.toDouble() }.getOrNull()
    }

    // What the diagnostic probe asks ([ClimateProbe]). Each only reads; a zone of null is the SDK's call without one.

    /** The car's number for an `IHvac` function, or null when this SDK has no such name. */
    internal fun functionId(name: String): Int? = sdk?.constant(names.hvac, name)

    /** `VehicleZone.ZONE_ALL`, or [Int.MIN_VALUE] when the SDK has no such name (the bool says so). */
    internal fun zoneAll(): Pair<Int, Boolean>? = sdk?.let { it.zoneAll to it.zoneAllAssumed }

    /** The zones the car lists for [id]; throws when it cannot say, null without the method. */
    internal fun zonesOf(id: Int): IntArray? {
        val sdk = sdk ?: return null
        if (sdk.zonesOf == null) return null
        return sdk.call(sdk.zonesOf, id) as? IntArray ?: IntArray(0)
    }

    /** The first row's left, right and whole-row zones: what the probe asks when the car lists no zones. */
    internal fun rowZones(): List<Int> = sdk?.let { listOf(it.left, it.right, it.all) }.orEmpty()

    /** A zone by its `VehicleZone` name when it has one, else in hex. */
    internal fun zoneName(zone: Int): String =
        sdk?.let { constants(it, names.zone).entries.firstOrNull { e -> e.value == zone }?.key } ?: hex(zone)

    /** [status] for a raw function and zone; `no method` when the SDK lacks the form without a zone. */
    internal fun statusAt(id: Int, zone: Int?): String {
        val sdk = sdk ?: return "no sdk"
        return try {
            if (zone == null) {
                sdk.call(sdk.isSupportedGlobal ?: return "no method", id).toString()
            } else {
                sdk.call(sdk.isSupported, id, zone).toString()
            }
        } catch (refused: SecurityException) {
            "refused"
        } catch (error: RuntimeException) {
            com.shilapi.xcertplay.ExperimentLog.errorName(error)
        }
    }

    /** The value for a raw function and zone: degrees for [custom] ones, the car's number in hex for the rest. */
    internal fun valueAt(id: Int, zone: Int?, custom: Boolean): String {
        val sdk = sdk ?: return "none"
        val value = when {
            custom && zone != null -> sdk.call(sdk.getCustom, id, zone)
            custom -> return "none"
            zone == null -> sdk.call(sdk.getValueGlobal, id)
            else -> sdk.call(sdk.getValue, id, zone)
        }
        return when (value) {
            is Int -> hex(value)
            null -> "none"
            else -> value.toString()
        }
    }

    /** The values the car offers now for a raw function and zone, empty when it does not say. */
    internal fun levelsAt(id: Int, zone: Int?): List<Int> {
        val sdk = sdk ?: return emptyList()
        val levels = runCatching {
            if (zone == null) sdk.call(sdk.getLevelsGlobal, id) else sdk.call(sdk.getLevels, id, zone)
        }.getOrNull()
        return (levels as? IntArray)?.toList().orEmpty()
    }

    /** The static int constants of `IHvac`, `ICarFunction` or `VehicleZone`, in declaration order. */
    internal fun hvacConstants(): Map<String, Int> = sdk?.let { constants(it, names.hvac) }.orEmpty()
    internal fun functionConstants(): Map<String, Int> = sdk?.let { constants(it, names.iCarFunction) }.orEmpty()

    /** A temperature sensor by its `ISensor` type name: the car's status for it and its latest raw value. */
    internal fun sensor(typeName: String): Pair<String, Float?> {
        val sdk = sdk ?: return "no sdk" to null
        val type = sdk.constant(names.sensor, typeName) ?: return "no type" to null
        val manager = sdk.sensors ?: return "no sensor manager" to null
        return try {
            val sensorClass = Class.forName(names.sensor)
            val status = sdk.invoke(sensorClass.getMethod("isSensorSupported", Integer.TYPE), manager, type).toString()
            status to sdk.invoke(sensorClass.getMethod("getSensorLatestValue", Integer.TYPE), manager, type) as? Float
        } catch (refused: SecurityException) {
            "refused" to null
        } catch (missing: NoSuchMethodException) {
            "no method" to null
        } catch (error: RuntimeException) {
            com.shilapi.xcertplay.ExperimentLog.errorName(error) to null
        }
    }

    private fun constants(sdk: Sdk, className: String): Map<String, Int> =
        sdk.constantCache.getOrPut(className) {
            runCatching {
                Class.forName(className).fields.filter {
                    java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == Integer.TYPE
                }.associate { it.name to it.getInt(null) }
            }.getOrNull().orEmpty()
        }

    private fun zone(sdk: Sdk, z: ClimateZone): Int = when (z) {
        ClimateZone.DRIVER -> if (rightHandDrive) sdk.right else sdk.left
        ClimateZone.PASSENGER -> if (rightHandDrive) sdk.left else sdk.right
        ClimateZone.ALL -> sdk.all
    }

    /**
     * The SDK's `ICarFunction` and the numbers DiPlay needs from it. Construction fails, naming the class or
     * member, without the car, `isFunctionSupported` or a zone; a missing value method only disables its controls.
     */
    private class Sdk(context: Context, private val names: SdkNames) {
        private val functions: Any
        val isSupported: Method
        val isSupportedGlobal: Method?
        val getValueGlobal: Method?
        val getLevelsGlobal: Method?
        val zonesOf: Method?
        val sensors: Any?
        val zoneAll: Int
        val zoneAllAssumed: Boolean
        val constantCache = java.util.concurrent.ConcurrentHashMap<String, Map<String, Int>>()
        val getValue: Method?
        val setValue: Method?
        val getCustom: Method?
        val setCustom: Method?
        val getLevels: Method?
        val left: Int
        val right: Int
        val all: Int
        val missing = mutableListOf<String>()

        init {
            val car = Class.forName(names.car).getMethod("create", Context::class.java).invoke(null, context)
                ?: throw IllegalStateException("no car")
            functions = car.javaClass.getMethod("getICarFunction").invoke(car) ?: throw IllegalStateException("no functions")
            val type = Class.forName(names.iCarFunction)
            val int = Integer.TYPE
            fun optional(name: String, vararg parameters: Class<*>, label: String = name): Method? =
                runCatching { type.getMethod(name, *parameters) }.getOrNull().also { if (it == null) missing += label }
            isSupported = type.getMethod("isFunctionSupported", int, int)
            getValue = optional("getFunctionValue", int, int)
            setValue = optional("setFunctionValue", int, int, int)
            getCustom = optional("getCustomizeFunctionValue", int, int)
            setCustom = optional("setCustomizeFunctionValue", int, int, java.lang.Float.TYPE)
            getLevels = optional("getSupportedFunctionValue", int, int)
            // The forms MPlay uses for functions of the whole car (AUTO, A/C, ...), and the car's own zone list.
            zonesOf = optional("getSupportedFunctionZones", int)
            isSupportedGlobal = optional("isFunctionSupported", int, label = "isFunctionSupported(function)")
            getValueGlobal = optional("getFunctionValue", int, label = "getFunctionValue(function)")
            getLevelsGlobal = optional("getSupportedFunctionValue", int, label = "getSupportedFunctionValue(function)")
            sensors = runCatching { car.javaClass.getMethod("getSensorManager").invoke(car) }.getOrNull()
            fun zone(name: String) = constant(names.zone, name) ?: throw IllegalStateException("no $name")
            left = zone("ZONE_ROW_1_LEFT")
            right = zone("ZONE_ROW_1_RIGHT")
            all = zone("ZONE_ROW_1_ALL")
            val declaredAll = constant(names.zone, "ZONE_ALL")
            zoneAll = declaredAll ?: Int.MIN_VALUE
            zoneAllAssumed = declaredAll == null
        }

        fun function(f: ClimateFunction): Int? = constant(names.hvac, NAMES.getValue(f))

        fun constant(className: String, name: String): Int? =
            runCatching { Class.forName(className).getField(name).getInt(null) }.getOrNull()

        /** Calls [method]; the car's own exception (a refusal is [SecurityException]) comes out unwrapped. */
        fun call(method: Method?, vararg args: Any): Any? =
            invoke(method ?: throw UnsupportedOperationException("not in this SDK"), functions, *args)

        fun invoke(method: Method, target: Any, vararg args: Any): Any? = try {
            method.invoke(target, *args)
        } catch (wrapped: InvocationTargetException) {
            throw (wrapped.cause as? RuntimeException) ?: IllegalStateException(wrapped.cause)
        }
    }

    companion object {
        private const val CAR = "com.ecarx.xui.adaptapi.car.Car"
        private const val ICAR_FUNCTION = "com.ecarx.xui.adaptapi.car.base.ICarFunction"
        private const val HVAC = "com.ecarx.xui.adaptapi.car.hvac.IHvac"
        private const val ZONE = "com.ecarx.xui.adaptapi.vehicle.VehicleZone"
        private const val SENSOR = "com.ecarx.xui.adaptapi.car.sensor.ISensor"

        internal fun hex(value: Int): String = "0x" + Integer.toHexString(value)
        private val SUPPORTED = setOf("active", "notactive")
        private val NAMES = mapOf(
            ClimateFunction.TEMP to "HVAC_FUNC_TEMP",
            ClimateFunction.SEAT_HEAT to "HVAC_FUNC_SEAT_HEATING",
            ClimateFunction.SEAT_VENT to "HVAC_FUNC_SEAT_VENTILATION",
            ClimateFunction.WHEEL_HEAT to "HVAC_FUNC_STEERING_WHEEL_HEAT",
            ClimateFunction.FAN to "HVAC_FUNC_FAN_SPEED",
            ClimateFunction.AUTO to "HVAC_FUNC_AUTO",
            ClimateFunction.AC to "HVAC_FUNC_AC",
            ClimateFunction.RECIRCULATION to "HVAC_FUNC_CIRCULATION",
            ClimateFunction.DEFROST_FRONT to "HVAC_FUNC_DEFROST_FRONT",
            ClimateFunction.DEFROST_REAR to "HVAC_FUNC_DEFROST_REAR",
            ClimateFunction.POWER to "HVAC_FUNC_POWER",
            ClimateFunction.TEMP_DUAL to "HVAC_FUNC_TEMP_DUAL",
            ClimateFunction.TEMP_UNIT to "HVAC_FUNC_TEMP_UNIT",
            ClimateFunction.AUTO_FAN_SETTING to "HVAC_FUNC_AUTO_FAN_SETTING",
            ClimateFunction.DEFROST_FRONT_MAX to "HVAC_FUNC_DEFROST_FRONT_MAX",
            ClimateFunction.BLOWING_MODE to "HVAC_FUNC_BLOWING_MODE",
        )

        /** The `IHvac` name of each control. */
        internal fun nameOf(f: ClimateFunction): String = NAMES.getValue(f)
    }
}
