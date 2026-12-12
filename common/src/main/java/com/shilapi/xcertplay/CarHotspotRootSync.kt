package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import com.shilapi.xcertplay.network.CarHotspotRootRead
import com.shilapi.xcertplay.network.CarHotspotSavedCredentials
import com.shilapi.xcertplay.orchestration.ManualHotspotValidation
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Keeps DiPlay's car hotspot details equal to the car's own on Android 8–10, read through root
 * ([CarHotspotRootRead]). Always on since 1.2.0, without a switch or a message on the screen: it reads once when
 * DiPlay opens without a CarPlay session, and before a wireless connection when DiPlay has no usable details. A read
 * never asks the car to approve ADB. Only the car hotspot mode uses these details. Each read writes one session log
 * line, which never contains the name or the key.
 */
internal object CarHotspotRootSync {
    /** A read in flight is awaited before a connection; the read itself ends within 15 s. */
    private const val CONNECT_WAIT_SECONDS = 16L

    enum class Result { SAME, UPDATED, FAILED, SKIPPED }

    /** Why a read the driver started gave nothing, in the words the screen uses. */
    enum class Failure { NO_ADB, NO_ROOT, NO_HOTSPOT, OTHER }

    /** What a read the driver started ended with: [failure] is null when DiPlay holds the car's details. */
    data class DriverRead(val result: Result, val failure: Failure?)

    /** A read in this process found the car's details, so the screen may say they came from the car. */
    @Volatile var readFromCar = false
        private set

    @Volatile private var launchRead = false
    private val lock = Any()
    private var inFlight: CountDownLatch? = null

    /** The session log line for [event]. */
    internal fun logLine(event: String) = "Car hotspot root read: $event"

    fun log(context: Context, event: String) = SessionLogLines.append(context, logLine(event))

    /** The switch and the last result of 1.1.0 and earlier: nothing reads them since the read is always on. */
    fun dropOldSettings(context: Context) {
        context.deleteSharedPreferences("diplay_hotspot_root_read")
    }

    /** Android 8–10 and the car hotspot mode, the only mode that uses saved hotspot details. */
    fun available(context: Context, sdk: Int = Build.VERSION.SDK_INT): Boolean =
        CarHotspotRootRead.supported(sdk) &&
            AirPlayPersistence.loadWirelessHotspotMode(context) == WirelessHotspotMode.MANUAL

    /** A read is running; a connection started now waits for it. */
    val reading: Boolean get() = synchronized(lock) { inFlight != null }

    /** A read reserved on the caller's thread: from then on [reading] is true and a connection waits for it. */
    class Claim internal constructor(internal val latch: CountDownLatch)

    /**
     * Reserves the one launch read of this process, or null when there is none to run. Call it on the thread that
     * may connect right after (the Bluetooth auto-connect does), so that connection waits for this read.
     */
    fun claimLaunchRead(context: Context): Claim? {
        if (!available(context)) return null
        synchronized(lock) {
            if (launchRead || inFlight != null) return null
            launchRead = true
            return Claim(CountDownLatch(1).also { inFlight = it })
        }
    }

    /** Gives back a [claim] whose read never ran, as when its thread could not start: connections stop waiting. */
    fun release(claim: Claim) {
        synchronized(lock) { if (inFlight === claim.latch) inFlight = null }
        claim.latch.countDown()
    }

    /** At DiPlay's launch without a session: one read per process. Blocking: run it off the main thread. */
    fun syncAtLaunch(context: Context, claim: Claim? = claimLaunchRead(context)): Result? {
        val reserved = claim ?: return null
        return run(context, "read at launch", mayAsk = false, latch = reserved.latch)
    }

    /**
     * Before a wireless connection: waits for a read in flight, which may change the details, then reads now when
     * DiPlay still has no usable name and key. True when usable details are saved afterwards. Blocking: run it off
     * the main thread.
     */
    fun fillBeforeConnect(context: Context): Boolean {
        if (!available(context)) return usable(context)
        synchronized(lock) { inFlight }?.await(CONNECT_WAIT_SECONDS, TimeUnit.SECONDS)
        if (!usable(context)) sync(context, "read before connecting", mayAsk = false)
        return usable(context)
    }

