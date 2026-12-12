package com.shilapi.xcertplay.network

import android.content.Context
import android.os.Build
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * Reads the car hotspot's saved name, key and security on Android 8–10 from the file the system keeps them in,
 * /data/misc/wifi/softap.conf, through the head unit's own adbd and root (`su`). Android 8–10 has no shell command
 * that prints them, and the file belongs to the system. A userdebug head unit's `su` lets the shell user run a
 * command as root. Nothing is written. Log lines never contain the name or the key.
 */
object CarHotspotRootRead {
    const val FILE = "/data/misc/wifi/softap.conf"
    private const val BEGIN = "DIPLAY_SOFTAP_BEGIN"
    private const val END = "DIPLAY_SOFTAP_END"
    private const val TIMEOUT_NANOS = 15_000_000_000L
    private val HEX_LINE = Regex("[0-9a-fA-F]+( +[0-9a-fA-F]+)*")

    /** WifiConfiguration.KeyMgmt values a hotspot uses. */
    private const val KEY_NONE = 0
    private const val KEY_WPA_PSK = 1
    private const val KEY_WPA2_PSK = 4
    private const val KEY_SAE = 8

    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk in Build.VERSION_CODES.O..Build.VERSION_CODES.Q

    data class Outcome(
        val credentials: CarHotspotSavedCredentials? = null,
        /** Why nothing was read, in words for the log: `refused: …` or `error: …`. */
        val problem: String? = null,
        val access: LocalAdb.Access? = null,
        /** How the file was read: `root` (adbd runs as root) or `su`. */
        val via: String? = null,
    )

    /** [mayAsk]: the car may show its ADB approval prompt. Only for a read the driver started. Blocking. */
    fun read(context: Context, sdk: Int = Build.VERSION.SDK_INT, mayAsk: Boolean = false): Outcome {
        if (!supported(sdk)) return Outcome(problem = "refused: Android API $sdk (needs 26–29)")
        return readWithAdb(LocalAdb(AdbKeys.load(context)), mayAsk)
    }

    /** Uses and closes [adb]. Asking adds the driver's approval time to the read's 15 s. */
    internal fun readWithAdb(adb: LocalAdb, mayAsk: Boolean): Outcome {
        val outcome = AtomicReference<Outcome?>()
        val approval = if (mayAsk) LocalAdb.APPROVAL_TIMEOUT_MS * 1_000_000L else 0L
        val deadline = System.nanoTime() + TIMEOUT_NANOS + approval
        CarHotspotAdbFallback.bounded(deadline, { false }, abort = { adb.cancelPendingOperations() }) {
            adb.use {
                val access = if (System.nanoTime() >= deadline) null else adb.connect(mayAsk = mayAsk)
                if (access != LocalAdb.Access.READY) {
                    outcome.set(Outcome(problem = "refused: ADB ${access ?: "timed out"}", access = access))
                    false
                } else {
                    val timeout = ((deadline - System.nanoTime()) / 1_000_000L).coerceIn(1_000, 30_000).toInt()
                    outcome.set(readWithShell(adb::shell, timeout))
                    outcome.get()?.credentials != null
                }
            }
        }
        return outcome.get() ?: Outcome(problem = "error: the ADB read did not finish")
    }

    internal fun readWithShell(shell: (String, Int) -> String?, timeoutMillis: Int): Outcome =
        parseReply(shell(command(), timeoutMillis))

    /**
     * One shell call: as root when adbd already is, otherwise through `su 0` (AOSP userdebug), then `su -c`
     * (Magisk, SuperSU). xxd prints hex; toybox od is the fallback. Errors go to /dev/null, so every line
     * between the markers is the file's hex or one of the words nofile and nodump.
     */
    internal fun command(): String {
        val dump = "if [ -f $FILE ]; then xxd -p $FILE 2>/dev/null || od -An -v -tx1 $FILE 2>/dev/null || echo nodump; " +
            "else echo nofile; fi"
        return "echo $BEGIN; " +
            "if [ \"\$(id -u)\" = 0 ]; then echo via=root; sh -c '$dump'; " +
            "elif command -v su >/dev/null 2>&1; then echo via=su; " +
            "su 0 sh -c '$dump' 2>/dev/null || su -c '$dump' 2>/dev/null; " +
            "else echo via=none; fi; echo $END"
    }

    internal fun parseReply(reply: String?): Outcome {
        val lines = reply.orEmpty().lineSequence().map(String::trim)
            .dropWhile { it != BEGIN }.drop(1).takeWhile { it != END }.filter(String::isNotEmpty).toList()
        val via = lines.firstOrNull { it.startsWith("via=") }?.removePrefix("via=")
            ?: return Outcome(problem = "error: no reply from the shell")
        val body = lines.filterNot { it.startsWith("via=") }
        if (via == "none") return Outcome(problem = "refused: no root (su not found)", via = via)
        if ("nofile" in body) return Outcome(problem = "error: softap.conf not found", via = via)
        if ("nodump" in body) return Outcome(problem = "error: no xxd or od to read softap.conf", via = via)
        val hex = body.filter { HEX_LINE.matches(it) }.joinToString("") { it.replace(" ", "") }
        if (hex.isEmpty()) {
            return Outcome(problem = if (via == "su") "refused: no root (su refused)" else "error: softap.conf is empty", via = via)
        }
        if (hex.length % 2 != 0) return Outcome(problem = "error: softap.conf damaged (odd hex)", via = via)
        val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return when (val parsed = parse(bytes)) {
            is Parsed.Read -> Outcome(credentials = parsed.credentials, via = via)
            is Parsed.Failed -> Outcome(problem = "error: ${parsed.problem}", via = via)
        }
    }

    sealed class Parsed {
        data class Read(val credentials: CarHotspotSavedCredentials) : Parsed()
        data class Failed(val problem: String) : Parsed()
    }

    /**
     * The format WifiApConfigStore writes on Android 8–10: int version, UTF name; from version 2 int band and
     * int channel; from version 3 (Android 9 and 10) boolean hidden; int key management, and the UTF key when
     * that is not NONE.
     */
    fun parse(bytes: ByteArray): Parsed {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        return try {
            val version = input.readInt()
            if (version !in 1..3) return Parsed.Failed("softap.conf version $version not understood")
            val ssid = input.readUTF()
            if (version >= 2) {
                input.readInt()
                input.readInt()
            }
            if (version >= 3) input.readBoolean()
            val keyManagement = input.readInt()
            val key = if (keyManagement != KEY_NONE) input.readUTF() else ""
            val security = when (keyManagement) {
                KEY_NONE -> ManualHotspotSecurity.OPEN
                // DiPlay offers WPA2 to the iPhone; a WPA hotspot accepts the same key.
                KEY_WPA2_PSK, KEY_WPA_PSK -> ManualHotspotSecurity.WPA2
                KEY_SAE -> ManualHotspotSecurity.WPA3
                else -> return Parsed.Failed("security type $keyManagement not supported")
            }
            when {
                ssid.isBlank() -> Parsed.Failed("the car saved no hotspot name")
                security != ManualHotspotSecurity.OPEN && key.isBlank() -> Parsed.Failed("a secured hotspot without a key")
                else -> Parsed.Read(CarHotspotSavedCredentials(ssid, key, security))
            }
        } catch (end: EOFException) {
            Parsed.Failed("softap.conf ends early")
        } catch (error: IOException) {
            Parsed.Failed("softap.conf damaged (${error.javaClass.simpleName})")
        }
    }
}
