package com.shilapi.xcertplay.network

import android.content.Context
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb

/**
 * Keeps the car hotspot and the car's own Wi-Fi client on one channel (Qualcomm SCC) instead of letting the
 * single radio hop between two channels (MCC), which costs CarPlay audio when the car also joins the
 * iPhone's hotspot. It sets `gWlanMccToSccSwitchMode` from 0 to 3 ("force SCC without disconnection") in the
 * QCA6174 driver configuration on `/vendor`, after a check, with the original kept as `.bak`.
 *
 * On by default: DiPlay makes the change once by itself when the check offers it (WifiSingleChannelDefault
 * in :common); Settings can check, change and restore. It needs the approved local ADB and root on the
 * head unit, and a reboot.
 * The check refuses a `/vendor` that dm-verity protects, where a changed file could stop the car booting.
 */
object WifiSingleChannel {
    val FILES = listOf(
        "/vendor/etc/wifi/qca6174/WCNSS_qcom_cfg.ini",
        "/vendor/firmware/wlan/qca_cld/qca6174/WCNSS_qcom_cfg.ini",
    )
    internal const val KEY = "gWlanMccToSccSwitchMode"
    internal const val CHECK_MARKER = "DIPLAY_SCC_CHECK"
    internal const val CHANGE_MARKER = "DIPLAY_SCC_CHANGE"
    private const val TIMEOUT_MS = 20_000

    enum class State {
        /** No ADB access, or the shell has no root. */
        UNAVAILABLE,
        /** No QCA6174 configuration: another Wi-Fi chip. */
        NO_FILES,
        /** dm-verity protects `/vendor`: changing it is not offered. */
        PROTECTED,
        /** At least one file has the stock 0: the change is offered. */
        OFF,
        /** Every file has 3. */
        ON,
        /** A value DiPlay does not change. */
        OTHER,
    }

    data class FileState(val path: String, val value: String?, val backup: Boolean)

    /**
     * [adbAccess] is how far the check got: null when the connection failed outright, READY when a shell answered
     * (an UNAVAILABLE check with READY means no root).
     */
    data class Check(val state: State, val verityMode: String, val vendorVerified: String, val files: List<FileState>,
                     val adbAccess: LocalAdb.Access? = null) {
        val backup: Boolean get() = files.any { it.backup }
        val values: String get() = files.filter { it.value != null }.joinToString { "${it.value}" }
    }

    private fun su(script: String) = "su 0 sh -c '$script'"

    internal fun checkCommand(): String = su(
        "echo VERITY=\$(getprop ro.boot.veritymode); echo VENDOR=\$(getprop partition.vendor.verified); " +
            "for f in ${FILES.joinToString(" ")}; do " +
            "if [ -f \$f ]; then v=\$(grep \"^$KEY=\" \$f | head -n 1 | cut -d= -f2 | tr -d \"\\r \"); else v=missing; fi; " +
            "if [ -f \${f%.ini}.bak ]; then b=yes; else b=no; fi; " +
            "echo FILE=\$f:\$v:\$b; done; echo $CHECK_MARKER=0",
    )

    /** Changes only a stock 0, and keeps the first original: a second run never overwrites the backup. */
    internal fun enableCommand(): String = su(
        "mount -o remount,rw /vendor || exit 3; " +
            "for f in ${FILES.joinToString(" ")}; do [ -f \$f ] || continue; " +
            "grep -q \"^$KEY=0\" \$f || continue; " +
            "[ -f \${f%.ini}.bak ] || cp -p \$f \${f%.ini}.bak || continue; " +
            "sed -i \"s/^$KEY=0/$KEY=3/\" \$f; done; " +
            "mount -o remount,ro /vendor; echo $CHANGE_MARKER=0",
    )

    internal fun restoreCommand(): String = su(
        "mount -o remount,rw /vendor || exit 3; " +
            "for f in ${FILES.joinToString(" ")}; do [ -f \${f%.ini}.bak ] && cp -p \${f%.ini}.bak \$f; done; " +
            "mount -o remount,ro /vendor; echo $CHANGE_MARKER=0",
    )

    internal fun parse(output: String?): Check {
        val lines = output?.lineSequence()?.map { it.trim() }?.toList().orEmpty()
        fun value(prefix: String) = lines.firstOrNull { it.startsWith("$prefix=") }?.substringAfter('=').orEmpty()
        if ("$CHECK_MARKER=0" !in lines) return Check(State.UNAVAILABLE, "", "", emptyList())
        val files = lines.filter { it.startsWith("FILE=") }.mapNotNull { line ->
            val parts = line.removePrefix("FILE=").split(':')
            if (parts.size != 3) null
            else FileState(parts[0], parts[1].takeUnless { it == "missing" }, parts[2] == "yes")
        }
        val verity = value("VERITY")
        val vendorVerified = value("VENDOR")
        val present = files.filter { it.value != null }
        val state = when {
            present.isEmpty() -> State.NO_FILES
            vendorVerified.isNotEmpty() -> State.PROTECTED
            present.any { it.value == "0" } -> State.OFF
            present.all { it.value == "3" } -> State.ON
            else -> State.OTHER
        }
        return Check(state, verity, vendorVerified, files)
    }

    internal fun changed(output: String?): Boolean =
        output?.lineSequence()?.any { it.trim() == "$CHANGE_MARKER=0" } == true

    /** Blocking. Never asks for ADB approval. */
    fun check(context: Context, log: (String) -> Unit): Check {
        var access: LocalAdb.Access? = null
        return parse(shell(context, checkCommand(), log) { access = it }).copy(adbAccess = access)
            .also { log("Wi-Fi single channel check: $it") }
    }

    /** Blocking. Returns the check after the change; the driver still has to restart the head unit. */
    fun enable(context: Context, log: (String) -> Unit): Check = change(context, enableCommand(), "enable", log)

    fun restore(context: Context, log: (String) -> Unit): Check = change(context, restoreCommand(), "restore", log)

    private fun change(context: Context, command: String, action: String, log: (String) -> Unit): Check {
        val output = shell(context, command, log)
        log("Wi-Fi single channel $action: changed=${changed(output)} output=${output?.trim()?.take(200)}")
        return check(context, log)
    }

    private fun shell(context: Context, command: String, log: (String) -> Unit,
                      reached: (LocalAdb.Access) -> Unit = {}): String? = runCatching {
        LocalAdb(AdbKeys.load(context)).use { adb ->
            val access = adb.connect(mayAsk = false)
            reached(access)
            if (access != LocalAdb.Access.READY) {
                log("Wi-Fi single channel: ADB access=$access")
                null
            } else adb.shell(command, TIMEOUT_MS)
        }
    }.onFailure { log("Wi-Fi single channel: shell failed ${CarHotspotTethering.describe(it)}") }.getOrNull()
}
