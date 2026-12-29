package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.setup.CarMake
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The rule in AGENTS.md: the experimental suffix marks exactly the features in [Experiments]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExperimentsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val res = File("src/main/res")

    /** Each locale's form of the suffix, from AGENTS.md. */
    private val suffixes = mapOf(
        "values" to "(experimental)", "values-ru" to "(экспериментально)",
    )

    /** Suffixed strings that are not a setting: choices inside an experiment. */
    private val notSettings = setOf("iphone_corner_mask_mode")

    @Before @After fun clearSink() {
        SessionLogLines.sink = null
    }

    @Test fun everyLocaleHasASuffixForm() {
        val locales = res.listFiles { file -> file.name.matches(Regex("values(-[a-z]{2}(-r[A-Z]{2})?)?")) }!!.map { it.name }
        assertEquals(locales.toSet(), suffixes.keys)
    }

    @Test fun everyExperimentTitleEndsWithItsLocalesSuffix() {
        val names = Experiments.all.map { context.resources.getResourceEntryName(it.title) }
        for ((folder, suffix) in suffixes) {
            val strings = strings(File(res, folder))
            for (name in names) {
                val text = strings[name]
                assertTrue("$folder/$name is missing", text != null)
                assertTrue("$folder/$name: $text", text!!.trim().endsWith(suffix))
            }
        }
    }

    @Test fun everySuffixedTitleIsARegisteredExperiment() {
        val registered = Experiments.all.map { context.resources.getResourceEntryName(it.title) }.toSet()
        for ((folder, suffix) in suffixes) {
            val marked = strings(File(res, folder)).filterValues { it.trim().endsWith(suffix) }.keys
            assertEquals(folder, emptySet<String>(), marked - registered - notSettings)
        }
    }

    @Test fun keysAreUniqueAndEveryGroupHasACard() {
        assertEquals(Experiments.all.size, Experiments.all.map { it.key }.toSet().size)
        assertEquals(ExperimentGroup.entries.toSet(), SettingsInformationArchitecture.experimentSections.keys)
        assertEquals(SettingsInformationArchitecture.experimentSections.values.toSet(),
            SettingsInformationArchitecture.sectionsByCategory.getValue(SettingsCategory.EXPERIMENTS))
    }

    @Test fun eachMakeHidesWhatOnlyWorksInAnotherMakesCar() {
        // Geely shows every experiment left in DiPlay.
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.GEELY).isEmpty())
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.OTHER).isEmpty())
        val keys = Experiments.all.map { it.key }.toSet()
        CarMake.entries.forEach { assertTrue(keys.containsAll(SettingsInformationArchitecture.hiddenExperiments(it))) }
    }

    @Test fun actionsAreNeitherCountedNorTurnedOff() {
        Experiments.all.filter { it.state == null }.forEach { assertNull(it.key, it.turnOff) }
        Experiments.all.filter { it.state != null }.forEach { assertTrue(it.key, it.turnOff != null) }
    }

    @Test fun turnOffSavesOffForEverySwitch() {
        AirPlayPersistence.saveWirelessHotspotMode(context, com.shilapi.xcertplay.orchestration.WirelessHotspotMode.MANUAL)
        // One at a time: the two DiLink 4 routes turn each other off. Each is on first, so turnOff has something to undo.
        for (experiment in Experiments.all.filter { it.state != null }) {
            experiment.save!!(context, true)
            assertTrue(experiment.key, Experiments.isOn(context, experiment))
            experiment.turnOff!!(context)
            assertFalse(experiment.key, Experiments.isOn(context, experiment))
        }
    }

    @Test fun anErrorNameTheReportWouldDropIsDescribedInstead() {
        val name = ExperimentLog.errorName(android.view.WindowManager.BadTokenException("no window"))
        val line = ExperimentKeys.line(ExperimentKeys.CLUSTER_MAP, "error: window failed ($name)")
        assertEquals(line, DiagnosticRedactor.redact(line))
        assertEquals("IllegalStateException", ExperimentLog.errorName(IllegalStateException()))
    }

    @Test fun withoutAWindowTheFileStopsAtTheSizeAWindowRotatesAt() {
        val file = File(context.filesDir, "logs/diplay.log").apply { parentFile!!.mkdirs() }
        file.writeText("x".repeat(SessionLogFile.MAX_BYTES.toInt()))
        ExperimentLog.event(context, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, "applied")
        SessionLogLines.awaitIdle()
        assertEquals(SessionLogFile.MAX_BYTES, file.length())
    }

    @Test fun aSwitchWithoutASessionGoesToTheLastSessionLog() {
        ExperimentLog.toggled(context, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, true, nowMillis = 1_000L)
        ExperimentLog.event(context, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, "applied rates=24000")
        SessionLogLines.awaitIdle()
        val lines = File(context.filesDir, "logs/diplay.log").readLines()
        assertTrue(lines.toString(), lines[0].endsWith("  exp speech_without_low_rates: off → on"))
        assertTrue(lines.toString(), lines[1].endsWith("  exp speech_without_low_rates: applied rates=24000"))
        assertEquals(1_000L, ExperimentLog.changedAt(context, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES))
    }

    @Test fun aSwitchDuringASessionGoesToItsLog() {
        val lines = mutableListOf<String>()
        SessionLogLines.sink = { lines += it }
        ExperimentLog.toggled(context, ExperimentKeys.CALL_CARD, false, reason = "turn off all")
        assertEquals(listOf("exp call_card: on → off (turn off all)"), lines)
        assertFalse(File(context.filesDir, "logs/diplay.log").exists())
    }

    @Test fun theReportListsEveryExperimentWithItsStateAndLastChange() {
        AirPlayPersistence.saveSpeechWithout8And16Khz(context, true)
        ExperimentLog.toggled(context, ExperimentKeys.SPEECH_WITHOUT_LOW_RATES, true, nowMillis = 0L)
        ExperimentLog.action(context, ExperimentKeys.ECHO_CANCELLATION, "check → OFF", nowMillis = 0L)
        val report = Experiments.report(context, CarMake.GEELY, nowMillis = 120_000L)
        assertEquals(Experiments.all.size + 1, report.size)
        // Out of Experiments in 1.5.0: no report line of their own any more.
        assertFalse(report.toString(), report.any { it.startsWith("wifi_single_channel:") || it.startsWith("boot_repair:") ||
            it.startsWith("cluster_music:") || it.startsWith("call_card:") })
        assertTrue(report.first(), report.first().startsWith("enabled "))
        assertTrue(report.toString(), report.any { it.startsWith("speech_without_low_rates: on, changed ") && it.endsWith("(2 min ago)") })
        assertTrue(report.toString(), report.any { it == "mconfig_commands: off, never changed" })
        assertEquals("exp active: " + Experiments.enabled(context, CarMake.GEELY).joinToString(", ") { it.key },
            ExperimentLog.activeLine(context, CarMake.GEELY))
    }

    @Test fun promotedFeaturesAreSettingsNotExperiments() {
        // Promoted in 1.4.0 (they keep their `exp <key>:` run-time lines); Smooth video was removed.
        val promoted = setOf(ExperimentKeys.CLUSTER_MAP, ExperimentKeys.HUD_MAP, ExperimentKeys.DIRECT_VIDEO_OUTPUT,
            ExperimentKeys.LOW_LATENCY_DECODER, ExperimentKeys.BUFFERED_MUSIC)
        val keys = Experiments.all.map { it.key }.toSet()
        assertEquals(emptySet<String>(), keys intersect promoted)
        assertFalse("smooth_video" in keys)
        val report = Experiments.report(context, CarMake.GEELY)
        assertTrue(report.toString(), report.none { line -> promoted.any { line.startsWith("$it: ") } })
    }

    private fun strings(folder: File): Map<String, String> = folder.listFiles { file -> file.extension == "xml" }!!
        .flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) }.map { it.attributes.getNamedItem("name").nodeValue to it.textContent }
        }.toMap()
}
