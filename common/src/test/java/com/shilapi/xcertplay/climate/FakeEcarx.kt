package com.shilapi.xcertplay.climate

import android.content.Context

// A stand-in for the ECARX car SDK, reached by the same reflection as the real one. It has no
// getSupportedFunctionValue, as a firmware whose SDK differs in one optional method.

object FakeCar {
    @JvmStatic fun create(context: Context): Any = FakeCarInstance()
}

class FakeCarInstance {
    fun getICarFunction(): Any = FakeCarFunctions()
}

class FakeCarFunctions {
    fun isFunctionSupported(function: Int, zone: Int): Any = "active"
    fun getFunctionValue(function: Int, zone: Int): Int = 1
    fun setFunctionValue(function: Int, zone: Int, value: Int): Boolean = true
    fun getCustomizeFunctionValue(function: Int, zone: Int): Float = when (function) {
        FakeHvac.HVAC_FUNC_TEMP_MIN -> 16f
        FakeHvac.HVAC_FUNC_TEMP_MAX -> 28f
        FakeHvac.HVAC_FUNC_TEMP_STEP -> 0.5f
        else -> 21f
    }
    fun setCustomizeFunctionValue(function: Int, zone: Int, value: Float): Boolean = true
}

object FakeHvac {
    const val HVAC_FUNC_TEMP = 10
    const val HVAC_FUNC_SEAT_HEATING = 20
    const val HVAC_FUNC_TEMP_MIN = 11
    const val HVAC_FUNC_TEMP_MAX = 12
    const val HVAC_FUNC_TEMP_STEP = 13
}

object FakeZone {
    const val ZONE_ROW_1_LEFT = 1
    const val ZONE_ROW_1_RIGHT = 4
    const val ZONE_ROW_1_ALL = 8
}

object FakeZoneWithoutAll {
    const val ZONE_ROW_1_LEFT = 1
    const val ZONE_ROW_1_RIGHT = 4
}

// A fuller stand-in: zone lists, the calls without a zone, the level constants and the temperature sensors.
// AUTO answers only without a zone or in ZONE_ALL, as on the Monjaro; the wheel has no heating.

object FakeGlobalCar {
    @JvmStatic fun create(context: Context): Any = FakeGlobalCarInstance()
}

class FakeGlobalCarInstance {
    fun getICarFunction(): Any = FakeGlobalCarFunctions()
    fun getSensorManager(): Any = FakeSensor()
}

class FakeGlobalCarFunctions {
    fun isFunctionSupported(function: Int, zone: Int): Any = when {
        function == stallOn -> { stall.await(10, java.util.concurrent.TimeUnit.SECONDS); "notavailable" }
        function == FakeGlobalHvac.HVAC_FUNC_AUTO -> if (zone == FakeGlobalZone.ZONE_ALL) "active" else "notavailable"
        function == FakeGlobalHvac.HVAC_FUNC_AC && zone == FakeGlobalZone.ZONE_ALL -> throw SecurityException("no")
        function == FakeGlobalHvac.HVAC_FUNC_SEAT_HEATING ||
            function == FakeGlobalHvac.HVAC_FUNC_TEMP -> "active"
        else -> "notavailable"
    }
    fun isFunctionSupported(function: Int): Any =
        if (function == FakeGlobalHvac.HVAC_FUNC_AUTO || function == FakeGlobalHvac.HVAC_FUNC_AC) "active" else "notavailable"
    fun getSupportedFunctionZones(function: Int): IntArray = when (function) {
        FakeGlobalHvac.HVAC_FUNC_SEAT_HEATING -> intArrayOf(FakeGlobalZone.ZONE_ROW_1_LEFT, FakeGlobalZone.ZONE_ROW_1_RIGHT)
        FakeGlobalHvac.HVAC_FUNC_AUTO -> intArrayOf(FakeGlobalZone.ZONE_ALL)
        else -> intArrayOf()
    }
    fun getFunctionValue(function: Int, zone: Int): Int = if (function == FakeGlobalHvac.HVAC_FUNC_AUTO) 1 else 0x10050201
    fun getFunctionValue(function: Int): Int = 1
    fun setFunctionValue(function: Int, zone: Int, value: Int): Boolean = throw AssertionError("the probe wrote")
    fun getSupportedFunctionValue(function: Int, zone: Int): IntArray =
        if (function == FakeGlobalHvac.HVAC_FUNC_AUTO) intArrayOf(0, 1) else intArrayOf(0, 0x10050201, 0x10050202)
    fun getSupportedFunctionValue(function: Int): IntArray = intArrayOf(0, 1)
    fun getCustomizeFunctionValue(function: Int, zone: Int): Float = 22.5f
    fun setCustomizeFunctionValue(function: Int, zone: Int, value: Float): Boolean = throw AssertionError("the probe wrote")

    companion object {
        const val COMMON_VALUE_ON = 1
        const val COMMON_VALUE_OFF = 0
        /** A function whose first question hangs until [stall] opens, as a car that stops answering. */
        @Volatile @JvmStatic var stallOn: Int? = null
        @Volatile @JvmStatic var stall = java.util.concurrent.CountDownLatch(0)
    }
}

object FakeGlobalHvac {
    const val HVAC_FUNC_TEMP = 0x10060100
    const val HVAC_FUNC_SEAT_HEATING = 0x10050200
    const val HVAC_FUNC_AUTO = 0x10010200
    const val HVAC_FUNC_AC = 0x10010300
    const val HVAC_FUNC_POWER = 0x10010100
    const val HVAC_FUNC_GCLEAN = 0x10100400
    const val SEAT_HEATING_OFF = 0
    const val SEAT_HEATING_LEVEL_1 = 0x10050201
    const val SEAT_HEATING_LEVEL_2 = 0x10050202
    const val CIRCULATION_INNER = 0x10030101
    const val CIRCULATION_OUTSIDE = 0x10030102
}

object FakeGlobalZone {
    const val ZONE_ROW_1_LEFT = 1
    const val ZONE_ROW_1_RIGHT = 4
    const val ZONE_ROW_1_ALL = 8
    const val ZONE_ALL = Int.MIN_VALUE
}

class FakeSensor {
    fun isSensorSupported(type: Int): Any = "active"
    fun getSensorLatestValue(type: Int): Float = if (type == SENSOR_TYPE_TEMPERATURE_AMBIENT) -3.5f else Float.MIN_VALUE

    companion object {
        const val SENSOR_TYPE_TEMPERATURE_AMBIENT = 0x100B00
        const val SENSOR_TYPE_TEMPERATURE_INDOOR = 0x100C00
    }
}