    /**
     * The driver's "Read from the car": may show the car's ADB approval prompt and needs no hotspot mode. A read
     * already running is awaited instead. Blocking: run it off the main thread.
     */
    fun readByDriver(context: Context): DriverRead {
        if (!CarHotspotRootRead.supported()) return DriverRead(Result.FAILED, Failure.OTHER)
        // A read already running (the launch read) cannot ask for ADB approval: wait for it, and read again
        // with the driver's approval when it found nothing.
        var reserved: CountDownLatch? = null
        for (attempt in 0 until 2) {
            val running = synchronized(lock) {
                inFlight ?: run { reserved = CountDownLatch(1).also { inFlight = it }; null }
            }
            if (running == null) break
            running.await(CONNECT_WAIT_SECONDS, TimeUnit.SECONDS)
            if (readFromCar && usable(context)) return DriverRead(Result.SAME, null)
        }
        val latch = reserved ?: return DriverRead(Result.FAILED, Failure.OTHER)
        val (result, problem) = read(context, "read by the driver", mayAsk = true, latch = latch)
        return DriverRead(result, if (result == Result.SAME || result == Result.UPDATED) null else failure(problem))
    }

    /** Sorts a log problem into what the driver can do about it. */
    internal fun failure(problem: String?): Failure = when {
        problem == null -> Failure.OTHER
        problem.startsWith("refused: ADB") -> Failure.NO_ADB
        problem.startsWith("refused: no root") -> Failure.NO_ROOT
        "softap.conf not found" in problem || "softap.conf is empty" in problem -> Failure.NO_HOTSPOT
        else -> Failure.OTHER
    }

    fun usable(context: Context): Boolean {
        val ssid = AirPlayPersistence.loadManualHotspotSsid(context)
        return ssid.isNotBlank() &&
            ManualHotspotValidation.error(ssid, AirPlayPersistence.loadManualHotspotPassphrase(context)) == null
    }

    private fun sync(context: Context, what: String, mayAsk: Boolean): Result {
        val latch = synchronized(lock) {
            if (inFlight != null) return Result.SKIPPED
            CountDownLatch(1).also { inFlight = it }
        }
        return run(context, what, mayAsk, latch)
    }

    private fun run(context: Context, what: String, mayAsk: Boolean, latch: CountDownLatch): Result =
        read(context, what, mayAsk, latch).first

    /** One read and its log line; the problem in log words when nothing usable came back. */
    private fun read(context: Context, what: String, mayAsk: Boolean, latch: CountDownLatch): Pair<Result, String?> {
        try {
            val outcome = CarHotspotRootRead.read(context.applicationContext, mayAsk = mayAsk)
            val saved = outcome.credentials
            val (result, text) = if (saved == null) {
                Result.FAILED to (outcome.problem ?: "error: nothing read")
            } else {
                apply(context, saved)
            }
            log(context, "$what → $text" + (outcome.via?.let { " (via $it)" } ?: ""))
            if (result == Result.SAME || result == Result.UPDATED) readFromCar = true
            return result to (if (result == Result.FAILED) text else null)
        } catch (error: RuntimeException) {
            log(context, "$what → error: ${ExperimentLog.errorName(error)}")
            return Result.FAILED to "error"
        } finally {
            synchronized(lock) { inFlight = null }
            latch.countDown()
        }
    }

    /** Saves the car's details when they differ from DiPlay's. The words never contain the name or the key. */
    internal fun apply(context: Context, car: CarHotspotSavedCredentials): Pair<Result, String> {
        val ssid = AirPlayPersistence.loadManualHotspotSsid(context)
        val key = AirPlayPersistence.loadManualHotspotPassphrase(context)
        val security = AirPlayPersistence.loadManualHotspotSecurity(context)
        if (ssid == car.ssid && key == car.passphrase && security == car.security) return Result.SAME to "same as DiPlay's"
        if (ManualHotspotValidation.error(car.ssid, car.passphrase) != null) {
            return Result.FAILED to "error: the car's details do not pass DiPlay's check, kept DiPlay's"
        }
        val changed = listOfNotNull(
            "network".takeIf { ssid != car.ssid },
            "key".takeIf { key != car.passphrase },
            "security".takeIf { security != car.security },
        ).joinToString(", ")
        AirPlayPersistence.saveManualHotspotSsid(context, car.ssid)
        AirPlayPersistence.saveManualHotspotPassphrase(context, car.passphrase)
        AirPlayPersistence.saveManualHotspotSecurity(context, car.security)
        return Result.UPDATED to "updated DiPlay's hotspot details ($changed)"
    }

    /** The saved details are no longer the car's: the driver typed others. */
    fun forgetRead() { readFromCar = false }

    /** As after a read that found the car's details. */
    internal fun markReadFromCarForTest() { readFromCar = true }

    /** Lets a test read at launch again. */
    internal fun resetForTest() {
        launchRead = false
        readFromCar = false
        synchronized(lock) { inFlight = null }
    }
}
