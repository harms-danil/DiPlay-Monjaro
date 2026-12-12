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
