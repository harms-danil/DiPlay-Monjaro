package com.shilapi.xcertplay.climate

import android.content.Context
import com.shilapi.xcertplay.DetailedLog
import com.shilapi.xcertplay.DiagnosticRedactor
import com.shilapi.xcertplay.ExperimentLog
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.climate.EcarxClimatePort.Companion.hex

/**
 * The diagnostic report's evidence for experiment climate: what the car offers and answers. It only reads:
 * no call here writes to the car's climate.
 *
 * Functions of the whole car (AUTO, A/C, recirculation, defrost, wheel heating) are asked three ways: in the
 * zones the car lists for them, in `ZONE_ALL` (as MConfig+ does) and without a zone (as MPlay does). Each line
 * says which form answered, so climate can use the one this firmware takes.
 */
object ClimateProbe {
    /** How long a saved report waits for the car; the probe makes up to about two hundred calls to it. */
    internal const val TIMEOUT_MILLIS = 5_000L
    internal const val MCONFIG_PACKAGE = "plus.monjaro"
    private const val ADB_TIMEOUT_MILLIS = 2_500
    /** The whole MConfig+ service check, connection included. */
    internal const val MCONFIG_DEADLINE_MILLIS = 3_000L
    private const val NAMES_PER_LINE = 8

    /** Outside and cabin temperatures outside these ranges are the sensor's "no reading" (as MPlay filters them). */
    internal val OUTSIDE_RANGE = -60f..65f
    internal val CABIN_RANGE = -50f..85f

    /** Level constants of `IHvac` printed in hex, by the prefix of their names. */
    private val LEVEL_PREFIXES = listOf(
        "SEAT_HEATING_", "SEAT_VENTILATION_", "FAN_SPEED_", "STEERING_WHEEL_HEAT_", "AUTO_FAN_SETTING_",
        "CIRCULATION_", "BLOWING_MODE_", "TEMPERATURE_UNIT_",
    )

    /**
     * The order the functions are asked in. The car may not answer them all within [TIMEOUT_MILLIS], so the
     * functions of the whole car come first, those 1.2.4 added at their head: the zoned ones answered in 1.2.3.
     */
    internal val ORDER: List<ClimateFunction> = listOf(
        ClimateFunction.POWER, ClimateFunction.AUTO, ClimateFunction.AC, ClimateFunction.RECIRCULATION,
        ClimateFunction.DEFROST_FRONT, ClimateFunction.DEFROST_FRONT_MAX, ClimateFunction.DEFROST_REAR,
        ClimateFunction.WHEEL_HEAT, ClimateFunction.TEMP_DUAL, ClimateFunction.TEMP_UNIT, ClimateFunction.AUTO_FAN_SETTING,
        ClimateFunction.TEMP, ClimateFunction.SEAT_HEAT, ClimateFunction.SEAT_VENT, ClimateFunction.FAN,
        ClimateFunction.BLOWING_MODE,
    )

    /** What the probe thread has done, kept outside it so a timeout still reports the reasons to skip. */
    internal class Progress {
        val skipped: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        @Volatile var started = false
        @Volatile var functionsDone = 0
        @Volatile var finished = false

        /** The `skipped:` line, or null when the SDK was not there to ask. */
        fun line(): String? {
            if (!started) return null
            val reasons = synchronized(skipped) { skipped.toList() }.ifEmpty { listOf("none") }.joinToString("; ")
            return "skipped: $reasons" +
                if (finished) "" else " (timed out after $functionsDone of ${ORDER.size} functions)"
        }
    }

    /** Blocking; for the report thread. Never asks for ADB approval. */
    fun report(context: Context): List<String> {
        val progress = Progress()
        val lines = withTimeout(TIMEOUT_MILLIS) { lines -> probe(EcarxClimatePort(context, rightHandDrive = false), lines, progress) } +
            listOfNotNull(progress.line()) +
            mconfig(installedVersion(context)) { mconfigService(context) }
        runCatching {
            DetailedLog.init(context)
            if (DetailedLog.enabled(context)) logLines(lines).forEach { DetailedLog.append(it) }
        }
        return lines
    }

    /** The probe without a time limit, its `skipped:` line last. */
    internal fun report(port: EcarxClimatePort, lines: MutableList<String> = mutableListOf()): List<String> {
        val progress = Progress()
        probe(port, lines, progress)
        progress.line()?.let { lines += it }
        return lines
    }

