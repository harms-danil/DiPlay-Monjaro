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
        "values" to "(experimental)", "values-es" to "(experimental)", "values-ar" to "(تجريبي)",
        "values-it" to "(sperimentale)", "values-ru" to "(экспериментально)", "values-uk" to "(експериментально)",
        "values-tr" to "(deneysel)", "values-zh-rCN" to "（实验性）", "values-zh-rTW" to "（實驗性）",
        "values-ja" to "（実験的機能）", "values-ko" to "(실험 기능)",
    )

    /** Suffixed strings that are not a setting: the CarPlay window's own menu, and choices inside an experiment. */
    private val notSettings = setOf("settings_swipe_advanced", "iphone_corner_mask_mode", "cluster_small_window_auto")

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
        val geely = SettingsInformationArchitecture.hiddenExperiments(CarMake.GEELY)
        listOf(ExperimentKeys.AMBIENT_LIGHTING, ExperimentKeys.FCE_CLUSTER_GUIDANCE, ExperimentKeys.ADB_CLUSTER,
            ExperimentKeys.PLATFORM21_CLUSTER).forEach { assertTrue(it, it in geely) }
        assertFalse(ExperimentKeys.WIFI_SINGLE_CHANNEL in geely)
        assertFalse(ExperimentKeys.CLUSTER_MAP in geely)
        assertEquals(setOf(ExperimentKeys.WIFI_SINGLE_CHANNEL), SettingsInformationArchitecture.hiddenExperiments(CarMake.BYD))
        assertTrue(SettingsInformationArchitecture.hiddenExperiments(CarMake.OTHER).isEmpty())
        val keys = Experiments.all.map { it.key }.toSet()
        CarMake.entries.forEach { assertTrue(keys.containsAll(SettingsInformationArchitecture.hiddenExperiments(it))) }
        assertFalse(Experiments.shown(context, CarMake.GEELY).any { it.key == ExperimentKeys.AMBIENT_LIGHTING })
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
        ExperimentLog.event(context, ExperimentKeys.SMOOTH_VIDEO, "applied")
        SessionLogLines.awaitIdle()
        assertEquals(SessionLogFile.MAX_BYTES, file.length())
    }

    @Test fun aSwitchWithoutASessionGoesToTheLastSessionLog() {
        ExperimentLog.toggled(context, ExperimentKeys.SMOOTH_VIDEO, true, nowMillis = 1_000L)
        ExperimentLog.event(context, ExperimentKeys.SMOOTH_VIDEO, "applied decoder=c2.test")
        SessionLogLines.awaitIdle()
        val lines = File(context.filesDir, "logs/diplay.log").readLines()
        assertTrue(lines.toString(), lines[0].endsWith("  exp smooth_video: off → on"))
        assertTrue(lines.toString(), lines[1].endsWith("  exp smooth_video: applied decoder=c2.test"))
        assertEquals(1_000L, ExperimentLog.changedAt(context, ExperimentKeys.SMOOTH_VIDEO))
    }

    @Test fun aSwitchDuringASessionGoesToItsLog() {
        val lines = mutableListOf<String>()
        SessionLogLines.sink = { lines += it }
        ExperimentLog.toggled(context, ExperimentKeys.CLUSTER_MAP, false, reason = "turn off all")
        assertEquals(listOf("exp cluster_map: on → off (turn off all)"), lines)
        assertFalse(File(context.filesDir, "logs/diplay.log").exists())
    }

    @Test fun theReportListsEveryExperimentWithItsStateAndLastChange() {
        AirPlayPersistence.saveSmoothVideo(context, true)
        ExperimentLog.toggled(context, ExperimentKeys.SMOOTH_VIDEO, true, nowMillis = 0L)
        ExperimentLog.action(context, ExperimentKeys.WIFI_SINGLE_CHANNEL, "check → OFF", nowMillis = 0L)
        val report = Experiments.report(context, CarMake.GEELY, nowMillis = 120_000L)
        assertEquals(Experiments.all.size + 1, report.size)
        assertTrue(report.first(), report.first().startsWith("enabled "))
        assertTrue(report.toString(), report.any { it.startsWith("smooth_video: on, changed ") && it.endsWith("(2 min ago)") })
        assertTrue(report.toString(), report.any { it.startsWith("wifi_single_channel: action, last check → OFF at ") })
        assertTrue(report.toString(), report.any { it.startsWith("ambient_lighting: off, hidden on GEELY") })
        assertTrue(report.toString(), report.any { it == "side_panel: off, never changed" })
        assertEquals("exp active: " + Experiments.enabled(context, CarMake.GEELY).joinToString(", ") { it.key },
            ExperimentLog.activeLine(context, CarMake.GEELY))
    }

    private fun strings(folder: File): Map<String, String> = folder.listFiles { file -> file.extension == "xml" }!!
        .flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) }.map { it.attributes.getNamedItem("name").nodeValue to it.textContent }
        }.toMap()
}
