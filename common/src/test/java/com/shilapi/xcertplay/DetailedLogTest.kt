package com.shilapi.xcertplay

import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.StringWriter
import java.util.Calendar
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DetailedLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()
    private val day = TimeUnit.DAYS.toMillis(1)
    private val bootStart = at(2026, 12, 13, 8, 0, 0)

    @Before fun reset() {
        DetailedLog.resetForTest()
        SessionLogLines.sink = null
        ExperimentKeys.sink = null
    }

    @After fun cleanUp() {
        DetailedLog.resetForTest()
        SessionLogLines.sink = null
        ExperimentKeys.sink = null
        ExperimentKeys.detailedLogOn = { false }
    }

    private fun store(directory: File, boot: String, started: Long = bootStart, now: Long = started + 60_000,
        partBytes: Long = DetailedLog.PART_BYTES, maxBytes: Long = DetailedLog.MAX_BYTES) =
        DetailedLogStore(directory, bootKey = { boot }, bootStarted = { started }, now = { now },
            partBytes = partBytes, maxBytes = maxBytes)

    @Test fun oneBootKeepsOneFileAcrossNewProcesses() {
        val directory = folder.newFolder("detailed")
        store(directory, "count:7").apply { write("first process"); close() }
        // A new DiPlay process of the same boot sees another boot start (the clock moved): it continues the file.
        store(directory, "count:7", started = bootStart + 90_000).apply { write("second process"); close() }
        val files = DetailedLogStore.files(directory)
        assertEquals(listOf("boot-2026-12-13_08-00-00.log"), files.map { it.name })
        assertEquals(listOf("first process", "second process"), files.single().readLines())
    }

    @Test fun eachBootStartsItsOwnFile() {
        val directory = folder.newFolder("detailed")
        store(directory, "count:7").apply { write("boot seven"); close() }
        store(directory, "count:8", started = bootStart + 3_600_000).apply { write("boot eight"); close() }
        store(directory, "count:9", started = bootStart + 7_200_000).apply { write("boot nine"); close() }
        assertEquals(listOf("boot-2026-12-13_08-00-00.log", "boot-2026-12-13_09-00-00.log", "boot-2026-12-13_10-00-00.log"),
            DetailedLogStore.files(directory).map { it.name })
    }

    @Test fun aFullFileContinuesInTheNextPartOfTheSameBoot() {
        val directory = folder.newFolder("detailed")
        store(directory, "count:7", partBytes = 100).apply {
            repeat(5) { write("line $it " + "x".repeat(30)) }
            close()
        }
        val names = DetailedLogStore.files(directory).map { it.name }
        assertEquals(listOf("boot-2026-12-13_08-00-00.log", "boot-2026-12-13_08-00-00-part2.log",
            "boot-2026-12-13_08-00-00-part3.log"), names)
        assertTrue(DetailedLogStore.files(directory).all { it.length() <= 100 })
    }

    @Test fun theOldestFilesGoFirstOnceTheLogOutgrowsItsLimit() {
        val directory = folder.newFolder("detailed")
        val now = bootStart
        val old = listOf(3, 2, 1).map { daysAgo ->
            File(directory, DetailedLogStore.fileName(now - daysAgo * day, 1)).apply {
                writeText("y".repeat(400))
                setLastModified(now - daysAgo * day)
            }
        }
        // 1200 bytes stored; a 1000-byte log with 100-byte parts keeps at most 900 before a new file.
        store(directory, "count:9", started = now, now = now, partBytes = 100, maxBytes = 1000).apply { write("new boot"); close() }
        assertFalse(old[0].exists())
        assertTrue(old[1].exists())
        assertTrue(old[2].exists())
        assertEquals(3, DetailedLogStore.files(directory).size)
    }

    @Test fun filesPastSevenDaysGoWhenANewBootStartsEvenIfTheLogIsSmall() {
        val directory = folder.newFolder("detailed")
        val now = bootStart
        fun file(daysAgo: Long, hoursAgo: Long = 0) = File(directory, DetailedLogStore.fileName(now - daysAgo * day, 1)).apply {
            writeText("z".repeat(10)); setLastModified(now - daysAgo * day - hoursAgo * 3_600_000)
        }
        val expired = file(9)
        val justExpired = file(7, hoursAgo = 1)
        val kept = file(6)
        store(directory, "count:9", started = now, now = now).apply { write("new boot"); close() }
        assertFalse(expired.exists())
        assertFalse(justExpired.exists())
        assertTrue(kept.exists())
        val current = DetailedLogStore.files(directory).last()
        assertEquals(listOf(kept, current), DetailedLogStore.files(directory))
        assertTrue(current.readText(), current.readText().contains("Detailed log: removed 2 files older than 7 days"))
    }

    @Test fun withinSevenDaysTheSizeLimitStillRemovesTheOldestFirst() {
        val directory = folder.newFolder("detailed")
        val now = bootStart
        val files = (4 downTo 1).map { daysAgo ->
            File(directory, DetailedLogStore.fileName(now - daysAgo * day, 1)).apply {
                writeText("b".repeat(100)); setLastModified(now - daysAgo * day)
            }
        }
        // Everything fits: nothing goes.
        assertEquals(0, store(directory, "count:1", now = now, partBytes = 100, maxBytes = 10_000).prune(keep = null))
        assertEquals(files, DetailedLogStore.files(directory))
        // Over the limit: oldest first, until one more part fits.
        assertEquals(3, store(directory, "count:1", now = now, partBytes = 100, maxBytes = 200).prune(keep = null))
        assertEquals(listOf(files.last()), DetailedLogStore.files(directory))
    }

    @Test fun theFirstLineAfterSwitchingOnRemovesExpiredFiles() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 44)
        DetailedLog.init(context)
        DetailedLog.setEnabled(context, true)
        assertTrue(DetailedLog.awaitIdle())
        DetailedLog.setEnabled(context, false)
        val directory = DetailedLog.directory(context)
        val stale = File(directory, DetailedLogStore.fileName(System.currentTimeMillis() - 10 * day, 1)).apply {
            writeText("old\n"); setLastModified(System.currentTimeMillis() - 10 * day)
        }
        DetailedLog.setEnabled(context, true)
        assertTrue(DetailedLog.awaitIdle())
        assertFalse(stale.exists())
        assertEquals(1, DetailedLogStore.files(directory).size)
    }

    @Test fun summaryTellsSinceWhenHowManyAndHowLarge() {
        val directory = folder.newFolder("detailed")
        store(directory, "count:1").apply { write("12345"); close() }
        store(directory, "count:2", started = bootStart + day).apply { write("6789"); close() }
        val summary = DetailedLogStore.summary(directory)
        assertEquals(2, summary.files)
        assertEquals(11L, summary.bytes)
        assertEquals(bootStart, summary.since)
        assertNull(DetailedLogStore.summary(folder.newFolder("empty")).since)
    }

    @Test fun linesGetTheirDateAndMidnightKeepsYesterdays() {
        val now = at(2026, 12, 13, 0, 0, 1)
        assertEquals("2026-12-12 23:59:59.900  late", DetailedLog.stamp("23:59:59.900  late", now))
        assertEquals("2026-12-13 00:00:00.500  early", DetailedLog.stamp("00:00:00.500  early", now))
        assertTrue(DetailedLog.stamp("DiPlay log started", now).startsWith("2026-12-13 00:00:01.000  "))
    }

    @Test fun offTheDetailedLogKeepsNothingAndDetailIsSilent() {
        val lines = mutableListOf<String>()
        SessionLogLines.sink = { lines += it }
        DetailedLog.init(context)
        ExperimentLog.detail(context, ExperimentKeys.CALL_KEYS, "key 5 up left to the car")
        ExperimentKeys.detail(ExperimentKeys.PHONE_AUDIO_ROUTE, "Telecom call ended")
        DetailedLog.append("12:00:00.000  a session line")
        assertTrue(DetailedLog.awaitIdle())
        assertEquals(emptyList<String>(), lines)
        assertFalse(DetailedLog.directory(context).exists())

        ExperimentLog.event(context, ExperimentKeys.CALL_KEYS, "applied: key 5 answer sent=true")
        assertEquals(listOf("exp call_keys: applied: key 5 answer sent=true"), lines)
    }

    @Test fun onAReconnectAndANewProcessContinueTheBootsFile() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 42)
        DetailedLog.init(context)
        DetailedLog.setEnabled(context, true)
        val logs = File(context.filesDir, "logs").apply { mkdirs() }
        // Two CarPlay windows in a row: the session log rotates, the detailed log does not.
        for (window in 1..2) {
            SessionLogFile(File(logs, "diplay.log")).apply {
                reset("DiPlay log started window $window")
                appendNow("10:00:0$window.000  exp call_keys: key 5 up left to the car")
                close()
            }
        }
        assertTrue(DetailedLog.awaitIdle())
        // A new DiPlay process of the same boot.
        DetailedLog.resetForTest()
        DetailedLog.init(context)
        ExperimentLog.detail(context, ExperimentKeys.CALL_KEYS, "after the restart")
        SessionLogLines.awaitIdle()
        assertTrue(DetailedLog.awaitIdle())

        val files = DetailedLogStore.files(DetailedLog.directory(context))
        assertEquals(1, files.size)
        val text = files.single().readText()
        assertTrue(text, text.contains("DiPlay log started window 1"))
        assertTrue(text, text.contains("DiPlay log started window 2"))
        assertTrue(text, Regex("\\d{4}-\\d\\d-\\d\\d 10:00:02.000  exp call_keys: key 5 up left to the car").containsMatchIn(text))
        assertTrue(text, text.contains("exp call_keys: after the restart"))
        assertTrue(text, text.contains("Detailed log: off → on"))
    }

    @Test fun turningItOffIsTheLastLineAndNothingFollows() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 43)
        DetailedLog.init(context)
        DetailedLog.setEnabled(context, true)
        SessionLogLines.awaitIdle()
        DetailedLog.setEnabled(context, false)
        ExperimentLog.event(context, ExperimentKeys.CALL_KEYS, "applied: after off")
        SessionLogLines.awaitIdle()
        assertTrue(DetailedLog.awaitIdle())
        val text = DetailedLogStore.files(DetailedLog.directory(context)).single().readText()
        assertTrue(text, text.trimEnd().endsWith("Detailed log: on → off"))
        assertFalse(text.contains("after off"))
    }

    @Test fun theWholeLogIsCopiedFileByFileAndRedactedAgain() {
        val directory = folder.newFolder("detailed")
        store(directory, "count:1").apply { write("first boot"); write("phone 00:11:22:33:44:55"); close() }
        store(directory, "count:2", started = bootStart + day).apply { write("second boot"); write("password=secret"); close() }
        val out = StringWriter()
        DetailedLogStore.copyAll(directory, out)
        assertEquals("--- detailed boot-2026-12-13_08-00-00.log ---\nfirst boot\nphone [address]\n" +
            "--- detailed boot-2026-12-14_08-00-00.log ---\nsecond boot\n", out.toString())
    }

    @Test fun thePhonePageOffersTheFullLogOnlyWhileTheLogIsOnAndHasFiles() {
        DetailedLog.init(context)
        val directory = DetailedLog.directory(context)
        assertNull("off and empty", DetailedLog.download(context) { "report" })
        // Two boots within the last seven days, so switching on keeps them.
        val now = System.currentTimeMillis()
        store(directory, "count:1", started = now - 2 * day).apply { write("first boot"); close() }
        store(directory, "count:2", started = now - day).apply { write("second boot"); close() }
        assertNull("off, files left from before", DetailedLog.download(context) { "report" })

        DetailedLog.setEnabled(context, true)
        DetailedLog.awaitIdle()
        var reportBuilt = 0
        val body = DetailedLog.download(context) { reportBuilt++; "REPORT" }!!
        assertEquals("the report waits for the download", 0, reportBuilt)
        val text = java.io.ByteArrayOutputStream().also { body.writeTo(it) }.toString("UTF-8")
        assertEquals(1, reportBuilt)
        assertTrue(text, text.startsWith("REPORT\n--- Detailed log, every file (one per boot of the head unit) ---\n--- detailed boot-"))
        val first = text.indexOf("first boot")
        val second = text.indexOf("second boot")
        val switched = text.indexOf("Detailed log: off → on")
        assertTrue(text, first in 0 until second && second < switched)
    }

    @Test fun aSessionStartsWithItsExperimentsAndSettingsAndEndsWithASummary() {
        val lines = mutableListOf<String>()
        SessionLogLines.sink = { lines += it }
        DetailedLog.init(context)
        AirPlayPersistence.saveSmoothVideo(context, true)
        ExperimentLog.toggled(context, ExperimentKeys.SMOOTH_VIDEO, true, nowMillis = at(2026, 12, 10, 9, 30, 0))
        val make = com.shilapi.xcertplay.setup.CarMake.current(context)

        // Off: a session leaves nothing extra.
        lines.clear()
        ExperimentLog.sessionStarted(context, make)
        ExperimentLog.sessionEnded(context, make)
        assertEquals(emptyList<String>(), lines)

        DetailedLog.setEnabled(context, true)
        lines.clear()
        ExperimentLog.sessionStarted(context, make)
        assertTrue(lines.toString(), "exp smooth_video: on since 2026-12-10 09:30" in lines)
        assertTrue(lines.toString(), "settings xcertplay_airplay.smooth_video=true" in lines)
        ExperimentLog.event(context, ExperimentKeys.SMOOTH_VIDEO, "applied SurfaceView")
        ExperimentLog.detail(context, ExperimentKeys.SMOOTH_VIDEO, "delay 40 ms")
        ExperimentLog.event(context, ExperimentKeys.SMOOTH_VIDEO, "refused: the video stays on TextureView")
        lines.clear()
        ExperimentLog.sessionEnded(context, make)
        ExperimentLog.sessionEnded(context, make)
        assertEquals(listOf("exp smooth_video: session summary events=3 applied=1 refused=1 fallback=0 errors=0"), lines)
    }

    private fun at(year: Int, month: Int, dayOfMonth: Int, hour: Int, minute: Int, second: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, dayOfMonth, hour, minute, second)
        }.timeInMillis
}
