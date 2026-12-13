package com.shilapi.xcertplay.climate

import com.shilapi.xcertplay.DetailedLog
import com.shilapi.xcertplay.DiagnosticRedactor
import com.shilapi.xcertplay.ExperimentKeys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ClimateProbeTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val names = EcarxClimatePort.SdkNames(
        car = FakeGlobalCar::class.java.name,
        iCarFunction = FakeGlobalCarFunctions::class.java.name,
        hvac = FakeGlobalHvac::class.java.name,
        zone = FakeGlobalZone::class.java.name,
        sensor = FakeSensor::class.java.name,
    )
    private val lines by lazy { ClimateProbe.report(EcarxClimatePort(context, rightHandDrive = false, names)) }

    @Before fun reset() = DetailedLog.resetForTest()

    @After fun cleanUp() {
        DetailedLog.resetForTest()
        ExperimentKeys.sink = null
        ExperimentKeys.detailedLogOn = { false }
    }

    // AUTO, A/C and the like belong to the whole car: the probe asks ZONE_ALL and the call without a zone, and
    // says which one answered, so climate can use the form this firmware takes.
    @Test fun aGlobalFunctionSaysWhichFormAnswered() {
        assertTrue(lines.toString(), "AUTO 0x10010200 zones=ZONE_ALL | ZONE_ALL active value=0x1 levels=0x0,0x1 | " +
            "no zone active value=0x1 levels=0x0,0x1 | answered: ZONE_ALL,no zone" in lines)
        assertTrue(lines.toString(), "AC 0x10010300 zones=none | ZONE_ROW_1_LEFT notavailable | ZONE_ROW_1_RIGHT notavailable | " +
            "ZONE_ROW_1_ALL notavailable | ZONE_ALL refused | no zone active value=0x1 levels=0x0,0x1 | answered: no zone" in lines)
    }

    @Test fun zonesComeFromTheCarsOwnList() {
        assertTrue(lines.toString(), "SEAT_HEAT 0x10050200 zones=ZONE_ROW_1_LEFT,ZONE_ROW_1_RIGHT | " +
            "ZONE_ROW_1_LEFT active value=0x10050201 levels=0x0,0x10050201,0x10050202 | " +
            "ZONE_ROW_1_RIGHT active value=0x10050201 levels=0x0,0x10050201,0x10050202" in lines)
        // An empty list falls back to the first row, without inventing global forms for a zoned function.
        assertTrue(lines.toString(), "TEMP 0x10060100 zones=none | ZONE_ROW_1_LEFT active value=22.5 | " +
            "ZONE_ROW_1_RIGHT active value=22.5 | ZONE_ROW_1_ALL active value=22.5" in lines)
    }

    @Test fun constantsAndLevelsArePrintedInHex() {
        assertTrue(lines.toString(), "constants ZONE_ALL=0x80000000 COMMON_VALUE_ON=0x1 COMMON_VALUE_OFF=0x0" in lines)
        assertTrue(lines.toString(), "levels SEAT_HEATING: OFF=0x0 LEVEL_1=0x10050201 LEVEL_2=0x10050202" in lines)
        assertTrue(lines.toString(), "levels CIRCULATION: INNER=0x10030101 OUTSIDE=0x10030102" in lines)
        assertTrue(lines.toString(), "levels STEERING_WHEEL_HEAT: none" in lines)
        assertTrue(lines.toString(), "other HVAC_FUNC_*: GCLEAN=0x10100400" in lines)
    }

    @Test fun everyReasonToSkipIsOnOneLine() {
        val skipped = lines.filter { it.startsWith("skipped: ") }
        assertEquals(lines.toString(), 1, skipped.size)
        assertTrue(skipped[0], "POWER=notavailable (zones=none)" in skipped[0])
        assertTrue(skipped[0], "WHEEL_HEAT=no function" in skipped[0])
        assertTrue(lines.toString(), lines.none { it.startsWith("POWER ") || it.startsWith("WHEEL_HEAT ") })
    }

    // The car may not answer every function within the budget: the new functions of the whole car go first,
    // and the reasons to skip still reach the report after a timeout.
    @Test fun aTimeoutKeepsTheSkipLineAndSaysWhereItStopped() {
        FakeGlobalCarFunctions.stall = java.util.concurrent.CountDownLatch(1)
        FakeGlobalCarFunctions.stallOn = FakeGlobalHvac.HVAC_FUNC_AUTO
        try {
            val progress = ClimateProbe.Progress()
            val port = EcarxClimatePort(context, rightHandDrive = false, names)
            val probed = ClimateProbe.withTimeout(500) { ClimateProbe.probe(port, it, progress) } + listOfNotNull(progress.line())
            assertEquals("timeout after 500 ms: the car did not answer", probed[probed.size - 2])
            assertEquals("skipped: POWER=notavailable (zones=none) (timed out after 1 of 16 functions)", probed.last())
        } finally {
            FakeGlobalCarFunctions.stallOn = null
            FakeGlobalCarFunctions.stall.countDown()
        }
    }

    @Test fun theFunctionsOfTheWholeCarAreAskedFirst() {
        assertEquals(ClimateFunction.entries.toSet(), ClimateProbe.ORDER.toSet())
        assertEquals(ClimateFunction.entries.size, ClimateProbe.ORDER.size)
        assertTrue(ClimateProbe.ORDER.takeWhile { it.global }.containsAll(ClimateFunction.entries.filter { it.global }))
        assertTrue(lines.indexOfFirst { it.startsWith("AUTO ") } < lines.indexOfFirst { it.startsWith("TEMP ") })
        assertTrue(lines.indexOfFirst { it.startsWith("temp range=") } < lines.indexOfFirst { it.startsWith("TEMP ") })
        assertTrue(lines.last().startsWith("skipped: ") && !lines.last().contains("timed out"))
    }

    @Test fun aQuietAdbdDoesNotHoldTheReport() {
        var cancelled = false
        val started = System.nanoTime()
        assertEquals("running=unknown (no answer in 200 ms)",
            ClimateProbe.boundedService(200, cancel = { cancelled = true }) { Thread.sleep(10_000); "running=true" })
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
        assertTrue(cancelled)
        assertEquals("running=false", ClimateProbe.boundedService(2_000, cancel = {}) { "running=false" })
    }

    @Test fun theSensorsGiveTheOutsideTemperatureAndDropNoReading() {
        assertTrue(lines.toString(), "sensor outside (SENSOR_TYPE_TEMPERATURE_AMBIENT) status=active value=-3.5 C" in lines)
        assertTrue(lines.toString(), "sensor cabin (SENSOR_TYPE_TEMPERATURE_INDOOR) status=active " +
            "value=none (raw 1.4E-45 is not a reading)" in lines)
    }

    @Test fun aTemperatureOutsideItsRangeIsNoReading() {
        val outside = ClimateProbe.OUTSIDE_RANGE
        val cabin = ClimateProbe.CABIN_RANGE
        assertEquals(-3.5f, ClimateProbe.temperature(-3.5f, outside))
        assertEquals(65f, ClimateProbe.temperature(65f, outside))
        assertNull(ClimateProbe.temperature(Float.MIN_VALUE, outside))
        assertNull(ClimateProbe.temperature(Float.NaN, cabin))
        assertNull(ClimateProbe.temperature(-61f, outside))
        assertNull(ClimateProbe.temperature(66f, outside))
        assertEquals(80f, ClimateProbe.temperature(80f, cabin))
        assertNull(ClimateProbe.temperature(86f, cabin))
        assertNull(ClimateProbe.temperature(-51f, cabin))
        assertNull(ClimateProbe.temperature(null, cabin))
    }

    @Test fun mconfigIsNotedAndItsServiceAskedOnlyWhenInstalled() {
        var asked = false
        assertEquals(listOf("MConfig+ (plus.monjaro) installed=false"), ClimateProbe.mconfig(null) { asked = true; "" })
        assertTrue(!asked)
        assertEquals(listOf("MConfig+ (plus.monjaro) installed=true version=2.1", "MConfig+ MConfigService running=true"),
            ClimateProbe.mconfig("2.1") { ClimateProbe.serviceState("1\n") })
        assertEquals("MConfig+ MConfigService running=unknown (IllegalStateException)",
            ClimateProbe.mconfig("2.1") { throw IllegalStateException("adb") }[1])
        assertEquals("running=false", ClimateProbe.serviceState("0"))
        assertEquals("running=unknown (no answer)", ClimateProbe.serviceState(null))
    }

    // The detailed log drops any line with "pass" in it; the probe's lines must still reach it.
    @Test fun everyProbeLineSurvivesTheDetailedLogsRedactor() {
        val probe = lines + "SEAT_HEAT 0x1 zones=ZONE_PASSENGER | ZONE_PASSENGER active value=0x0" + "other HVAC_FUNC_*: BYPASS=0x1"
        val logged = ClimateProbe.logLines(probe)
        assertEquals(probe.size, logged.size)
        assertTrue(logged.toString(), "climate probe: SEAT_HEAT 0x1 zones=ZONE_co-driver | ZONE_co-driver active value=0x0" in logged)
        assertTrue(logged.all { DiagnosticRedactor.redact(it) == it })
    }

    @Test fun withTheDetailedLogOnTheProbeGoesIntoIt() {
        DetailedLog.init(context)
        DetailedLog.setEnabled(context, true)
        ClimateProbe.report(context)
        assertTrue(DetailedLog.awaitIdle())
        val log = DetailedLog.latestLines(context)
        assertTrue(log, "climate probe: sdk present=false (ClassNotFoundException: com.ecarx.xui.adaptapi.car.Car)" in log)
        assertTrue(log, "climate probe: MConfig+ (plus.monjaro) installed=false" in log)
    }

    @Test fun withTheDetailedLogOffNothingIsWritten() {
        DetailedLog.init(context)
        ClimateProbe.report(context)
        assertTrue(DetailedLog.awaitIdle())
        assertTrue(DetailedLog.latestLines(context), "climate probe" !in DetailedLog.latestLines(context))
    }
}
