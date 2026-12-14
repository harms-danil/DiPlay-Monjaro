package com.shilapi.xcertplay.network

import android.content.Context
import android.os.Bundle
import android.os.ResultReceiver
import android.os.SystemClock
import android.provider.Settings
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Uses the car's saved hotspot configuration. It never writes the saved configuration; writes happen once
 *  from the settings screen, after the driver confirms. It stops a running hotspot in [disable], when the
 *  driver leaves DiPlay with the Exit button, and in [restartForRecovery], which starts it again at once. */
object CarHotspotTethering {
    private val startupLock = ReentrantLock()
    /** DiPlay itself started the hotspot in this process, so it can start it again after [restartForRecovery]'s stop. */
    @Volatile private var startedHere = false
    /** The driver pressed Exit: a restart in flight must not switch the hotspot back on after [disable]. */
    @Volatile var exitRequested = false
    /** The second look at the car's Wi-Fi client after the hotspot is up. */
    internal const val WIFI_AFTER_READY_MILLIS = 5_000L
    enum class Result(val diagnostic: String) {
        READY("Car hotspot is on"),
        PERMISSION_REQUIRED("Hotspot control permission is missing"),
        UNSUPPORTED("This firmware does not support automatic hotspot startup"),
        FAILED("The car could not start its hotspot"),
        TIMED_OUT("Timed out waiting for the car hotspot"),
        CANCELLED("Hotspot startup was cancelled"),
    }

    fun permitted(context: Context): Boolean = Settings.System.canWrite(context)

    /** Stops the car's hotspot with the same access that starts it; false when the system refused or the access is missing. */
    fun disable(context: Context, log: (String) -> Unit): Boolean =
        permitted(context) && appStartSupported() && PlatformTetheringStart.stop(context, log)

    /**
     * Switches the hotspot off and on again, for an iPhone that keeps not joining it. Blocking. Only once DiPlay has
     * started the hotspot itself in this process: where its start does not work, the car would be left without one.
     * The outcome, for the log.
     */
    fun restartForRecovery(context: Context, stillWanted: () -> Boolean, log: (String) -> Unit): String {
        if (!startedHere) return "skipped: DiPlay has not started the car hotspot itself since it opened"
        if (exitRequested || !stillWanted()) return "skipped, no longer wanted"
        val stop = stopForRestart(context, log)
        // Even when the attempt is gone (Retry, Disconnect): the hotspot was on before this. Not after Exit.
        val start = enable(context, isCancelled = { exitRequested }, log = log)
        return "$stop; then ${start.diagnostic}"
    }

