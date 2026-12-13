package com.shilapi.xcertplay.climate

import com.shilapi.xcertplay.ExperimentLog

/**
 * What the climate controls show and what a tap sends. A tap shows its new value at once and keeps it for
 * [HOLD_MILLIS] while the car catches up; after that the car's own value is shown again. A refusal by the
 * car turns the controls into a note ([Access.DENIED]), logged once. Main thread.
 */
class ClimateController(
    private val port: ClimatePort,
    private val clock: () -> Long,
    private val onLog: (String) -> Unit,
) {
    enum class Access { ABSENT, DENIED, OK }

    private data class Pending(val value: Double, val atMillis: Long)

    var access: Access = Access.ABSENT
        private set
    private var supported: Set<Pair<ClimateFunction, ClimateZone>>? = null
    private val values = mutableMapOf<Pair<ClimateFunction, ClimateZone>, Double>()
    private val pending = mutableMapOf<Pair<ClimateFunction, ClimateZone>, Pending>()

    /** Reads every control the car supports. */
    fun refresh() {
        if (!port.available()) {
            access = Access.ABSENT
            return
        }
        try {
            val pairs = supported ?: ClimateFunction.controls.flatMap { f -> ClimateZone.entries.map { z -> f to z } }
                .filter { (f, z) -> port.supported(f, z) }.toSet().also { supported = it }
            for (pair in pairs) {
                val value = try {
                    port.read(pair.first, pair.second)
                } catch (refused: SecurityException) {
                    throw refused
                } catch (_: RuntimeException) {
                    null
                }
                if (value == null) values.remove(pair) else values[pair] = value
            }
            access = Access.OK
        } catch (_: SecurityException) {
            denied()
        }
    }

    /** The value to show, or null when the car does not offer this control. */
    fun shown(f: ClimateFunction, z: ClimateZone): Double? {
        if (access != Access.OK || supported?.contains(f to z) != true) return null
        pending[f to z]?.let { if (clock() - it.atMillis < HOLD_MILLIS) return it.value }
        return values[f to z]
    }

    /** One step up or down: half a degree (the car's step) or the next level, never past the car's limits. */
    fun step(f: ClimateFunction, z: ClimateZone, up: Boolean) {
        val current = shown(f, z) ?: return
        val next = if (f == ClimateFunction.TEMP) {
            val range = port.tempRange() ?: DEFAULT_RANGE
            val step = port.tempStep()?.takeIf { it > 0.0 } ?: DEFAULT_STEP
            (current + if (up) step else -step).takeIf { it in range } ?: return
        } else {
            val levels = levels(f, z)
            val index = levels.indexOf(current)
            levels.getOrNull(if (index < 0) 0 else if (up) index + 1 else index - 1)?.takeIf { it != current } ?: return
        }
        send(f, z, next)
    }

    /** The next level, from the last back to off: seat heating and ventilation, recirculation. */
    fun cycle(f: ClimateFunction, z: ClimateZone) {
        val current = shown(f, z) ?: return
        val levels = levels(f, z)
        val index = levels.indexOf(current)
        send(f, z, levels[if (index < 0) 0 else (index + 1) % levels.size])
    }

    /** Off to on, on to off. */
    fun toggle(f: ClimateFunction, z: ClimateZone) {
        val current = shown(f, z) ?: return
        send(f, z, if (current == OFF) ON else OFF)
    }

    /** The car's levels with off first; a car that does not list them gets off and on. */
    private fun levels(f: ClimateFunction, z: ClimateZone): List<Double> {
        val offered = runCatching { port.levels(f, z) }.getOrDefault(emptyList()).distinct()
        return if (offered.isEmpty()) listOf(OFF, ON) else if (OFF in offered) offered else listOf(OFF) + offered
    }

    private fun send(f: ClimateFunction, z: ClimateZone, value: Double) {
        if (access != Access.OK) return
        try {
            port.write(f, z, value)
            pending[f to z] = Pending(value, clock())
            onLog("applied $f $z ${format(value)}")
        } catch (_: SecurityException) {
            denied()
        } catch (error: RuntimeException) {
            onLog("error $f: ${ExperimentLog.errorName(error)}")
        }
    }

    private fun denied() {
        if (access != Access.DENIED) onLog("refused: no access")
        access = Access.DENIED
        pending.clear()
    }

    private fun format(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e15) value.toLong().toString() else value.toString()

    companion object {
        const val HOLD_MILLIS = 3_000L
        private const val OFF = 0.0
        private const val ON = 1.0
        private val DEFAULT_RANGE = 16.0..32.0
        private const val DEFAULT_STEP = 0.5
    }
}
