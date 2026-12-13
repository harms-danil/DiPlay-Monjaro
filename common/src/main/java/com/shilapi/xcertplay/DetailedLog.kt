package com.shilapi.xcertplay

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.shilapi.xcertplay.backup.StreamedBody
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The detailed log, a switch on the Diagnostics page. Off, nothing changes: the session log keeps its eight
 * rotating files. On, every line that reaches the session log is also kept here, with its date, in one file per
 * boot of the head unit: a reconnect, a new DiPlay process or waking from sleep continue the same file; a new
 * boot starts a new one. A file is kept at most [MAX_DAYS] days after its last line, whether the log is on or
 * off: files past their days go when DiPlay starts, when the Diagnostics page or the report reads the summary, and
 * when a file is opened. Until then both the head unit's "Save the log for the whole time" and the phone page's
 * "Full log" offer them, on or off. [MAX_BYTES] is a safety limit on top, and the oldest files go first to stay
 * under it. Lines arrive redacted, as the session log writes them.
 */
internal object DetailedLog {
    private const val PREFS = "diplay_detailed_log"
    private const val KEY_ENABLED = "enabled"
    /** A file whose last line is older than this goes when the next file is opened. */
    const val MAX_DAYS = 7
    const val MAX_BYTES = 32L * 1024 * 1024
    /** A boot whose file grows past this continues in the next part of the same boot. */
    const val PART_BYTES = 4L * 1024 * 1024
    private const val DIRECTORY = "detailed"
    private const val MAX_PENDING = 4096

    @Volatile private var appContext: Context? = null
    @Volatile private var enabledCache: Boolean? = null
    @Volatile private var storeInstance: DetailedLogStore? = null
    private val writer = BoundedDiagnosticWriter<String>(MAX_PENDING) { line -> writeLine(line) }
    /** Orders the switch against [append]: no line is queued after "on → off". */
    private val switchLock = Any()
    /** Lines the queue had dropped when the file last said so; writer thread only. */
    private var droppedReported = 0L

