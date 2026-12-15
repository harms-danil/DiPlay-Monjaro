package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.hud.CarProfilePriority.Block
import com.shilapi.xcertplay.hud.CarProfilePriority.PRIORITY_OFF
import com.shilapi.xcertplay.hud.CarProfilePriority.PRIORITY_ON
import com.shilapi.xcertplay.hud.CarProfilePriority.PRIORITY_UNDEFINED
import com.shilapi.xcertplay.hud.CarProfilePriority.Restore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarProfilePriorityTest {
    private val phone = "44:A7:F4:3D:E9:17"
    private val other = "11:22:33:44:55:66"

    private class FakePort(val values: MutableMap<String, Int> = mutableMapOf()) : CarProfilePriority.Port {
        var readable = true
        var writable = true
        /** A firmware that accepts the write and keeps its own value. */
        var ignoresWrites = false
        /** Android 9's BluetoothA2dpSink.setPriority: only off and on. */
        var onOffOnly = false
        /** The write lands, but its reply is lost (an ADB read timeout). */
        var losesReplies = false
        /** Reads fail once a write was made (ADB gone mid-call). */
        var unreadableAfterWrite = false
        /** Addresses whose writes are refused. */
        val refused = mutableSetOf<String>()
        val writes = mutableListOf<Pair<String, Int>>()
        override var lastError: String? = null

        override fun read(address: String): Int? {
            lastError = null
            return if (readable && !(unreadableAfterWrite && writes.isNotEmpty())) values[address] ?: PRIORITY_UNDEFINED
            else null.also { lastError = "refused" }
        }

        override fun target(previous: Int): Int =
            if (!onOffOnly || previous == PRIORITY_OFF || previous == PRIORITY_ON) previous else PRIORITY_ON

        override fun write(address: String, priority: Int): Boolean {
            lastError = null
            if (!writable || address in refused || (onOffOnly && priority != PRIORITY_OFF && priority != PRIORITY_ON)) {
                lastError = "SecurityException"
                return false
            }
            writes += address to priority
            if (!ignoresWrites) values[address] = priority
            if (losesReplies) lastError = "ADB gave no reply"
            return !losesReplies
        }
    }

    private class FakeJournal : CarProfilePriority.Journal {
        val saved = linkedMapOf<String, Int>()
        var accepts = true
        override fun entries(): Map<String, Int> = saved.toMap()
        override fun put(address: String, previous: Int): Boolean = accepts.also { if (it) saved[address] = previous }
        override fun remove(address: String): Boolean = saved.remove(address).let { true }
    }

    @Test fun blockSavesThePreviousValueTurnsItOffAndRestorePutsItBack() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        assertEquals(Block.Done(100), lease.block(phone, port))
        assertEquals(PRIORITY_OFF, port.values[phone])
        assertEquals(mapOf(phone to 100), journal.saved)
        assertTrue(lease.pending())

        assertEquals(listOf(Restore.Done(100)), lease.restore(port))
        assertEquals(100, port.values[phone])
        assertFalse(lease.pending())
    }

    @Test fun aNeverSetPriorityGoesBackToNeverSet() {
        val port = FakePort()
        val lease = CarProfilePriority.Lease(FakeJournal())

        assertEquals(Block.Done(PRIORITY_UNDEFINED), lease.block(phone, port))
        assertEquals(listOf(Restore.Done(PRIORITY_UNDEFINED)), lease.restore(port))
        assertEquals(PRIORITY_UNDEFINED, port.values[phone])
    }

    @Test fun aLowerCaseAddressIsTheSameIphone() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        lease.block(phone.lowercase(), port)

        assertEquals(setOf(phone), journal.saved.keys)
        assertEquals(PRIORITY_OFF, port.values[phone])
        assertEquals(emptyList<Restore>(), lease.restore(port) { phone.lowercase() })
    }

    @Test fun aProfileTheDriverTurnedOffIsNeitherJournaledNorTurnedOn() {
        val port = FakePort(mutableMapOf(phone to PRIORITY_OFF))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        assertEquals(Block.AlreadyOff(ours = false), lease.block(phone, port))
        assertTrue(journal.saved.isEmpty())
        assertTrue(port.writes.isEmpty())
        assertEquals(emptyList<Restore>(), lease.restore(port))
        assertEquals(PRIORITY_OFF, port.values[phone])
    }

    @Test fun aSessionAfterAPowerCutKeepsTheValueSavedBeforeIt() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()
        CarProfilePriority.Lease(journal).block(phone, port)

        // The head unit lost power: a new process, the profile still off.
        val next = CarProfilePriority.Lease(journal)
        assertEquals(Block.AlreadyOff(ours = true), next.block(phone, port))
        assertEquals(mapOf(phone to 100), journal.saved)
        assertEquals(listOf(Restore.Done(100)), next.restore(port))
    }

    @Test fun aRefusedWriteLeavesNothingToRestore() {
        val port = FakePort(mutableMapOf(phone to 100)).apply { writable = false }
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        val outcome = lease.block(phone, port)

        assertEquals(Block.Failed("not written (SecurityException)"), outcome)
        assertTrue(journal.saved.isEmpty())
        assertEquals(100, port.values[phone])
    }

    @Test fun aWriteTheFirmwareDoesNotKeepIsAFailureWithNothingToRestore() {
        val port = FakePort(mutableMapOf(phone to 100)).apply { ignoresWrites = true }
        val journal = FakeJournal()

        val outcome = CarProfilePriority.Lease(journal).block(phone, port)

        assertEquals(Block.Failed("not kept (now 100)"), outcome)
        assertTrue(journal.saved.isEmpty())
    }

    @Test fun nothingIsWrittenWhenThePreviousValueCannotBeSaved() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal().apply { accepts = false }

        assertEquals(Block.Failed("not saved"), CarProfilePriority.Lease(journal).block(phone, port))
        assertTrue(port.writes.isEmpty())
    }

    @Test fun anUnreadablePriorityIsNotTouched() {
        val port = FakePort(mutableMapOf(phone to 100)).apply { readable = false }

        assertEquals(Block.Failed("not readable (refused)"), CarProfilePriority.Lease(FakeJournal()).block(phone, port))
        assertTrue(port.writes.isEmpty())
    }

    @Test fun anEndedSessionWritesNothing() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()

        val outcome = CarProfilePriority.Lease(journal).block(phone, port) { false }

        assertEquals(Block.Failed(CarProfilePriority.SESSION_OVER), outcome)
        assertTrue(port.writes.isEmpty())
        assertTrue(journal.saved.isEmpty())
    }

    @Test fun aProfileTurnedOnMeanwhileIsLeftAsItIs() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)
        lease.block(phone, port)
        port.values[phone] = 1000 // the driver turned media on in the car's Bluetooth settings

        assertEquals(listOf(Restore.ChangedMeanwhile(1000)), lease.restore(port))
        assertEquals(1000, port.values[phone])
        assertFalse(lease.pending())
    }

    @Test fun aFailedRestoreStaysJournaledForTheNextChance() {
        val port = FakePort(mutableMapOf(phone to 100))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)
        lease.block(phone, port)
        port.writable = false

        assertEquals(listOf(Restore.Failed("not written (SecurityException)")), lease.restore(port))
        assertTrue(lease.pending())

        port.writable = true
        assertEquals(listOf(Restore.Done(100)), lease.restore(port))
        assertFalse(lease.pending())
    }

    @Test fun aRunningSessionKeepsItsOwnIphoneOffWhileAnotherGoesBack() {
        val port = FakePort(mutableMapOf(phone to 100, other to 1000))
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)
        lease.block(other, port)
        lease.block(phone, port)

        assertEquals(listOf(Restore.Done(1000)), lease.restore(port) { phone })
        assertEquals(1000, port.values[other])
        assertEquals(PRIORITY_OFF, port.values[phone])
        assertEquals(mapOf(phone to 100), journal.saved)
    }

    @Test fun settingsGetRepliesAreParsed() {
        assertEquals(100, CarProfilePriority.parseSetting("100\n"))
        assertEquals(0, CarProfilePriority.parseSetting("0"))
        assertEquals(-1, CarProfilePriority.parseSetting("-1"))
        assertEquals(PRIORITY_UNDEFINED, CarProfilePriority.parseSetting("null\n"))
        assertEquals(null, CarProfilePriority.parseSetting("/system/bin/sh: settings: not found"))
    }

    @Test fun theSettingsKeyIsAndroidsUpperCaseOne() {
        assertEquals("bluetooth_a2dp_src_priority_44:A7:F4:3D:E9:17", CarProfilePriority.settingsKey(phone.lowercase()))
    }

    // Android 9's HeadsetClientService keeps the car's calls profile under the headset key; there is no own key.
    @Test fun theCallsProfileHasAndroidsKeyAndItsOwnWords() {
        assertEquals("bluetooth_headset_priority_44:A7:F4:3D:E9:17",
            CarProfilePriority.settingsKey(phone.lowercase(), CarProfilePriority.CarProfile.CALLS))
        assertEquals("calls profile off for the CarPlay iPhone while CarPlay runs (was 100)",
            CarProfilePriority.describe(Block.Done(100), CarProfilePriority.CarProfile.CALLS))
        assertTrue(CarProfilePriority.unrecordedOffHint(CarProfilePriority.CarProfile.CALLS).contains("turn phone calls on"))
    }

    // The calls profile may not open (Bluetooth restarting): straight to ADB, saying so.
    @Test fun withoutAProfileTheBlockGoesStraightToAdb() {
        val adb = FakePort(mutableMapOf(phone to 100))
        val (outcome, lines) = CarProfilePriority.block(CarProfilePriority.Lease(FakeJournal()), null, { adb }, phone,
            CarProfilePriority.CarProfile.CALLS) { true }
        assertEquals(Block.Done(100), outcome)
        assertEquals(listOf(
            "no calls profile to write through; trying ADB",
            "calls profile off for the CarPlay iPhone while CarPlay runs (was 100) (through ADB)",
        ), lines)
    }

    @Test fun theBlockLineNamesThePreviousValue() {
        assertEquals("music profile off for the CarPlay iPhone while CarPlay runs (was 100)",
            CarProfilePriority.describe(Block.Done(100)))
    }

    @Test fun aProfileThatTakesOnlyOnAndOffPutsANeverSetValueBackAsOn() {
        val port = FakePort().apply { onOffOnly = true }
        val lease = CarProfilePriority.Lease(FakeJournal())

        assertEquals(Block.Done(PRIORITY_UNDEFINED), lease.block(phone, port))
        assertEquals(listOf(Restore.Done(PRIORITY_ON, PRIORITY_UNDEFINED)), lease.restore(port))
        assertEquals(PRIORITY_ON, port.values[phone])
        assertFalse(lease.pending())
        assertEquals("music profile back to 100 (was -1; the Bluetooth service sets only on or off)",
            CarProfilePriority.describe(Restore.Done(PRIORITY_ON, PRIORITY_UNDEFINED)))
    }

    @Test fun anAutoConnectValueGoesBackExactlyThroughAPortThatTakesIt() {
        val port = FakePort(mutableMapOf(phone to 1000))
        val lease = CarProfilePriority.Lease(FakeJournal())
        lease.block(phone, FakePort(port.values).apply { onOffOnly = true })

        assertEquals(listOf(Restore.Done(1000)), lease.restore(port))
        assertEquals(1000, port.values[phone])
    }

    @Test fun aWriteWhoseReplyWasLostButLandedCounts() {
        val port = FakePort(mutableMapOf(phone to 100)).apply { losesReplies = true }
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        assertEquals(Block.Done(100), lease.block(phone, port))
        assertEquals(mapOf(phone to 100), journal.saved)
        assertEquals(listOf(Restore.Done(100)), lease.restore(port))
        assertFalse(lease.pending())
    }

    @Test fun anUnconfirmedWriteKeepsTheEntrySoTheValueStillGoesBack() {
        val port = FakePort(mutableMapOf(phone to 100)).apply { unreadableAfterWrite = true }
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)

        assertEquals(Block.Failed("not confirmed (refused)"), lease.block(phone, port))
        // The write did land: without the entry the next session would take it for the driver's own choice.
        assertEquals(PRIORITY_OFF, port.values[phone])
        assertEquals(mapOf(phone to 100), journal.saved)

        assertEquals(listOf(Restore.Done(100)), lease.restore(FakePort(port.values)))
        assertFalse(lease.pending())
    }

    @Test fun adbErrorsTellNoLinkFromNoReply() {
        assertEquals("ADB unavailable", CarProfilePriority.adbError(null))
        assertEquals("ADB gave no reply", CarProfilePriority.adbError(com.shilapi.xcertplay.adb.LocalAdb.Access.READY))
        assertEquals("ADB NOT_APPROVED", CarProfilePriority.adbError(com.shilapi.xcertplay.adb.LocalAdb.Access.NOT_APPROVED))
    }

    @Test fun aRefusedProfileFallsBackToAdb() {
        val values = mutableMapOf(phone to 100)
        val profile = FakePort(values).apply { writable = false }
        val adb = FakePort(values)
        val lease = CarProfilePriority.Lease(FakeJournal())

        val (outcome, lines) = CarProfilePriority.block(lease, profile, { adb }, phone) { true }

        assertEquals(Block.Done(100), outcome)
        assertEquals(listOf(
            "music profile not turned off: not written (SecurityException); trying ADB",
            "music profile off for the CarPlay iPhone while CarPlay runs (was 100) (through ADB)",
        ), lines)
    }

    @Test fun aWorkingProfileNeverOpensAdb() {
        val lease = CarProfilePriority.Lease(FakeJournal())
        var adbOpened = false

        val (outcome, lines) = CarProfilePriority.block(lease, FakePort(mutableMapOf(phone to 100)),
            { adbOpened = true; FakePort() }, phone) { true }

        assertEquals(Block.Done(100), outcome)
        assertEquals(1, lines.size)
        assertFalse(adbOpened)
    }

    @Test fun anEndedSessionLogsNothingAndOpensNoAdb() {
        var adbOpened = false
        val (outcome, lines) = CarProfilePriority.block(CarProfilePriority.Lease(FakeJournal()), FakePort(),
            { adbOpened = true; FakePort() }, phone) { false }

        assertEquals(Block.Failed(CarProfilePriority.SESSION_OVER), outcome)
        assertTrue(lines.isEmpty())
        assertFalse(adbOpened)
    }

    @Test fun adbPutsBackOnlyWhatTheProfileCouldNot() {
        val values = mutableMapOf(phone to 1000, other to 100)
        val journal = FakeJournal()
        val lease = CarProfilePriority.Lease(journal)
        lease.block(phone, FakePort(values))
        lease.block(other, FakePort(values))
        // The profile puts one back and refuses the other; ADB writes only that one, with its exact value.
        val profile = FakePort(values).apply { refused += phone }
        val adb = FakePort(values)

        val lines = CarProfilePriority.restore(lease, profile, { adb }) { null }

        assertEquals(listOf(
            "music profile back to 100" to false,
            "music profile back to 1000 (through ADB)" to false,
        ), lines)
        assertEquals(listOf(phone to 1000), adb.writes)
        assertEquals(1000, values[phone])
        assertEquals(100, values[other])
        assertFalse(lease.pending())
    }

    @Test fun aProfileThatPutsEverythingBackNeverOpensAdb() {
        val values = mutableMapOf(phone to 100)
        val lease = CarProfilePriority.Lease(FakeJournal())
        lease.block(phone, FakePort(values))
        var adbOpened = false

        val lines = CarProfilePriority.restore(lease, FakePort(values), { adbOpened = true; FakePort() }) { null }

        assertEquals(listOf("music profile back to 100" to false), lines)
        assertFalse(adbOpened)
    }

    @Test fun withoutAProfileAFailedAdbRestoreIsReportedAndKept() {
        val values = mutableMapOf(phone to 100)
        val lease = CarProfilePriority.Lease(FakeJournal())
        lease.block(phone, FakePort(values))

        val lines = CarProfilePriority.restore(lease, null, { FakePort(values).apply { readable = false } }) { null }

        assertEquals(listOf("music profile not put back yet: not readable (refused); tried again at the next boot or" +
            " CarPlay session (through ADB)" to true), lines)
        assertTrue(lease.pending())
    }
}
