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
class EcarxClimatePort(private val context: Context, private val rightHandDrive: Boolean) : ClimatePort {
    private val sdk: Sdk? by lazy { runCatching { Sdk(context.applicationContext) }.getOrNull() }

    override fun available(): Boolean = sdk != null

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
        val id = sdk.constant(HVAC, name) ?: return null
        return runCatching { (sdk.call(sdk.getCustom, id, zone(sdk, ClimateZone.DRIVER)) as? Float)?.toDouble() }.getOrNull()
    }

    private fun zone(sdk: Sdk, z: ClimateZone): Int = when (z) {
        ClimateZone.DRIVER -> if (rightHandDrive) sdk.right else sdk.left
        ClimateZone.PASSENGER -> if (rightHandDrive) sdk.left else sdk.right
        ClimateZone.ALL -> sdk.all
    }

    /** The SDK's `ICarFunction` and the numbers DiPlay needs from it; construction fails without the SDK. */
    private class Sdk(context: Context) {
        private val functions: Any
        val isSupported: Method
        val getValue: Method
        val setValue: Method
        val getCustom: Method
        val setCustom: Method
        val getLevels: Method
        val left: Int
        val right: Int
        val all: Int

        init {
            val car = Class.forName(CAR).getMethod("create", Context::class.java).invoke(null, context)
                ?: throw IllegalStateException("no car")
            functions = car.javaClass.getMethod("getICarFunction").invoke(car) ?: throw IllegalStateException("no functions")
            val type = Class.forName(ICAR_FUNCTION)
            val int = Integer.TYPE
            isSupported = type.getMethod("isFunctionSupported", int, int)
            getValue = type.getMethod("getFunctionValue", int, int)
            setValue = type.getMethod("setFunctionValue", int, int, int)
            getCustom = type.getMethod("getCustomizeFunctionValue", int, int)
            setCustom = type.getMethod("setCustomizeFunctionValue", int, int, java.lang.Float.TYPE)
            getLevels = type.getMethod("getSupportedFunctionValue", int, int)
            left = constant(ZONE, "ZONE_ROW_1_LEFT") ?: throw IllegalStateException("no zone")
            right = constant(ZONE, "ZONE_ROW_1_RIGHT") ?: throw IllegalStateException("no zone")
            all = constant(ZONE, "ZONE_ROW_1_ALL") ?: throw IllegalStateException("no zone")
        }

        fun function(f: ClimateFunction): Int? = constant(HVAC, NAMES.getValue(f))

        fun constant(className: String, name: String): Int? =
            runCatching { Class.forName(className).getField(name).getInt(null) }.getOrNull()

        /** Calls [method]; the car's own exception (a refusal is [SecurityException]) comes out unwrapped. */
        fun call(method: Method, vararg args: Any): Any? = try {
            method.invoke(functions, *args)
        } catch (wrapped: InvocationTargetException) {
            throw (wrapped.cause as? RuntimeException) ?: IllegalStateException(wrapped.cause)
        }
    }

    companion object {
        private const val CAR = "com.ecarx.xui.adaptapi.car.Car"
        private const val ICAR_FUNCTION = "com.ecarx.xui.adaptapi.car.base.ICarFunction"
        private const val HVAC = "com.ecarx.xui.adaptapi.car.hvac.IHvac"
        private const val ZONE = "com.ecarx.xui.adaptapi.vehicle.VehicleZone"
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
        )
    }
}

/** The diagnostic report's evidence for experiment climate: what the car offers and answers. Writes nothing. */
object ClimateProbe {
    fun report(context: Context): List<String> {
        val port = EcarxClimatePort(context, rightHandDrive = false)
        if (!port.available()) return listOf("sdk present=false")
        val lines = mutableListOf("sdk present=true (zones as for left-hand drive)")
        lines += "temp range=${runCatching { port.tempRange() }.getOrNull() ?: "none"} " +
            "step=${runCatching { port.tempStep() }.getOrNull() ?: "none"}"
        for (f in ClimateFunction.entries) for (z in ClimateZone.entries) {
            val status = port.status(f, z)
            if (status == "notavailable" || status == "no function") continue
            val value = try {
                "value=${port.read(f, z)}"
            } catch (error: RuntimeException) {
                "error=${com.shilapi.xcertplay.ExperimentLog.errorName(error)}"
            }
            val levels = port.levels(f, z).takeIf { it.isNotEmpty() }?.joinToString(",", " levels=") { it.toLong().toString() }.orEmpty()
            lines += "$f $z supported=$status $value$levels"
        }
        return lines
    }
}