    /** Every DiPlay entry point calls it; lines before the first call have no file to go to and are skipped. */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext ?: context
        appContext = app
        // The shared module's experiments (phone audio, video) write their lines through these.
        ExperimentKeys.detailedLogOn = { enabled(app) }
        ExperimentKeys.sink = { line -> ExperimentLog.eventLine(app, line) }
        ExperimentKeys.counter = { key, event -> ExperimentLog.countOnly(key, event) }
        // Files past their days go even while the log is off; off the main thread, it reads the disk.
        Thread({ runCatching { removeExpired(app) } }, "diplay-detailed-expiry").apply { isDaemon = true }.start()
    }

    fun enabled(context: Context): Boolean = enabledCache
        ?: prefs(context).getBoolean(KEY_ENABLED, false).also { enabledCache = it }

    /** The switch is logged while the log is on, so both ends of a detailed stretch are in it. */
    fun setEnabled(context: Context, on: Boolean) {
        init(context)
        if (on == enabled(context)) return
        if (on) {
            prefs(context).edit().putBoolean(KEY_ENABLED, true).apply()
            enabledCache = true
            // The first line after switching on opens the file again, and that removes files past their days.
            storeInstance?.close()
            SessionLogLines.append(context, "Detailed log: off → on")
        } else {
            // Straight into the detailed log: a line on its way through the session log would arrive after "off".
            // The queue keeps the order and [append] queues nothing after it, so the tap never waits for disk.
            synchronized(switchLock) {
                writer.enqueue(stamp(SWITCHED_OFF, System.currentTimeMillis()))
                enabledCache = false
            }
            prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
            SessionLogLines.append(context, SWITCHED_OFF)
        }
    }

    /**
     * One redacted line of the session log. Never waits for disk. A line that starts with the time of day gets
     * the date in front; any other line (a log header, "lines dropped") gets the full time.
     */
    fun append(line: String, nowMillis: Long = System.currentTimeMillis()) {
        val context = appContext ?: return
        if (!enabled(context)) return
        val stamped = stamp(line, nowMillis)
        synchronized(switchLock) { if (enabledCache == true) writer.enqueue(stamped) }
    }

    /** Writer thread: [line] into the file, after a note of the lines the full queue had to drop. */
    private fun writeLine(line: String) {
        val store = store() ?: return
        val dropped = writer.droppedCount
        if (dropped > droppedReported) {
            store.write("${fullTime(System.currentTimeMillis())}  Detailed log: ${dropped - droppedReported} lines dropped, " +
                "the disk was slower than the log")
            droppedReported = dropped
        }
        store.write(line)
    }

    /** Waits, at most 2 s, for lines on their way to the file: before an export, and in tests. */
    fun awaitIdle(timeoutMillis: Long = 2_000): Boolean = writer.awaitIdle(timeoutMillis)

    data class Summary(val files: Int, val bytes: Long, val since: Long?)

    /**
     * For the Diagnostics page and the report: how many files, how large, and since when. Reads the disk, and
     * removes files past their days first, so what it counts is what an export would save.
     */
    fun summary(context: Context): Summary {
        removeExpired(context)
        return DetailedLogStore.summary(directory(context))
    }

    /**
     * Files past [MAX_DAYS], on or off; never the file lines go to now. Through the store and under its lock,
     * so a part the writer is opening at that moment is never removed. Returns how many went.
     */
    fun removeExpired(context: Context): Int {
        init(context)
        return store()?.removeExpired() ?: DetailedLogStore.removeExpired(directory(context), System.currentTimeMillis())
    }

    /** The whole detailed log, file after file, for "Save the log for the whole time". */
    fun writeAll(context: Context, out: Writer) {
        awaitIdle()
        DetailedLogStore.copyAll(directory(context), out)
    }

    /** What "Save the whole log" saves and the phone page's "Full log" downloads: the report, then every file. */
    fun writeWithReport(context: Context, report: String, out: Writer) {
        out.write(report)
        out.write("\n--- Detailed log, every file (one per boot of the head unit) ---\n")
        writeAll(context, out)
    }

    /**
     * The latest lines of the detailed log, at most [maxBytes] of its newest file, redacted again: what "View"
     * shows after the whole log was saved, since a 32 MB file does not fit a dialog. Reads the disk.
     */
    fun latestLines(context: Context, maxBytes: Int = 64 * 1024): String {
        awaitIdle(500)
        return DetailedLogStore.latestLines(directory(context), maxBytes)
    }

    /**
     * While the log has a file, on or off, the phone page offers it as "Full log": the same files the head
     * unit's "Save the log for the whole time" saves.
     */
    fun hasDownload(context: Context): Boolean = summary(context).files > 0

    /**
     * The phone page's "Full log", built from [report] only once it is downloaded. Null while the log has no
     * file: the page then hides the link and the route answers 404.
     */
    fun download(context: Context, report: () -> String): StreamedBody? {
        if (!hasDownload(context)) return null
        return StreamedBody { stream ->
            val out = java.io.OutputStreamWriter(stream, Charsets.UTF_8)
            writeWithReport(context, report(), out)
            out.flush()
        }
    }

    internal fun directory(context: Context) = File(File(context.applicationContext.filesDir, "logs"), DIRECTORY)

    /** [line] with its date. A time of day later than [nowMillis] by hours was stamped before midnight. */
    internal fun stamp(line: String, nowMillis: Long): String {
        val time = TIME_OF_DAY.matchAt(line, 0) ?: return fullTime(nowMillis) + "  " + line
        val (hours, minutes, seconds) = time.destructured
        val lineSecond = hours.toInt() * 3600 + minutes.toInt() * 60 + seconds.toInt()
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = nowMillis }
        val nowSecond = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 3600 +
            calendar.get(java.util.Calendar.MINUTE) * 60 + calendar.get(java.util.Calendar.SECOND)
        if (lineSecond - nowSecond > 12 * 3600) calendar.add(java.util.Calendar.DAY_OF_MONTH, -1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar.time) + " " + line
    }

    internal fun fullTime(millis: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(millis))

    private fun store(): DetailedLogStore? {
        storeInstance?.let { return it }
        val context = appContext ?: return null
        return synchronized(this) {
            storeInstance ?: DetailedLogStore(directory(context), bootKey = { bootKey(context) },
                bootStarted = { System.currentTimeMillis() - SystemClock.elapsedRealtime() }).also { storeInstance = it }
        }
    }

    /**
     * One value per boot of the head unit: Android's boot counter; the kernel's boot id where the counter is
     * missing; otherwise when the boot began, to the minute, which a clock set after boot can move.
     */
    private fun bootKey(context: Context): String {
        val count = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }
            .getOrDefault(-1)
        if (count >= 0) return "count:$count"
        val id = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrNull()
        if (!id.isNullOrEmpty()) return "id:$id"
        return "start:" + (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000L
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val SWITCHED_OFF = "Detailed log: on → off"
    private val TIME_OF_DAY = Regex("(\\d\\d):(\\d\\d):(\\d\\d)\\.\\d\\d\\d")

    /** Tests only: forget the process state, as a new DiPlay process would. */
    internal fun resetForTest() {
        awaitIdle()
        droppedReported = writer.droppedCount
        appContext = null
        enabledCache = null
        storeInstance?.close()
        storeInstance = null
    }
}