    internal fun probe(port: EcarxClimatePort, lines: MutableList<String>, progress: Progress) {
        if (!port.available()) {
            lines += "sdk present=false (${port.unavailableReason()})"
            return
        }
        progress.started = true
        lines += "sdk present=true"
        port.missingMethods().takeIf { it.isNotEmpty() }?.let { lines += "missing methods=${it.joinToString(",")}" }
        constants(port, lines)
        sensors(port, lines)
        for (f in ORDER) {
            if (f == ClimateFunction.TEMP) {
                lines += "temp range=${runCatching { port.tempRange() }.getOrNull() ?: "none"} " +
                    "step=${runCatching { port.tempStep() }.getOrNull() ?: "none"}"
            }
            function(port, f, lines, progress.skipped)
            progress.functionsDone++
        }
        progress.finished = true
    }

    /** `ZONE_ALL`, on/off, the level constants and the `HVAC_FUNC_*` names DiPlay does not ask yet. */
    private fun constants(port: EcarxClimatePort, lines: MutableList<String>) {
        val common = port.functionConstants()
        val (zoneAll, assumed) = port.zoneAll() ?: return
        lines += "constants ZONE_ALL=${hex(zoneAll)}${if (assumed) " (not in the SDK, assumed)" else ""} " +
            "COMMON_VALUE_ON=${common["COMMON_VALUE_ON"]?.let(::hex) ?: "none"} " +
            "COMMON_VALUE_OFF=${common["COMMON_VALUE_OFF"]?.let(::hex) ?: "none"}"
        val hvac = port.hvacConstants()
        for (prefix in LEVEL_PREFIXES) {
            val levels = hvac.filterKeys { it.startsWith(prefix) }.entries.sortedBy { it.value }
            lines += "levels ${prefix.removeSuffix("_")}: " +
                (levels.joinToString(" ") { "${it.key.removePrefix(prefix)}=${hex(it.value)}" }.ifEmpty { "none" })
        }
        val asked = ClimateFunction.entries.map(EcarxClimatePort::nameOf).toSet() +
            setOf("HVAC_FUNC_TEMP_MIN", "HVAC_FUNC_TEMP_MAX", "HVAC_FUNC_TEMP_STEP")
        hvac.filterKeys { it.startsWith("HVAC_FUNC_") && it !in asked }.entries.sortedBy { it.value }
            .chunked(NAMES_PER_LINE)
            .forEach { chunk -> lines += "other HVAC_FUNC_*: " + chunk.joinToString(" ") { "${it.key.removePrefix("HVAC_FUNC_")}=${hex(it.value)}" } }
    }

    private fun sensors(port: EcarxClimatePort, lines: MutableList<String>) {
        for ((label, type, range) in listOf(
            Triple("outside", "SENSOR_TYPE_TEMPERATURE_AMBIENT", OUTSIDE_RANGE),
            Triple("cabin", "SENSOR_TYPE_TEMPERATURE_INDOOR", CABIN_RANGE),
        )) {
            val (status, raw) = port.sensor(type)
            val reading = temperature(raw, range)
            lines += "sensor $label ($type) status=$status " + when {
                reading != null -> "value=$reading C"
                raw == null -> "value=none"
                else -> "value=none (raw $raw is not a reading)"
            }
        }
    }

    /** A sensor's temperature, or null for its "no reading" values: `Float.MIN_VALUE`, NaN, or outside [range]. */
    internal fun temperature(raw: Float?, range: ClosedFloatingPointRange<Float>): Float? =
        raw?.takeIf { it != Float.MIN_VALUE && !it.isNaN() && it in range }

    /**
     * One line for [f]: the zones the car lists, then each form's answer. A function no form answers goes to
     * the `skipped:` line with its reason.
     */
    private fun function(port: EcarxClimatePort, f: ClimateFunction, lines: MutableList<String>, skipped: MutableList<String>) {
        val id = port.functionId(EcarxClimatePort.nameOf(f)) ?: run {
            skipped += "$f=no function"
            return
        }
        val listed = runCatching { port.zonesOf(id) }
        val zonesText = listed.fold(
            onSuccess = { zones -> zones?.joinToString(",") { port.zoneName(it) }?.ifEmpty { "none" } ?: "no method" },
            onFailure = { "error=${ExperimentLog.errorName(it)}" },
        )
        // The car's own list; without one, the three zones of the first row, as DiPlay asked before 1.2.4.
        val zones: MutableList<Int?> = (listed.getOrNull()?.takeIf { it.isNotEmpty() }?.toList() ?: port.rowZones())
            .mapTo(mutableListOf()) { it }
        if (f.global) {
            port.zoneAll()?.first?.let { if (it !in zones) zones += it }
            zones += null
        }
        val answers = zones.map { zone -> zone to port.statusAt(id, zone) }
        if (answers.all { it.second == "notavailable" || it.second == "no method" }) {
            skipped += "$f=" + answers.map { it.second }.distinct().joinToString("/") + " (zones=$zonesText)"
            return
        }
        val parts = answers.map { (zone, status) ->
            val label = zone?.let { port.zoneName(it) } ?: "no zone"
            if (status == "notavailable" || status == "no method" || status == "refused") {
                "$label $status"
            } else {
                val value = try {
                    "value=${port.valueAt(id, zone, custom = f == ClimateFunction.TEMP)}"
                } catch (error: RuntimeException) {
                    "error=${ExperimentLog.errorName(error)}"
                }
                val levels = if (f == ClimateFunction.TEMP) "" else
                    port.levelsAt(id, zone).takeIf { it.isNotEmpty() }?.joinToString(",", " levels=") { hex(it) }.orEmpty()
                "$label $status $value$levels"
            }
        }
        val answered = if (!f.global) "" else " | answered: " + answers
            .filter { it.second == "active" || it.second == "notactive" }
            .joinToString(",") { it.first?.let { zone -> port.zoneName(zone) } ?: "no zone" }
            .ifEmpty { "none" }
        lines += "$f ${hex(id)} zones=$zonesText | " + parts.joinToString(" | ") + answered
    }

