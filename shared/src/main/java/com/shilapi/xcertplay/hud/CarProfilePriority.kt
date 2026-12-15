package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Looper
import android.provider.Settings
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.compat.HiddenApiExemptions
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The priority of one of the car's Bluetooth profiles for one iPhone, which Android 9 checks on every connection in
 * both directions: the music profile (A2DP sink: A2dpSinkService.connect() refuses PRIORITY_OFF and
 * A2dpSinkStateMachine.okToConnect() rejects an incoming link) and the calls profile (HFP client: the same in
 * HeadsetClientService.connect() and HeadsetClientStateMachine's Disconnected state, android-9.0.0_r48). Turning one off for the CarPlay iPhone keeps the car from
 * bringing that link back during the session, whoever starts it.
 *
 * The system keeps the value in Settings.Global under [settingsKey]: 100 on, 1000 auto-connect, -1 never set.
 * It is read there directly: a profile's own getPriority answers PRIORITY_OFF whenever Bluetooth is off or the
 * proxy is not attached, which would look like a profile turned off. It is written through the profile
 * (BLUETOOTH_ADMIN), or through the head unit's ADB when the firmware refuses that.
 *
 * Everything that takes a [Port] or touches a [Lease] blocks: call it off the main thread.
 */
object CarProfilePriority {
    const val PRIORITY_OFF = 0
    const val PRIORITY_ON = 100
    const val PRIORITY_UNDEFINED = -1
    /** [Block.Failed] reason when the session ended before the write: nothing to log. */
    const val SESSION_OVER = "session over"
    /** BluetoothProfile.A2DP_SINK, hidden from the public SDK. */
    const val PROFILE_A2DP_SINK = 11
    /** BluetoothProfile.HEADSET_CLIENT, hidden from the public SDK. */
    const val PROFILE_HEADSET_CLIENT = 16
    /** The journals: the iPhone's address and the car's priorities before CarPlay, never in a backup. */
    const val MUSIC_PREFS = "diplay_car_music_priority"
    const val CALLS_PREFS = "diplay_car_calls_priority"

    /** A profile of the car's Bluetooth DiPlay may turn off for the CarPlay iPhone. */
    enum class CarProfile(
        val id: Int,
        /**
         * Settings.Global's key prefix: getBluetoothA2dpSrcPriorityKey for the music profile; Android 9's
         * HeadsetClientService keeps the calls profile under getBluetoothHeadsetPriorityKey, there is no own key.
         */
        val settingsPrefix: String,
        /** Only the member [profilePort] calls. */
        val exemption: String,
        /** The journal's preferences file. */
        val prefs: String,
        /** The profile in log lines. */
        val label: String,
        /** What the driver turns back on in the car's Bluetooth settings. */
        val carSetting: String,
    ) {
        MUSIC(PROFILE_A2DP_SINK, "bluetooth_a2dp_src_priority_", "Landroid/bluetooth/BluetoothA2dpSink;->setPriority",
            MUSIC_PREFS, "music profile", "media"),
        CALLS(PROFILE_HEADSET_CLIENT, "bluetooth_headset_priority_",
            "Landroid/bluetooth/BluetoothHeadsetClient;->setPriority", CALLS_PREFS, "calls profile",
            "phone calls"),
    }

    fun settingsKey(address: String, profile: CarProfile = CarProfile.MUSIC): String =
        profile.settingsPrefix + address.uppercase(Locale.ROOT)

    /** Reads and writes the priority for an address; null or false when it could not. */
    interface Port {
        /** Why the last call failed, for the log; never contains an address. */
        val lastError: String?
        fun read(address: String): Int?
        fun write(address: String, priority: Int): Boolean
        /** What this port can put back for [previous]. */
        fun target(previous: Int): Int = previous
    }

    /** The priorities DiPlay turned off and has not put back yet, by address. Survives the process. */
    interface Journal {
        fun entries(): Map<String, Int>
        fun put(address: String, previous: Int): Boolean
        fun remove(address: String): Boolean
    }

    sealed class Block {
        /** Turned off now; [previous] goes back after the session. */
        data class Done(val previous: Int) : Block()
        /** Already off: by DiPlay earlier ([ours], put back after the session) or not by DiPlay (left as it is). */
        data class AlreadyOff(val ours: Boolean) : Block()
        data class Failed(val reason: String) : Block()
    }

    sealed class Restore {
        /** Put back to [priority]; [previous] is what it was before CarPlay, when that differs. */
        data class Done(val priority: Int, val previous: Int = priority) : Restore()
        /** Someone turned it on meanwhile (the driver, or a new pairing): left as it is. */
        data class ChangedMeanwhile(val priority: Int) : Restore()
        /** Kept in the journal: tried again at the next chance. */
        data class Failed(val reason: String) : Restore()
    }

    /**
     * Every change of one profile goes through one lease, so a background write and the end of a session cannot
     * interleave. The previous value is journaled before the priority is turned off, and an entry leaves the
     * journal only once a read shows the priority is not off: a head unit switched off mid-session, or a write
     * whose reply was lost, still gets its value back later.
     */
    class Lease(private val journal: Journal) {
        /** A snapshot, without the lock: the main thread asks this and must not wait for an ADB write. */
        fun pending(): Boolean = journal.entries().isNotEmpty()

        /** Turns the profile off for [address] when [stillWanted] holds under the lease's lock. */
        @Synchronized
        fun block(address: String, port: Port, stillWanted: () -> Boolean = { true }): Block {
            if (!stillWanted()) return Block.Failed(SESSION_OVER)
            val key = address.uppercase(Locale.ROOT)
            val current = port.read(key) ?: return Block.Failed("not readable (${port.lastError ?: "unknown"})")
            if (current == PRIORITY_OFF) return Block.AlreadyOff(ours = key in journal.entries())
            if (!journal.put(key, current)) return Block.Failed("not saved")
            val wrote = port.write(key, PRIORITY_OFF)
            val writeError = port.lastError
            return when (val after = port.read(key)) {
                // Even when the write reported a failure: its reply may have been lost after it landed.
                PRIORITY_OFF -> Block.Done(current)
                // Unknown: the entry stays, and the next restore puts the value back if the write did land.
                null -> Block.Failed("not confirmed (${port.lastError ?: "unknown"})")
                else -> {
                    journal.remove(key)
                    Block.Failed(if (wrote) "not kept (now $after)" else "not written (${writeError ?: "unknown"})")
                }
            }
        }

        /**
         * Puts back every priority DiPlay turned off, except the one [except] names under the lease's lock, which
         * a running session still needs off.
         */
        @Synchronized
        fun restore(port: Port, except: () -> String? = { null }): List<Restore> {
            val keep = except()
            return journal.entries().filterKeys { !it.equals(keep, ignoreCase = true) }.map { (key, previous) ->
                val current = port.read(key)
                when {
                    current == null -> Restore.Failed("not readable (${port.lastError ?: "unknown"})")
                    current != PRIORITY_OFF -> {
                        journal.remove(key)
                        Restore.ChangedMeanwhile(current)
                    }
                    else -> {
                        val target = port.target(previous)
                        port.write(key, target)
                        val writeError = port.lastError
                        val after = port.read(key)
                        if (after == target) {
                            journal.remove(key)
                            Restore.Done(target, previous)
                        } else {
                            Restore.Failed("not written (${writeError ?: "now ${after ?: "unreadable"}"})")
                        }
                    }
                }
            }
        }
    }

    private const val PREFIX = "previous_"
    private val leases = java.util.EnumMap<CarProfile, Lease>(CarProfile::class.java)

    /** The process's single lease of [profile], journaled in the profile's own preferences file. */
    fun lease(context: Context, profile: CarProfile = CarProfile.MUSIC): Lease = synchronized(leases) {
        leases.getOrPut(profile) {
            val prefs = context.applicationContext.getSharedPreferences(profile.prefs, Context.MODE_PRIVATE)
            Lease(object : Journal {
                override fun entries(): Map<String, Int> = prefs.all.mapNotNull { (key, value) ->
                    if (key.startsWith(PREFIX) && value is Int) key.removePrefix(PREFIX) to value else null
                }.toMap()

                override fun put(address: String, previous: Int): Boolean =
                    prefs.edit().putInt(PREFIX + address, previous).commit()

                override fun remove(address: String): Boolean = prefs.edit().remove(PREFIX + address).commit()
            })
        }
    }

    /** Whether any profile has something left off. */
    fun anyPending(context: Context): Boolean = CarProfile.values().any { lease(context, it).pending() }

    /**
     * Writes through the open [proxy] of [profile] (its hidden setPriority) and reads Settings.Global. Android 9's
     * clients take only PRIORITY_OFF and PRIORITY_ON, so a value that was never set (-1) or auto-connect (1000)
     * goes back as on, which connects the same for a paired iPhone.
     */
    fun profilePort(context: Context, proxy: BluetoothProfile, profile: CarProfile = CarProfile.MUSIC): Port = object : Port {
        private val app = context.applicationContext
        override var lastError: String? = null
            private set

        override fun read(address: String): Int? = runCatching {
            lastError = null
            Settings.Global.getInt(app.contentResolver, settingsKey(address, profile), PRIORITY_UNDEFINED)
        }.onFailure { lastError = "setting ${it.javaClass.simpleName}" }.getOrNull()

        override fun target(previous: Int): Int =
            if (previous == PRIORITY_OFF || previous == PRIORITY_ON) previous else PRIORITY_ON

        override fun write(address: String, priority: Int): Boolean = try {
            lastError = null
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: throw IllegalStateException("no adapter")
            val method = method(proxy, profile, "setPriority", BluetoothDevice::class.java, Int::class.javaPrimitiveType!!)
            val accepted = method.invoke(proxy, adapter.getRemoteDevice(address), priority) == true
            if (!accepted) lastError = if (adapter.isEnabled) "setPriority returned false" else "Bluetooth off"
            accepted
        } catch (error: NoSuchMethodException) {
            lastError = "no setPriority"
            false
        } catch (error: Exception) {
            val cause = if (error is InvocationTargetException) error.targetException ?: error else error
            lastError = "setPriority ${cause.javaClass.simpleName}"
            false
        }
    }

    /** Android 9 may hide the member from an app that targets a newer SDK; retried with an exemption. */
    private fun method(owner: Any, profile: CarProfile, name: String, vararg types: Class<*>): Method = try {
        owner.javaClass.getMethod(name, *types)
    } catch (missing: NoSuchMethodException) {
        if (!HiddenApiExemptions.add(profile.exemption)) throw missing
        owner.javaClass.getMethod(name, *types)
    }

    private val adbShell = HeadUnitAdbShell("DiPlay-CarProfilePriority")

    /** The same setting through the head unit's local ADB, when it is already authorized; writes the exact value. */
    fun adbPort(context: Context, profile: CarProfile = CarProfile.MUSIC): Port = object : Port {
        private val app = context.applicationContext
        override var lastError: String? = null
            private set

        override fun read(address: String): Int? {
            lastError = null
            val reply = adbShell.run(app, "settings get global ${settingsKey(address, profile)}")
            if (reply == null) {
                lastError = adbError(adbShell.lastAccess)
                return null
            }
            return parseSetting(reply).also { if (it == null) lastError = "unexpected ADB reply" }
        }

        override fun write(address: String, priority: Int): Boolean {
            lastError = null
            val reply = adbShell.run(app, "settings put global ${settingsKey(address, profile)} $priority")
            if (reply == null) lastError = adbError(adbShell.lastAccess)
            return reply != null
        }
    }

    /** Why an ADB call gave nothing: no link, or a link that gave no reply. */
    internal fun adbError(access: LocalAdb.Access?): String = when (access) {
        null -> "ADB unavailable"
        LocalAdb.Access.READY -> "ADB gave no reply"
        else -> "ADB ${access.name}"
    }

    /** `settings get` prints the number, or "null" for a key never written. */
    internal fun parseSetting(reply: String): Int? {
        val text = reply.trim()
        return if (text == "null") PRIORITY_UNDEFINED else text.toIntOrNull()
    }

    /**
     * Opens [profile] and waits for it, at most [timeoutMillis]; null when there is none (Bluetooth off: Android
     * binds a profile only once it is on). Its callback runs on the main thread: never call this there.
     */
    fun openProfile(context: Context, profile: CarProfile = CarProfile.MUSIC, timeoutMillis: Long = 3_000L): BluetoothProfile? {
        check(Looper.myLooper() != Looper.getMainLooper()) { "openProfile waits for the main thread" }
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return null
        val latch = CountDownLatch(1)
        var opened: BluetoothProfile? = null
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
                opened = proxy
                latch.countDown()
            }

            override fun onServiceDisconnected(id: Int) = Unit
        }
        val asked = runCatching {
            adapter.getProfileProxy(context.applicationContext, listener, profile.id)
        }.getOrDefault(false)
        if (!asked) return null
        if (!latch.await(timeoutMillis, TimeUnit.MILLISECONDS)) {
            // A late callback (Bluetooth turned on much later) must not leave an open proxy behind.
            Thread { if (latch.await(10, TimeUnit.MINUTES)) opened?.let { closeProfile(it, profile) } }
                .apply { isDaemon = true }.start()
            return null
        }
        return opened
    }

    fun closeProfile(proxy: BluetoothProfile, profile: CarProfile = CarProfile.MUSIC) {
        runCatching { BluetoothAdapter.getDefaultAdapter()?.closeProfileProxy(profile.id, proxy) }
    }

    /**
     * Turns [profile] off for [address] through [proxy] when there is one, then through ADB if that failed or there
     * is none. Blocking. Returns the outcome that counts and its log lines; no lines when the session ended first.
     */
    fun block(context: Context, proxy: BluetoothProfile?, address: String, profile: CarProfile = CarProfile.MUSIC,
        stillWanted: () -> Boolean): Pair<Block, List<String>> =
        block(lease(context, profile), proxy?.let { profilePort(context, it, profile) }, { adbPort(context, profile) },
            address, profile, stillWanted)

    internal fun block(lease: Lease, profilePort: Port?, adbPort: () -> Port, address: String,
        profile: CarProfile = CarProfile.MUSIC, stillWanted: () -> Boolean): Pair<Block, List<String>> {
        val first = profilePort?.let { lease.block(address, it, stillWanted) }
        if (first != null && (first !is Block.Failed || first.reason == SESSION_OVER)) {
            return first to listOfNotNull(describe(first, profile).takeIf { first !is Block.Failed })
        }
        val adb = lease.block(address, adbPort(), stillWanted)
        if (adb is Block.Failed && adb.reason == SESSION_OVER) return adb to emptyList()
        val tried = first?.let { describe(it, profile) + "; trying ADB" } ?: "no ${profile.label} to write through; trying ADB"
        return adb to listOf(tried, describe(adb, profile) + " (through ADB)")
    }

    /**
     * Puts back what DiPlay turned off, except [except]'s (evaluated under the lease's lock), through [proxy] when
     * there is one, then what is left through ADB. Blocking. Returns the log lines, each with whether it is a failure.
     */
    fun restore(context: Context, proxy: BluetoothProfile?, profile: CarProfile = CarProfile.MUSIC,
        except: () -> String? = { null }): List<Pair<String, Boolean>> =
        restore(lease(context, profile), proxy?.let { profilePort(context, it, profile) }, { adbPort(context, profile) },
            profile, except)

    internal fun restore(lease: Lease, profilePort: Port?, adbPort: () -> Port, profile: CarProfile = CarProfile.MUSIC,
        except: () -> String?): List<Pair<String, Boolean>> {
        if (!lease.pending()) return emptyList()
        val lines = mutableListOf<Pair<String, Boolean>>()
        if (profilePort != null) {
            lease.restore(profilePort, except)
                .filter { it !is Restore.Failed }
                .forEach { lines += describe(it, profile) to false }
        }
        // Only what the profile could not put back, or everything when no profile is open.
        if (!lease.pending()) return lines
        lease.restore(adbPort(), except).forEach { lines += describe(it, profile) + " (through ADB)" to (it is Restore.Failed) }
        return lines
    }

    /**
     * Puts back what is left off of [profile] through [open] or, without one, a profile opened for it, and closes
     * that profile in any case. Nothing is opened when nothing is left off. Blocking; never on the main thread.
     */
    fun restorePending(context: Context, open: BluetoothProfile?, profile: CarProfile = CarProfile.MUSIC,
        except: () -> String?): List<Pair<String, Boolean>> {
        if (!lease(context, profile).pending()) {
            open?.let { closeProfile(it, profile) }
            return emptyList()
        }
        val proxy = open ?: openProfile(context, profile)
        return try {
            restore(context, proxy, profile, except)
        } finally {
            proxy?.let { closeProfile(it, profile) }
        }
    }

    /** One log phrase for a block, without the address. */
    fun describe(outcome: Block, profile: CarProfile = CarProfile.MUSIC): String = when (outcome) {
        is Block.Done -> "${profile.label} off for the CarPlay iPhone while CarPlay runs (was ${outcome.previous})"
        is Block.AlreadyOff -> if (outcome.ours) "${profile.label} still off for the CarPlay iPhone from before"
            else unrecordedOffHint(profile)
        is Block.Failed -> "${profile.label} not turned off: ${outcome.reason}"
    }

    /**
     * Off without DiPlay's record: the driver's choice, or DiPlay's data cleared (or DiPlay reinstalled) during a
     * session. The two look the same, so DiPlay never turns it on; the line says how the driver can.
     */
    fun unrecordedOffHint(profile: CarProfile = CarProfile.MUSIC): String =
        "${profile.label} for the CarPlay iPhone was already off with no record that DiPlay turned it off (switched" +
            " off in the car's Bluetooth settings, or DiPlay's data was cleared during CarPlay); left off, also after" +
            " CarPlay. To use it again, turn ${profile.carSetting} on for this iPhone in the car's Bluetooth settings" +
            " or pair it again"

    /** One log phrase for a restore, without the address. */
    fun describe(outcome: Restore, profile: CarProfile = CarProfile.MUSIC): String = when (outcome) {
        is Restore.Done -> "${profile.label} back to ${outcome.priority}" +
            if (outcome.previous != outcome.priority) " (was ${outcome.previous}; the Bluetooth service sets only on or off)" else ""
        is Restore.ChangedMeanwhile -> "${profile.label} already changed to ${outcome.priority}; left as it is"
        is Restore.Failed -> "${profile.label} not put back yet: ${outcome.reason}; tried again at the next boot or CarPlay session"
    }
}
