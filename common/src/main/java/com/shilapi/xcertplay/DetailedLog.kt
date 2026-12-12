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
 * boot starts a new one. A file is kept at most [MAX_DAYS] days after its last line; [MAX_BYTES] is a safety
 * limit on top, and the oldest files go first to stay under it. Lines arrive redacted, as the session log writes them.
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
    private val writer = BoundedDiagnosticWriter<String>(MAX_PENDING) { line -> store()?.write(line) }

    /** Every DiPlay entry point calls it; lines before the first call have no file to go to and are skipped. */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext ?: context
        appContext = app
        // The shared module's experiments (phone audio, video) write their lines through these.
        ExperimentKeys.detailedLogOn = { enabled(app) }
        ExperimentKeys.sink = { line -> ExperimentLog.eventLine(app, line) }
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
            writer.enqueue(stamp(SWITCHED_OFF, System.currentTimeMillis()))
            // The switch's own tap: a short wait, the line is usually on disk long before.
            awaitIdle(500)
            prefs(context).edit().putBoolean(KEY_ENABLED, false).apply()
            enabledCache = false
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
        writer.enqueue(stamp(line, nowMillis))
    }

    /** Waits, at most 2 s, for lines on their way to the file: before an export, and in tests. */
    fun awaitIdle(timeoutMillis: Long = 2_000): Boolean = writer.awaitIdle(timeoutMillis)

    data class Summary(val files: Int, val bytes: Long, val since: Long?)

    /** For the Diagnostics page: how many files, how large, and since when. Reads the disk. */
    fun summary(context: Context): Summary = DetailedLogStore.summary(directory(context))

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

    /** While the log is on and has a file, the phone page offers it as "Full log". */
    fun hasDownload(context: Context): Boolean = enabled(context) && summary(context).files > 0

    /**
     * The phone page's "Full log", built from [report] only once it is downloaded. Null while the log is off
     * or has no file yet: the page then hides the link and the route answers 404.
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
        var part = 1
        var next = File(directory, fileName(started, part))
        while (next.exists() && next.length() + incoming > partBytes) next = File(directory, fileName(started, ++part))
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
     * Removes every file whose last line is more than [DetailedLog.MAX_DAYS] days old. Runs whenever a file is
     * opened: the first line of a boot or of a process, the first line after switching the log on, a new part.
     */
    @Synchronized
    fun removeExpired(): Int {
        val cutoff = now() - TimeUnit.DAYS.toMillis(DetailedLog.MAX_DAYS.toLong())
        return files(directory).count { it.lastModified() < cutoff && it.delete() }
    }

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

        fun fileName(bootStarted: Long, part: Int): String =
            PREFIX + nameFormat().format(Date(bootStarted)) + (if (part > 1) "-part$part" else "") + ".log"

        /** The files of the detailed log in boot order, each boot's parts in order. */
        fun files(directory: File): List<File> =
            directory.listFiles { file -> file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(".log") }
                ?.sortedWith(compareBy<File> { it.name.take(PREFIX.length + NAME_TIME_LENGTH) }.thenBy { partOf(it) })
                .orEmpty()

        private fun partOf(file: File): Int =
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

        private fun nameFormat() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    }
}
