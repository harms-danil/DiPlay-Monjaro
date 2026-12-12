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
 * Experiment hotspot_root_read: keeps DiPlay's car hotspot details equal to the car's own on Android 8–10, read
 * through root ([CarHotspotRootRead]). It reads once when DiPlay opens without a CarPlay session, and before a
 * wireless connection when DiPlay has no usable details. Automatic reads never ask the car to approve ADB; turning
 * the switch on reads at once and may ask. Only the car hotspot mode uses these details.
 */
internal object CarHotspotRootSync {
    private const val PREFS = "diplay_hotspot_root_read"
    private const val ENABLED = "enabled"
    private const val LAST_RESULT = "last_result"
    private const val LAST_KIND = "last_kind"
    private const val LAST_MILLIS = "last_millis"
    /** A read in flight is awaited before a connection; the read itself ends within 15 s. */
    private const val CONNECT_WAIT_SECONDS = 16L

    enum class Result { SAME, UPDATED, FAILED, SKIPPED }

    /** The last read for the Experiments page: what happened, the log words, and when. */
    data class LastRead(val result: Result, val text: String, val millis: Long)

    @Volatile private var launchRead = false
    private val lock = Any()
    private var inFlight: CountDownLatch? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(ENABLED, on).apply()
    }

    /** Android 8–10 and the car hotspot mode, the only mode that uses saved hotspot details. */
    fun available(context: Context, sdk: Int = Build.VERSION.SDK_INT): Boolean =
        CarHotspotRootRead.supported(sdk) &&
            AirPlayPersistence.loadWirelessHotspotMode(context) == WirelessHotspotMode.MANUAL

    /** The last read, or null before any. */
    fun lastResult(context: Context): LastRead? {
        val values = prefs(context)
        val text = values.getString(LAST_RESULT, null) ?: return null
        val result = runCatching { Result.valueOf(values.getString(LAST_KIND, null).orEmpty()) }.getOrDefault(Result.FAILED)
        return LastRead(result, text, values.getLong(LAST_MILLIS, 0L))
    }

    /** A read is running; a connection started now waits for it. */
    val reading: Boolean get() = synchronized(lock) { inFlight != null }

    /** A read reserved on the caller's thread: from then on [reading] is true and a connection waits for it. */
    class Claim internal constructor(internal val latch: CountDownLatch)

    /**
     * Reserves the one launch read of this process, or null when there is none to run. Call it on the thread that
     * may connect right after (the Bluetooth auto-connect does), so that connection waits for this read.
     */
    fun claimLaunchRead(context: Context): Claim? {
        if (!enabled(context) || !available(context)) return null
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
    fun syncAtLaunch(context: Context, claim: Claim? = claimLaunchRead(context)) {
        run(context, "read at launch", mayAsk = false, latch = (claim ?: return).latch)
    }

    /**
     * Before a wireless connection: waits for a read in flight, which may change the details, then reads now when
     * DiPlay still has no usable name and key. True when usable details are saved afterwards. Blocking: run it off
     * the main thread.
     */
    fun fillBeforeConnect(context: Context): Boolean {
        if (!enabled(context) || !available(context)) return usable(context)
        synchronized(lock) { inFlight }?.await(CONNECT_WAIT_SECONDS, TimeUnit.SECONDS)
        if (!usable(context)) sync(context, "read before connecting", mayAsk = false)
        return usable(context)
    }

    /** The driver turned the switch on: read now, and the car may ask to approve DiPlay's ADB key. Blocking. */
    fun readNow(context: Context): Result = sync(context, "read on switch-on", mayAsk = true)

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

    private fun run(context: Context, what: String, mayAsk: Boolean, latch: CountDownLatch): Result {
        try {
            val outcome = CarHotspotRootRead.read(context.applicationContext, mayAsk = mayAsk)
            val saved = outcome.credentials
            val (result, text) = if (saved == null) {
                Result.FAILED to (outcome.problem ?: "error: nothing read")
            } else {
                apply(context, saved)
            }
            ExperimentLog.event(context, ExperimentKeys.HOTSPOT_ROOT_READ,
                "$what → $text" + (outcome.via?.let { " (via $it)" } ?: ""))
            prefs(context).edit().putString(LAST_RESULT, text).putString(LAST_KIND, result.name)
                .putLong(LAST_MILLIS, System.currentTimeMillis()).apply()
            return result
        } catch (error: RuntimeException) {
            ExperimentLog.event(context, ExperimentKeys.HOTSPOT_ROOT_READ, "$what → error: ${ExperimentLog.errorName(error)}")
            return Result.FAILED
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

    /** Lets a test read at launch again. */
    internal fun resetForTest() {
        launchRead = false
        synchronized(lock) { inFlight = null }
    }
}