    /** Switches the hotspot off, waits until Android reports it off and keeps it off a moment, so the iPhone sees the network go. */
    private fun stopForRestart(context: Context, log: (String) -> Unit): String {
        if (CarHotspotStatus.isEnabled(context) == false) return "already off"
        if (!disable(context, log)) {
            return "stop refused (writeSettings=${permitted(context)} appStart=${appStartSupported()})"
        }
        val started = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - started < RESTART_OFF_WAIT_MILLIS) {
            if (CarHotspotStatus.isEnabled(context) == false) {
                val offAfter = SystemClock.elapsedRealtime() - started
                SystemClock.sleep(RESTART_KEEP_OFF_MILLIS)
                return "off after $offAfter ms, kept off $RESTART_KEEP_OFF_MILLIS ms"
            }
            SystemClock.sleep(100)
        }
        return "still on=${CarHotspotStatus.isEnabled(context)} after $RESTART_OFF_WAIT_MILLIS ms"
    }

    private const val RESTART_OFF_WAIT_MILLIS = 3_000L
    private const val RESTART_KEEP_OFF_MILLIS = 2_000L

    /** Whether this Android version lets an app with [permitted] access start tethering itself, without ADB. */
    fun appStartSupported(): Boolean = PlatformTetheringStart.supported()

    /** Blocking; serialize startup and connection requests, checking cancellation after acquiring the lock. */
    fun enable(
        context: Context,
        isCancelled: () -> Boolean,
        timeoutMillis: Long = WirelessStartupPolicy.HOTSPOT_READY_MILLIS,
        log: (String) -> Unit,
        /** Where the Wi-Fi lines after the hotspot is up go; they come after this call has returned. */
        laterLog: (String) -> Unit = log,
    ): Result {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        val observedAdbState = AtomicReference<Boolean?>()
        // Whether starting the hotspot drops the car's own Wi-Fi link (Monjaro, report 6 of 2026-12-11).
        val started = AtomicBoolean(false)
        val beforeStart = {
            if (started.compareAndSet(false, true)) log(CarWifiClientState.line(context, "before hotspot start"))
        }
        val startReflection: (ResultReceiver) -> Unit = { receiver ->
            beforeStart()
            try {
                PlatformTetheringStart.start(context, receiver, log)
            } catch (error: Exception) {
                // #616: the report did not say which start path failed.
                log("car hotspot: Android start request failed ${describe(error)}")
                throw error
            }
        }
        val startAdb: () -> Boolean = {
            beforeStart()
            val client = AtomicReference<LocalAdb?>()
            CarHotspotAdbFallback.bounded(deadline, isCancelled,
                abort = { client.get()?.cancelPendingOperations() }) {
                val adb = LocalAdb(AdbKeys.load(context))
                client.set(adb)
                adb.use {
                    val access = if (isCancelled() || Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) null
                        else adb.connect(mayAsk = false)
                    if (access != null && access != LocalAdb.Access.READY) log("car hotspot: ADB access=$access")
                    if (access != LocalAdb.Access.READY) false
                    else CarHotspotAdbFallback.start(deadline, isCancelled,
                        state = { CarHotspotStatus.isEnabled(context) }, shell = adb::shell, log = log,
                        helper = shellTetheringHelper(context))
                        .also { if (it) observedAdbState.set(true) }
                }
            }
        }
        return enableUntil(
            deadline,
            isCancelled,
            { permitted(context) },
            stateWithAdbObservation({ CarHotspotStatus.isEnabled(context) }, observedAdbState),
            startFallback = startAdb,
            start = startReflection,
        ).also {
            if (it != Result.READY && it != Result.CANCELLED)
                log("car hotspot: Android state=${CarHotspotStatus.isEnabled(context) ?: "unknown"} writeSettings=${permitted(context)}")
            if (it == Result.READY && !started.get()) {
                // Already on: DiPlay started nothing, so the client's state now is all there is to see.
                log("car hotspot auto-enable: ${it.diagnostic}; " +
                    "car Wi-Fi: ${CarWifiClientState.describe(CarWifiClientState.read(context))}")
            } else {
                log("car hotspot auto-enable: ${it.diagnostic}")
            }
            if (it == Result.READY && started.get()) {
                startedHere = true
                logWifiAfterReady(context, laterLog)
            }
        }
    }

    /**
     * The car's Wi-Fi client right after the hotspot came up and again [WIFI_AFTER_READY_MILLIS] later, off the
     * caller's thread: the hotspot's frequency comes from its driver, which the connection must not wait for.
     */
    private fun logWifiAfterReady(context: Context, log: (String) -> Unit) {
        Thread({
            runCatching { log(CarWifiClientState.line(context, "after hotspot ready +0s", withHotspot = true)) }
            try {
                Thread.sleep(WIFI_AFTER_READY_MILLIS)
            } catch (_: InterruptedException) {
                return@Thread
            }
            runCatching {
                log(CarWifiClientState.line(context, "after hotspot ready +${WIFI_AFTER_READY_MILLIS / 1000}s",
                    withHotspot = true))
            }
        }, "diplay-hotspot-wifi-after").apply { isDaemon = true }.start()
    }

    /** The shell's own tethering call ([CarHotspotStartMain]), for firmware without a hotspot command. */
    private fun shellTetheringHelper(context: Context): String = CarHotspotStartMain.command(context.applicationInfo.sourceDir)

    internal fun describe(error: Throwable): String {
        val cause = (error as? InvocationTargetException)?.targetException ?: error
        val reason = cause.javaClass.simpleName + (cause.message?.let { ": ${it.take(100)}" } ?: "")
        return if (cause === error) reason else "${error.javaClass.simpleName} caused by $reason"
    }

    /** An ADB observation supplements hidden platform status, but never overrides a current off state. */
    internal fun stateWithAdbObservation(
        platformState: () -> Boolean?,
        observation: AtomicReference<Boolean?>,
    ): () -> Boolean? = { platformState() ?: observation.get() }

    internal fun enable(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        start: (ResultReceiver) -> Unit,
    ): Result = enable(timeoutMillis, isCancelled, canWrite, isEnabled, null, start)

    internal fun enable(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        startFallback: (() -> Boolean)?,
        start: (ResultReceiver) -> Unit,
    ): Result = enableUntil(System.nanoTime() + timeoutMillis * 1_000_000L,
        isCancelled, canWrite, isEnabled, startFallback, start)

    private fun enableUntil(
        deadline: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        startFallback: (() -> Boolean)?,
        start: (ResultReceiver) -> Unit,
    ): Result {
        fun stopped(): Result? = when {
            isCancelled() || Thread.currentThread().isInterrupted -> Result.CANCELLED
            System.nanoTime() >= deadline -> Result.TIMED_OUT
            else -> null
        }
        while (true) {
            stopped()?.let { return it }
            val remaining = (deadline - System.nanoTime()) / 1_000_000L
            if (remaining <= 0) return Result.TIMED_OUT
            try {
                if (startupLock.tryLock(minOf(250L, remaining), TimeUnit.MILLISECONDS)) break
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return Result.CANCELLED
            }
        }
        try {
            stopped()?.let { return it }
            val initialState = isEnabled()
            stopped()?.let { return it }
            if (initialState == true) return Result.READY
            val permission = canWrite()
            stopped()?.let { return it }
            if (!permission) return Result.PERMISSION_REQUIRED
            fun fallback(): Boolean {
                stopped()?.let { return false }
                return try { startFallback?.invoke() == true } catch (error: Exception) {
                    if (error is InterruptedException) Thread.currentThread().interrupt()
                    false
                }
            }
            val unknown = initialState == null
            if (unknown) {
                if (!fallback()) return stopped() ?: Result.UNSUPPORTED
            }
            val response = AtomicInteger(-1)
            try {
                stopped()?.let { return it }
                if (!unknown) {
                    start(object : ResultReceiver(null) {
                        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                            response.set(resultCode)
                        }
                    })
                }
            } catch (error: Exception) {
                val adbRecovered = ((error is ReflectiveOperationException && error !is InvocationTargetException) ||
                    error is SecurityException ||
                    (error is InvocationTargetException && error.targetException is SecurityException)) &&
                    fallback()
                if (!adbRecovered) {
                    stopped()?.let { return it }
                    return when {
                        error is InvocationTargetException -> if (error.targetException is SecurityException) Result.PERMISSION_REQUIRED else Result.FAILED
                        error is ReflectiveOperationException -> Result.UNSUPPORTED
                        error is SecurityException -> Result.PERMISSION_REQUIRED
                        else -> Result.FAILED
                    }
                }
            }
            while (true) {
                stopped()?.let { return it }
                val enabled = isEnabled()
                stopped()?.let { return it }
                if (enabled == true) return Result.READY
                if (response.get() > 0) return Result.FAILED
                val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
                if (remainingMillis <= 0) return Result.TIMED_OUT
                try {
                    Thread.sleep(minOf(250L, remainingMillis))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return Result.CANCELLED
                }
            }
        } finally {
            startupLock.unlock()
        }
    }
}