    /** Whether MConfig+ is installed and, through DiPlay's ADB when it has it, whether its service runs. */
    internal fun mconfig(version: String?, service: () -> String): List<String> =
        if (version == null) {
            listOf("MConfig+ ($MCONFIG_PACKAGE) installed=false")
        } else {
            listOf("MConfig+ ($MCONFIG_PACKAGE) installed=true version=$version",
                "MConfig+ MConfigService " + runCatching(service).getOrElse { "running=unknown (${ExperimentLog.errorName(it)})" })
        }

    private fun installedVersion(context: Context): String? = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(MCONFIG_PACKAGE, 0).versionName ?: "unknown"
    }.getOrNull()

    private fun mconfigService(context: Context): String {
        val adb = LocalAdb(AdbKeys.load(context))
        return boundedService(MCONFIG_DEADLINE_MILLIS, cancel = adb::cancelPendingOperations) {
            adb.use {
                val access = it.connect(mayAsk = false)
                if (access != LocalAdb.Access.READY) return@boundedService "running=unknown (ADB access=$access)"
                serviceState(it.shell("dumpsys activity services $MCONFIG_PACKAGE | grep -c MConfigService", ADB_TIMEOUT_MILLIS))
            }
        }
    }

    /**
     * [service] on its own thread, at most [timeoutMillis]: an adbd that took the connection and went quiet must
     * not hold the report. On a timeout [cancel] unblocks the stalled call.
     */
    internal fun boundedService(timeoutMillis: Long, cancel: () -> Unit, service: () -> String): String {
        val task = java.util.concurrent.FutureTask(service)
        Thread(task, "diplay-mconfig-probe").apply { isDaemon = true }.start()
        return try {
            task.get(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (timeout: java.util.concurrent.TimeoutException) {
            runCatching(cancel)
            "running=unknown (no answer in $timeoutMillis ms)"
        } catch (failed: java.util.concurrent.ExecutionException) {
            "running=unknown (${ExperimentLog.errorName(failed.cause ?: failed)})"
        }
    }

    /** `grep -c` output → whether the service is in `dumpsys activity services`. */
    internal fun serviceState(output: String?): String {
        val count = output?.trim()?.lineSequence()?.lastOrNull()?.trim()?.toIntOrNull()
        return when {
            count == null -> "running=unknown (no answer)"
            count > 0 -> "running=true"
            else -> "running=false"
        }
    }

    /**
     * The probe's lines as the detailed log keeps them. The log's redactor drops any line with "pass" in it,
     * so `PASSENGER` and the like are spelt so they survive.
     */
    internal fun logLines(lines: List<String>): List<String> = lines.mapNotNull { line ->
        DiagnosticRedactor.redact("climate probe: " +
            line.replace(Regex("(?i)passenger"), "co-driver").replace(Regex("(?i)pass"), "pa-ss"))
    }

    /**
     * Runs [probe] on its own thread and returns its lines; after [timeoutMillis] it returns what the probe has
     * written so far and a timeout line, leaving the stalled call to finish on its own.
     */
    internal fun withTimeout(timeoutMillis: Long, probe: (MutableList<String>) -> Unit): List<String> {
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val task = java.util.concurrent.FutureTask { probe(lines) }
        Thread(task, "diplay-climate-probe").apply { isDaemon = true }.start()
        val end = try {
            task.get(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
            null
        } catch (timeout: java.util.concurrent.TimeoutException) {
            "timeout after $timeoutMillis ms: the car did not answer"
        } catch (failed: java.util.concurrent.ExecutionException) {
            "error=${ExperimentLog.errorName(failed.cause ?: failed)}"
        }
        return synchronized(lines) { lines.toList() } + listOfNotNull(end)
    }
}
