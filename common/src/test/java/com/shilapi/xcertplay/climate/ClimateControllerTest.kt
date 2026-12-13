package com.shilapi.xcertplay.climate

import com.shilapi.xcertplay.climate.ClimateController.Access
import com.shilapi.xcertplay.climate.ClimateFunction.FAN
import com.shilapi.xcertplay.climate.ClimateFunction.SEAT_HEAT
import com.shilapi.xcertplay.climate.ClimateFunction.SEAT_VENT
import com.shilapi.xcertplay.climate.ClimateFunction.AC
import com.shilapi.xcertplay.climate.ClimateFunction.TEMP
import com.shilapi.xcertplay.climate.ClimateZone.ALL
import com.shilapi.xcertplay.climate.ClimateZone.DRIVER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ClimateControllerTest {
    private class FakeClimatePort : ClimatePort {
        var present = true
        var refuse = false
        val values = mutableMapOf(Pair(TEMP, DRIVER) to 21.0, Pair(SEAT_HEAT, DRIVER) to 0.0,
            Pair(FAN, ALL) to 0.0, Pair(AC, ALL) to 0.0)
        val writes = mutableListOf<Triple<ClimateFunction, ClimateZone, Double>>()

        override fun available() = present
        val asked = mutableSetOf<ClimateFunction>()
        override fun supported(f: ClimateFunction, z: ClimateZone): Boolean {
            asked += f
            return Pair(f, z) in values
        }
        override fun read(f: ClimateFunction, z: ClimateZone): Double? {
            if (refuse) throw SecurityException("no access")
            return values[Pair(f, z)]
        }
        override fun write(f: ClimateFunction, z: ClimateZone, value: Double) {
            if (refuse) throw SecurityException("no access")
            writes += Triple(f, z, value)
        }
        override fun levels(f: ClimateFunction, z: ClimateZone) = when (f) {
            SEAT_HEAT -> listOf(0.0, 1.0, 2.0, 3.0)
            FAN -> listOf(0.0, 1.0, 2.0)
            else -> emptyList()
        }
        override fun tempRange() = 16.0..28.0
        override fun tempStep() = 0.5
    }

    private var now = 10_000L
    private val logs = mutableListOf<String>()
    private val port = FakeClimatePort()
    private val controller = ClimateController(port, { now }, { logs += it })

    @Test fun aTapShowsTheNewValueForThreeSecondsWhileTheCarCatchesUp() {
        controller.refresh()
        controller.step(TEMP, DRIVER, up = true)
        assertEquals(Triple(TEMP, DRIVER, 21.5), port.writes.single())
        assertEquals("applied TEMP DRIVER 21.5", logs.last())
        now += 2_999
        controller.refresh()
        assertEquals(21.5, controller.shown(TEMP, DRIVER)!!, 0.0)
        now += 2
        controller.refresh()
        assertEquals(21.0, controller.shown(TEMP, DRIVER)!!, 0.0)
    }

    @Test fun temperatureStaysInsideTheCarsRange() {
        port.values[Pair(TEMP, DRIVER)] = 28.0
        controller.refresh()
        controller.step(TEMP, DRIVER, up = true)
        assertTrue(port.writes.isEmpty())
        controller.step(TEMP, DRIVER, up = false)
        assertEquals(27.5, port.writes.single().third, 0.0)
    }

    @Test fun seatHeatingCyclesOffOneTwoThreeOff() {
        controller.refresh()
        repeat(4) {
            controller.cycle(SEAT_HEAT, DRIVER)
            now += ClimateController.HOLD_MILLIS + 1
            port.values[Pair(SEAT_HEAT, DRIVER)] = port.writes.last().third
            controller.refresh()
        }
        assertEquals(listOf(1.0, 2.0, 3.0, 0.0), port.writes.map { it.third })
    }

    @Test fun theFanStepsThroughItsLevelsAndStopsAtTheEnds() {
        controller.refresh()
        controller.step(FAN, ALL, up = false)
        assertTrue(port.writes.isEmpty())
        controller.step(FAN, ALL, up = true)
        controller.step(FAN, ALL, up = true)
        controller.step(FAN, ALL, up = true)
        assertEquals(listOf(1.0, 2.0), port.writes.map { it.third })
    }

    @Test fun aToggleSwitchesOffAndOn() {
        controller.refresh()
        controller.toggle(AC, ALL)
        assertEquals(1.0, port.writes.single().third, 0.0)
        assertEquals(1.0, controller.shown(AC, ALL)!!, 0.0)
    }

    @Test fun aRefusalMeansDeniedNotACrash() {
        port.refuse = true
        controller.refresh()
        controller.refresh()
        assertEquals(Access.DENIED, controller.access)
        assertEquals(listOf("refused: no access"), logs)
        controller.step(TEMP, DRIVER, up = true)
        assertEquals(listOf("refused: no access"), logs)
    }

    @Test fun aRefusedWriteIsDeniedAndLoggedOnce() {
        controller.refresh()
        port.refuse = true
        controller.step(TEMP, DRIVER, up = true)
        assertEquals(Access.DENIED, controller.access)
        assertEquals(listOf("refused: no access"), logs)
    }

    @Test fun withoutTheSdkAccessIsAbsent() {
        port.present = false
        controller.refresh()
        assertEquals(Access.ABSENT, controller.access)
        assertNull(controller.shown(TEMP, DRIVER))
    }

    // Functions only the probe asks would be binder calls on every refresh once climate controls exist.
    @Test fun refreshAsksOnlyTheControlFunctions() {
        controller.refresh()
        assertEquals(ClimateFunction.controls.toSet(), port.asked)
        assertTrue(ClimateFunction.POWER !in ClimateFunction.controls)
    }

    @Test fun onlySupportedFunctionsAreShown() {
        controller.refresh()
        assertEquals(Access.OK, controller.access)
        assertNull(controller.shown(SEAT_VENT, DRIVER))
        assertEquals(21.0, controller.shown(TEMP, DRIVER)!!, 0.0)
    }

    // The probe decides whether climate is built, so a refusal names its reason: a missing SDK and an SDK
    // that differs in one member must not read alike.
    @Test fun withoutTheSdkTheProbeSaysWhichClassIsMissing() {
        assertEquals(listOf("sdk present=false (ClassNotFoundException: com.ecarx.xui.adaptapi.car.Car)",
            "MConfig+ (plus.monjaro) installed=false"),
            ClimateProbe.report(RuntimeEnvironment.getApplication()))
    }

    @Test fun anSdkWithoutAZoneSaysWhichOne() {
        val names = fakeNames.copy(zone = FakeZoneWithoutAll::class.java.name)
        assertEquals(listOf("sdk present=false (IllegalStateException: no ZONE_ROW_1_ALL)"), probe(names))
    }

    @Test fun oneMissingOptionalMethodDoesNotHideTheRest() {
        val lines = probe(fakeNames)
        assertEquals("sdk present=true", lines[0])
        assertTrue(lines.toString(), lines.any { it.startsWith("missing methods=getSupportedFunctionValue,getSupportedFunctionZones,") })
        assertTrue(lines.toString(), "temp range=16.0..28.0 step=0.5" in lines)
        // Without the car's zone list the probe asks the first row's three zones, by their SDK names.
        assertTrue(lines.toString(), "TEMP 0xa zones=no method | ZONE_ROW_1_LEFT active value=21.0 | " +
            "ZONE_ROW_1_RIGHT active value=21.0 | ZONE_ROW_1_ALL active value=21.0" in lines)
        assertTrue(lines.toString(), lines.any { it.startsWith("SEAT_HEAT 0x14 zones=no method | ZONE_ROW_1_LEFT active value=0x1") })
    }

    // Saving a report must not hang when the car never answers: the probe gets a time budget.
    @Test fun aProbeThatStallsIsCutOffWithWhatItHadSoFar() {
        val started = System.nanoTime()
        val lines = ClimateProbe.withTimeout(timeoutMillis = 200) { lines ->
            lines += "sdk present=true"
            Thread.sleep(10_000)
        }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
        assertEquals(listOf("sdk present=true", "timeout after 200 ms: the car did not answer"), lines)
    }

    @Test fun aProbeThatFinishesInTimeKeepsAllItsLines() {
        assertEquals(listOf("a", "b"), ClimateProbe.withTimeout(timeoutMillis = 2_000) { it += "a"; it += "b" })
    }

    private val fakeNames = EcarxClimatePort.SdkNames(
        car = FakeCar::class.java.name,
        iCarFunction = FakeCarFunctions::class.java.name,
        hvac = FakeHvac::class.java.name,
        zone = FakeZone::class.java.name,
    )

    private fun probe(names: EcarxClimatePort.SdkNames) =
        ClimateProbe.report(EcarxClimatePort(RuntimeEnvironment.getApplication(), rightHandDrive = false, names))
}
