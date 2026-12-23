package com.shilapi.xcertplay.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The car's own Wi-Fi client as one log line, around DiPlay starting the car hotspot. On a Monjaro the car
 * takes its internet from the iPhone through its client (wlan0) and keeps its CarPlay hotspot beside it (wlan1);
 * these lines show whether starting the hotspot dropped that link. No network name or address: the report
 * drops lines with them.
 */
object CarWifiClientState {
    private val AP_INTERFACE = Regex("(?:ap|wlan|swlan|softap)[0-9]+")

    data class Snapshot(
        val enabled: Boolean?,
        val connected: Boolean?,
        val supplicant: String?,
        val frequencyMHz: Int?,
        val rssi: Int?,
        val uptimeSeconds: Long,
        val linkMbps: Int? = null,
    ) {
        /** On a network. Android names the network ([connected]) already while the client is still joining it. */
        val joined: Boolean get() = connected == true && supplicant == SupplicantState.COMPLETED.name
    }

    @Suppress("DEPRECATION")
    fun read(context: Context): Snapshot {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val enabled = wifi?.let { runCatching { it.isWifiEnabled }.getOrNull() }
        val info = if (enabled == false) null else wifi?.let { runCatching { it.connectionInfo }.getOrNull() }
        val connected = if (enabled == false) false else info?.let { it.networkId != -1 }
        return Snapshot(
            enabled = enabled,
            connected = connected,
            supplicant = info?.supplicantState?.name,
            frequencyMHz = info?.frequency?.takeIf { connected == true && it > 0 },
            // WifiInfo reports -127 when it has no reading.
            rssi = info?.rssi?.takeIf { connected == true && it in -126..-1 },
            uptimeSeconds = SystemClock.elapsedRealtime() / 1000,
            linkMbps = info?.linkSpeed?.takeIf { connected == true && it > 0 },
        )
    }

    fun band(frequencyMHz: Int?): String = when (frequencyMHz) {
        null -> "unknown"
        in 2400..2500 -> "2.4GHz"
        in 4900..5900 -> "5GHz"
        in 5925..7125 -> "6GHz"
        else -> "unknown"
    }

    fun describe(snapshot: Snapshot): String = with(snapshot) {
        "enabled=${enabled ?: "unknown"} connected=${connected ?: "unknown"} supplicant=${supplicant ?: "unknown"} " +
            "band=${band(frequencyMHz)} freq=${frequencyMHz ?: "unknown"} rssi=${rssi ?: "unknown"} uptimeS=$uptimeSeconds" +
            (linkMbps?.let { " linkMbps=$it" } ?: "")
    }

    /** "car Wi-Fi <moment>: enabled=… connected=… band=… freq=… rssi=… uptimeS=…", plus the hotspot's own frequency. */
    fun line(moment: String, snapshot: Snapshot, hotspotFrequency: String? = null): String =
        "car Wi-Fi $moment: ${describe(snapshot)}" + (hotspotFrequency?.let { " hotspotFreq=$it" } ?: "")

    fun line(context: Context, moment: String, withHotspot: Boolean = false): String =
        line(moment, read(context), if (withHotspot) hotspotFrequency(context) else null)

    /**
     * The hotspot interface's own frequency from its driver, read like [LegacyHotspotRadio] does for the local
     * hotspot, as "5745(wlan1)"; "unknown(…)" with the reason when the driver or Android does not say.
     */
    fun hotspotFrequency(context: Context): String {
        val client = clientInterface(context)
        val candidates = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { iface ->
                iface.isUp && AP_INTERFACE.matches(iface.name) && iface.name != client &&
                    iface.inetAddresses.toList().any { it is Inet4Address }
            }.map { it.name }.sorted()
        }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return "unknown(no hotspot interface found)"
        return candidates.joinToString(",") { name ->
            val reading = runCatching { LegacyHotspotRadio.read(name, null) }.getOrNull()
            reading?.frequencyMHz?.let { "$it($name)" } ?: "unknown($name: ${reading?.error ?: "driver reader failed"})"
        }
    }

    /** The interface Android's Wi-Fi network (the client) runs on, so it is not taken for the hotspot. */
    private fun clientInterface(context: Context): String? = runCatching {
        val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        connectivity.allNetworks.firstOrNull {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }?.let { connectivity.getLinkProperties(it)?.interfaceName }
    }.getOrNull()
}