/**
 * The files of the detailed log in [directory]: `boot-<when the boot began>.log`, then `-part2`, `-part3` … once
 * a part reaches [partBytes]. Which boot the newest file belongs to is kept in [STATE], so a new process of the
 * same boot continues it. Thread-safe; one instance per process.
 */
internal class DetailedLogStore(
    val directory: File,
    private val bootKey: () -> String,
    private val bootStarted: () -> Long,
    private val now: () -> Long = System::currentTimeMillis,
    private val partBytes: Long = DetailedLog.PART_BYTES,
    private val maxBytes: Long = DetailedLog.MAX_BYTES,
) {
    private var started = 0L
    private var file: File? = null
    private var stream: FileOutputStream? = null
    private var size = 0L

    @Synchronized
    fun write(line: String) {
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        try {
            val out = target(bytes.size)
            out.write(bytes)
            size += bytes.size
        } catch (_: Exception) {
            close()
        }
    }

    /** The open file of this boot; a new part when this one would grow past [partBytes]. */
    private fun target(incoming: Int): FileOutputStream {
        if (started == 0L) started = resolveBoot()
        stream?.let { open -> if (size == 0L || size + incoming <= partBytes) return open }
        close()
        directory.mkdirs()
        val next = nextPart(incoming)
        val expired = removeExpired()
        val forSize = if (!next.exists()) prune(keep = next) else 0
        size = next.length()
        file = next
        val out = FileOutputStream(next, true)
        stream = out
        val notes = listOfNotNull(
            "removed $expired files older than ${DetailedLog.MAX_DAYS} days".takeIf { expired > 0 },
            "removed $forSize files to stay under ${maxBytes / (1024 * 1024)} MB".takeIf { forSize > 0 },
        )
        for (text in notes) {
            val note = "${DetailedLog.fullTime(now())}  Detailed log: $text\n".toByteArray(Charsets.UTF_8)
            out.write(note)
            size += note.size
        }
        return out
    }

    /**
     * The part this boot continues in: its newest part while [incoming] still fits, else the one after it. Never
     * an earlier number: once the size limit or the days removed part 1, a reused name would sort a later
     * stretch of the boot before an earlier one.
     */
    private fun nextPart(incoming: Int): File {
        val prefix = fileName(started, 1).removeSuffix(".log")
        val newest = files(directory).filter { it.name == "$prefix.log" || it.name.startsWith("$prefix-part") }
            .maxByOrNull { partOf(it) } ?: return File(directory, fileName(started, 1))
        return if (newest.length() + incoming <= partBytes) newest else File(directory, fileName(started, partOf(newest) + 1))
    }

    /**
     * Removes every file whose last line is more than [DetailedLog.MAX_DAYS] days old. Runs whenever a file is
     * opened: the first line of a boot or of a process, the first line after switching the log on, a new part.
     */
    @Synchronized
    fun removeExpired(): Int = removeExpired(directory, now(), keep = file)

    /** When this boot began, as the first process of the boot saw it; a new boot is recorded here. */
    private fun resolveBoot(): Long {
        val key = bootKey()
        val state = File(directory, STATE)
        val saved = runCatching { state.readLines() }.getOrNull()
        val savedStart = saved?.getOrNull(1)?.toLongOrNull()
        if (saved?.firstOrNull() == key && savedStart != null && savedStart > 0) return savedStart
        val start = bootStarted().coerceAtLeast(1L)
        directory.mkdirs()
        runCatching { state.writeText("$key\n$start\n") }
        return start
    }

    /**
     * The safety limit: oldest first until the log, with room for one more part, fits in [maxBytes]. Returns how
     * many files went; that happens only when the log grows faster than [DetailedLog.MAX_DAYS] days allow.
     */
    @Synchronized
    fun prune(keep: File? = file): Int {
        val candidates = files(directory).filter { it != keep }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        var total = files(directory).sumOf { it.length() }
        val budget = maxBytes - partBytes
        var removed = 0
        for (candidate in candidates) {
            if (total <= budget) break
            val length = candidate.length()
            if (!candidate.delete()) continue
            total -= length
            removed++
        }
        return removed
    }

    @Synchronized
    fun close() {
        runCatching { stream?.close() }
        stream = null
        file = null
        size = 0L
    }

    /** The file lines go to now; null before the first line. */
    @Synchronized
    fun currentFile(): File? = file

    companion object {
        const val STATE = "boot.state"
        private const val PREFIX = "boot-"
        private const val NAME_TIME_LENGTH = 19

        /**
         * Before this, a file's date is the head unit's clock reset, not when its last line was written: the
         * detailed log did not exist yet (DiPlay 1.2.1, December 2026). Such a file never counts as past its
         * days; the size limit, oldest first, still removes it.
         */
        val CLOCK_FLOOR: Long = java.util.Calendar.getInstance().apply { clear(); set(2026, java.util.Calendar.DECEMBER, 1) }.timeInMillis

        /**
         * Android sets a reset clock to when the firmware was built, which can be later than [CLOCK_FLOOR], and
         * runs on from there until the network or GPS sets it. Files of that stretch carry dates just after the
         * build: two days covers a drive under a reset clock, and no firmware reaches a car that soon after it was built.
         */
        fun clockFloor(firmwareBuilt: Long = android.os.Build.TIME): Long =
            maxOf(CLOCK_FLOOR, firmwareBuilt + TimeUnit.DAYS.toMillis(RESET_CLOCK_DAYS))

        private const val RESET_CLOCK_DAYS = 2L

        /** Files whose last line is more than [DetailedLog.MAX_DAYS] days before [now]; never [keep]. */
        fun removeExpired(directory: File, now: Long, keep: File? = null, floor: Long = clockFloor()): Int {
            val cutoff = now - TimeUnit.DAYS.toMillis(DetailedLog.MAX_DAYS.toLong())
            return files(directory).count { file ->
                val written = file.lastModified()
                file != keep && written > floor && written < cutoff && file.delete()
            }
        }

        fun fileName(bootStarted: Long, part: Int): String =
            PREFIX + nameFormat().format(Date(bootStarted)) + (if (part > 1) "-part$part" else "") + ".log"

        /** The files of the detailed log in boot order, each boot's parts in order. */
        fun files(directory: File): List<File> =
            directory.listFiles { file -> file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(".log") }
                ?.sortedWith(compareBy<File> { it.name.take(PREFIX.length + NAME_TIME_LENGTH) }.thenBy { partOf(it) })
                .orEmpty()

        internal fun partOf(file: File): Int =
            file.name.removeSuffix(".log").substringAfterLast("-part", "1").toIntOrNull() ?: 1

        /** The boot time in a file's name. */
        fun startOf(file: File): Long? = runCatching {
            nameFormat().parse(file.name.removePrefix(PREFIX).take(NAME_TIME_LENGTH))?.time
        }.getOrNull()

        fun summary(directory: File): DetailedLog.Summary {
            val files = files(directory)
            return DetailedLog.Summary(files.size, files.sumOf { it.length() },
                files.firstOrNull()?.let { startOf(it) ?: it.lastModified() })
        }

        /**
         * Copies every file to [out], one line at a time, so a 32 MB log never becomes one string. Each line is
         * redacted again, as the report does with the session logs.
         */
        fun copyAll(directory: File, out: Writer) {
            for (file in files(directory)) {
                // Pruned since the list was read: nothing to copy. A failing [out] still ends the export.
                val reader = try { file.bufferedReader(Charsets.UTF_8) } catch (_: java.io.IOException) { continue }
                out.write("--- detailed ${file.name} ---\n")
                reader.useLines { lines ->
                    lines.forEach { line -> DiagnosticRedactor.redact(line)?.let { out.write(it); out.write("\n") } }
                }
            }
        }

        /**
         * The end of the file written last, whole lines only, each redacted again; empty without a file. By
         * date, not name: a boot that began under a reset clock has an early name and may still be the one written.
         */
        fun latestLines(directory: File, maxBytes: Int): String {
            val file = files(directory).maxByOrNull { it.lastModified() } ?: return ""
            val bytes = runCatching {
                java.io.RandomAccessFile(file, "r").use { input ->
                    val start = (input.length() - maxBytes).coerceAtLeast(0L)
                    input.seek(start)
                    ByteArray((input.length() - start).toInt()).also { input.readFully(it) } to (start > 0)
                }
            }.getOrNull() ?: return ""
            val lines = String(bytes.first, Charsets.UTF_8).split('\n')
            // A start inside the file cut its first line.
            val whole = if (bytes.second) lines.drop(1) else lines
            return "--- detailed ${file.name}, latest lines ---\n" +
                whole.filter { it.isNotEmpty() }.mapNotNull { DiagnosticRedactor.redact(it) }.joinToString("\n")
        }

        private fun nameFormat() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    }
}
