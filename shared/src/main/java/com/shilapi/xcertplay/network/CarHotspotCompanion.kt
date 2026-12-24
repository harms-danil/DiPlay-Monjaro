package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb

/**
 * Optional steps after DiPlay starts the car hotspot, for a car that also joins the iPhone's hotspot for
 * its own internet (Geely Monjaro, 2026-11-26). A Monjaro confirmed both on 2026-12-08, so they are on by
 * default on a head unit that keeps its Wi-Fi client beside its hotspot, and opt-in elsewhere. Both stay
 * switches: a car with its own modem may share its internet through the hotspot.
 *
 * - Forward block: the car hotspot would otherwise forward the iPhone's internet through the car and
 *   back into the iPhone's own hotspot, and the iPhone lost its internet. Dropping what the hotspot
 *   forwards leaves CarPlay alone (it ends at the car) and makes the iPhone use its cellular data.
 * - Wi-Fi rejoin: firmware that turns its Wi-Fi client off for the hotspot would leave the car offline. The same
 *   switch brings the client back when it loses the iPhone's hotspot during CarPlay; see [CarWifiReturn].
 */
object CarHotspotCompanion {
    private const val PREFS = "diplay_car_hotspot"
    private const val KEY_BLOCK_FORWARDING = "block_forwarding"
    private const val KEY_REJOIN_WIFI = "rejoin_wifi"
    private const val KEY_REJOIN_LAST_JOINED = "rejoin_last_joined"
    internal const val FORWARD_BLOCK_MARKER = "DIPLAY_FORWARD_BLOCK"
    private val INTERFACE_NAME = Regex("[A-Za-z0-9_.-]{1,15}")
    private const val REJOIN_WAIT_MILLIS = 45_000L
    private const val REJOIN_POLL_MILLIS = 1_000L
    // Was 10 s. A Monjaro log of 2026-12-13 shows the client never joined by itself in those 10 s after a
    // start, and every join after the request came 3–20 s later, so the request goes out sooner.
    private const val REJOIN_RECONNECT_AFTER_MILLIS = 3_000L
    /**
     * One search takes a Monjaro 4.3 s. In the log of 2026-12-24 no search emptied the music's buffer, even at one
     * every 5 s, and the iPhone's hotspot was still silent 3.5 minutes after a call.
     */
    private const val RETURN_ASK_EVERY_MILLIS = 15_000L

    /**
     * How long CarPlay's StartSession waits for the rejoin; see [holdStartSession]. In the log of 2026-12-13
     * StartSession went out 6–10 s after the hotspot, and the client joined 3–20 s after the
     * reconnect request.
     */
    const val START_SESSION_HOLD_MILLIS = 20_000L

