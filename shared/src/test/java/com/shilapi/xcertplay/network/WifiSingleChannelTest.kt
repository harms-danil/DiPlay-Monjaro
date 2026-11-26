package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.network.WifiSingleChannel.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiSingleChannelTest {
    private val etc = WifiSingleChannel.FILES[0]
    private val firmware = WifiSingleChannel.FILES[1]

    private fun output(verity: String, vendor: String, vararg files: String) =
        "VERITY=$verity\nVENDOR=$vendor\n" + files.joinToString("") { "FILE=$it\n" } + "DIPLAY_SCC_CHECK=0\n"

    @Test fun aStockUnprotectedCarIsOfferedTheChange() {
        val check = WifiSingleChannel.parse(output("", "", "$etc:0:no", "$firmware:0:no"))
        assertEquals(State.OFF, check.state)
        assertFalse(check.backup)
    }

    @Test fun aChangedCarIsOnAndCanRestoreItsBackup() {
        val check = WifiSingleChannel.parse(output("enforcing", "", "$etc:3:yes", "$firmware:3:yes"))
        assertEquals(State.ON, check.state)
        assertTrue(check.backup)
    }

    @Test fun verityOnVendorRefusesTheChangeWhateverTheValue() {
        assertEquals(State.PROTECTED, WifiSingleChannel.parse(output("enforcing", "2", "$etc:0:no", "$firmware:0:no")).state)
    }

    @Test fun anotherChipOrAnUnknownValueIsNotChanged() {
        assertEquals(State.NO_FILES, WifiSingleChannel.parse(output("", "", "$etc:missing:no", "$firmware:missing:no")).state)
        val other = WifiSingleChannel.parse(output("", "", "$etc:4:no", "$firmware:missing:no"))
        assertEquals(State.OTHER, other.state)
        assertEquals("4", other.values)
    }

    @Test fun noRootOrNoAdbIsUnavailable() {
        assertEquals(State.UNAVAILABLE, WifiSingleChannel.parse("su: not found").state)
        assertEquals(State.UNAVAILABLE, WifiSingleChannel.parse(null).state)
    }

    @Test fun theChangeTouchesOnlyAStockZeroAndKeepsTheFirstBackup() {
        val command = WifiSingleChannel.enableCommand()
        assertTrue(command, command.contains("grep -q \"^gWlanMccToSccSwitchMode=0\""))
        assertTrue(command, command.contains("[ -f \${f%.ini}.bak ] || cp -p"))
        assertTrue(command, command.contains("mount -o remount,rw /vendor || exit 3"))
        assertTrue(command, command.contains("mount -o remount,ro /vendor"))
        WifiSingleChannel.FILES.forEach { assertTrue(command.contains(it)) }
    }

    @Test fun onlyTheMarkerCountsAsAChange() {
        assertTrue(WifiSingleChannel.changed("DIPLAY_SCC_CHANGE=0"))
        assertFalse(WifiSingleChannel.changed("mount: Permission denied"))
    }
}