    /** After a join that StartSession waited for: time for the hotspot to settle on the client's channel. */
    const val START_SESSION_SETTLE_MILLIS = 1_000L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [defaultOn]: the value until the driver changes it; true on a Geely/ECARX head unit. */
    fun blockForwarding(context: Context, defaultOn: Boolean): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_FORWARDING, defaultOn)

    fun setBlockForwarding(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_BLOCK_FORWARDING, enabled).apply()

    fun rejoinWifi(context: Context, defaultOn: Boolean): Boolean = prefs(context).getBoolean(KEY_REJOIN_WIFI, defaultOn)

    fun setRejoinWifi(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_REJOIN_WIFI, enabled).apply()

    /**
     * Whether CarPlay's StartSession waits for a running rejoin. A head unit that keeps the hotspot and the
     * client on one channel (Qualcomm single-channel mode) moves the hotspot to the client's channel when the
     * client joins the iPhone's hotspot. On a Monjaro (2026-12-13) a session already running then dropped
     * 9–12 s later on every start of the car, 5 of 5. Joined before StartSession, the iPhone finds the hotspot
     * where it stays. False once a rejoin ended without a join, so a car whose iPhone shares no hotspot is not
     * held up again; the next join turns it back on.
     */
    fun holdStartSession(context: Context): Boolean = prefs(context).getBoolean(KEY_REJOIN_LAST_JOINED, true)

    private fun rememberRejoin(context: Context, joined: Boolean) =
        prefs(context).edit().putBoolean(KEY_REJOIN_LAST_JOINED, joined).apply()

    /**
     * One root shell line that drops everything the hotspot [iface] forwards, for IPv4 and IPv6. It checks
     * before it inserts, so a reconnect never stacks a second rule. Null for a name that is not an interface.
     */
    internal fun forwardBlockCommand(iface: String): String? {
        if (!INTERFACE_NAME.matches(iface)) return null
        // IPv4 last: the marker reports its status, the family the iPhone's internet needs.
        val rules = listOf("ip6tables", "iptables").joinToString("; ") { table ->
            "$table -C FORWARD -i $iface -j DROP 2>/dev/null || $table -I FORWARD 1 -i $iface -j DROP"
        }
        return "su 0 sh -c '$rules; echo $FORWARD_BLOCK_MARKER=\$?'"
    }

    /** Whether the shell reported the rules in place: the marker with status 0. */
    internal fun forwardBlockApplied(output: String?): Boolean =
        output?.lineSequence()?.any { it.trim() == "$FORWARD_BLOCK_MARKER=0" } == true

    /** Blocking. Needs the approved local ADB and root (su) on the head unit; never asks for approval. */
    fun applyForwardBlock(context: Context, iface: String?, log: (String) -> Unit) {
        val command = iface?.let(::forwardBlockCommand) ?: run {
            log("car hotspot forward block: skipped, hotspot interface=${iface ?: "unknown"}")
            return
        }
        runCatching {
            LocalAdb(AdbKeys.load(context)).use { adb ->
                val access = adb.connect(mayAsk = false)
                if (access != LocalAdb.Access.READY) {
                    log("car hotspot forward block: skipped, ADB access=$access")
                    return
                }
                val output = adb.shell(command)
                log("car hotspot forward block: iface=$iface applied=${forwardBlockApplied(output)} " +
                    "output=${output?.trim()?.take(200)}")
            }
        }.onFailure { log("car hotspot forward block failed: ${CarHotspotTethering.describe(it)}") }
    }

    /**
     * Blocking, up to [REJOIN_WAIT_MILLIS]. Turns the car's Wi-Fi client back on when the hotspot turned it
     * off, then asks it to reconnect to its saved network unless it already joined one by itself.
     * Returns whether the client is connected at the end.
     */
    @Suppress("DEPRECATION")
    fun rejoinWifi(context: Context, cancelled: () -> Boolean, log: (String) -> Unit): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        if (connected(wifi)) {
            rememberRejoin(context, true)
            log("car Wi-Fi rejoin: already connected ${clientRadio(context)}")
            return true
        }
        if (!runCatching { wifi.isWifiEnabled }.getOrDefault(false)) {
            // Android 10 stopped apps from switching Wi-Fi; the shell still may.
            val byApp = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                runCatching { wifi.setWifiEnabled(true) }.getOrDefault(false)
            val byShell = !byApp && runCatching {
                LocalAdb(AdbKeys.load(context)).use { adb ->
                    adb.connect(mayAsk = false) == LocalAdb.Access.READY && adb.shell("svc wifi enable") != null
                }
            }.getOrDefault(false)
            log("car Wi-Fi rejoin: client was off; turned on byApp=$byApp byShell=$byShell " +
                "hotspot=${CarHotspotStatus.isEnabled(context) ?: "unknown"}")
        }
        val joined = awaitJoin(context, wifi, "car Wi-Fi rejoin", REJOIN_WAIT_MILLIS,
            { asked -> REJOIN_RECONNECT_AFTER_MILLIS.takeIf { asked == 0 } }, { connected(wifi) }, cancelled, log)
        if (joined == true) rememberRejoin(context, true)
        if (joined == false && !cancelled()) rememberRejoin(context, false)
        return joined == true
    }

    /**
     * Blocking, up to [waitMillis], until the client joins, [cancelled] or it is switched off: the client lost its
     * network during CarPlay and the car's search is on again for this. A client that is off stays off, and the
     * result does not count for [holdStartSession].
     */
    @Suppress("DEPRECATION")
    fun returnWifi(context: Context, waitMillis: Long, cancelled: () -> Boolean, log: (String) -> Unit): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        val off = { !runCatching { wifi.isWifiEnabled }.getOrDefault(false) }
        if (off()) return false
        return awaitJoin(context, wifi, "car Wi-Fi return", waitMillis, ::returnAskAfterMillis,
            { CarWifiClientState.read(context).joined }, { cancelled() || off() }, log) == true
    }

    /** When a return asks for a search again after [asked] of them, from its start. */
    internal fun returnAskAfterMillis(asked: Int): Long = REJOIN_RECONNECT_AFTER_MILLIS + asked * RETURN_ASK_EVERY_MILLIS

    @Suppress("DEPRECATION")
    private fun connected(wifi: WifiManager): Boolean = runCatching {
        wifi.isWifiEnabled && (wifi.connectionInfo?.networkId ?: -1) != -1
    }.getOrDefault(false)

    /**
     * Waits for the client to join, up to [waitMillis]. [askAfter] says when to ask it to reconnect, by how many
     * times it was asked; null for no more. Null when interrupted.
     */
    @Suppress("DEPRECATION")
    private fun awaitJoin(context: Context, wifi: WifiManager, name: String, waitMillis: Long, askAfter: (Int) -> Long?,
        joined: () -> Boolean, cancelled: () -> Boolean, log: (String) -> Unit): Boolean? {
        val started = System.nanoTime()
        var asked = 0
        while (!cancelled()) {
            val elapsed = (System.nanoTime() - started) / 1_000_000
            if (joined()) {
                log("$name: connected after $elapsed ms " +
                    "hotspot=${CarHotspotStatus.isEnabled(context) ?: "unknown"} ${clientRadio(context)}")
                return true
            }
            if (elapsed >= waitMillis) break
            if (askAfter(asked)?.let { elapsed >= it } == true) {
                asked += 1
                log("$name: asking the client to reconnect accepted=${runCatching { wifi.reconnect() }.getOrDefault(false)}")
            }
            try {
                Thread.sleep(REJOIN_POLL_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
        log("$name: not connected cancelled=${cancelled()} hotspot=${CarHotspotStatus.isEnabled(context) ?: "unknown"} " +
            clientRadio(context))
        return false
    }

    /** The client's band and frequency for the rejoin's last line. */
    private fun clientRadio(context: Context): String = CarWifiClientState.read(context).let {
        "band=${CarWifiClientState.band(it.frequencyMHz)} freq=${it.frequencyMHz ?: "unknown"} supplicant=${it.supplicant ?: "unknown"}"
    }
}
