package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarHotspotRootReadTest {
    private fun softap(version: Int, ssid: String, keyManagement: Int, key: String?, complete: Boolean = true): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(version)
            out.writeUTF(ssid)
            if (version >= 2) {
                out.writeInt(1)
                out.writeInt(149)
            }
            if (version >= 3) out.writeBoolean(false)
            out.writeInt(keyManagement)
            if (key != null) out.writeUTF(key)
        }
        val all = bytes.toByteArray()
        return if (complete) all else all.copyOf(all.size - 3)
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun read(bytes: ByteArray) = (CarHotspotRootRead.parse(bytes) as CarHotspotRootRead.Parsed.Read).credentials

    @Test fun readsEachVersionOfAndroid8To10() {
        assertEquals(CarHotspotSavedCredentials("Monjaro", "12345678", ManualHotspotSecurity.WPA2),
            read(softap(3, "Monjaro", 4, "12345678")))
        assertEquals(CarHotspotSavedCredentials("Monjaro", "12345678", ManualHotspotSecurity.WPA2),
            read(softap(2, "Monjaro", 4, "12345678")))
        assertEquals(CarHotspotSavedCredentials("Car", "", ManualHotspotSecurity.OPEN), read(softap(1, "Car", 0, null)))
        assertEquals(ManualHotspotSecurity.WPA3, read(softap(3, "Car", 8, "abcdefgh")).security)
        // A non-ASCII name survives the modified UTF-8 the system writes.
        assertEquals("Машина ✓", read(softap(3, "Машина ✓", 4, "12345678")).ssid)
    }

    @Test fun anUnknownLayoutIsNamedWithoutTheDetails() {
        assertEquals(CarHotspotRootRead.Parsed.Failed("softap.conf version 7 not understood"),
            CarHotspotRootRead.parse(softap(7, "Secret", 4, "12345678")))
        assertEquals(CarHotspotRootRead.Parsed.Failed("security type 2 not supported"),
            CarHotspotRootRead.parse(softap(3, "Secret", 2, "12345678")))
        assertEquals(CarHotspotRootRead.Parsed.Failed("softap.conf ends early"),
            CarHotspotRootRead.parse(softap(3, "Secret", 4, "12345678", complete = false)))
        assertEquals(CarHotspotRootRead.Parsed.Failed("the car saved no hotspot name"),
            CarHotspotRootRead.parse(softap(3, " ", 4, "12345678")))
        assertEquals(CarHotspotRootRead.Parsed.Failed("a secured hotspot without a key"),
            CarHotspotRootRead.parse(softap(3, "Secret", 4, "")))
    }

    @Test fun xxdAndOdRepliesAreBothRead() {
        val file = softap(3, "Monjaro", 4, "12345678")
        val xxd = hex(file).chunked(60).joinToString("\n")
        val od = hex(file).chunked(2).chunked(16).joinToString("\n") { " " + it.joinToString(" ") }
        for (body in listOf(xxd, od)) {
            val outcome = CarHotspotRootRead.parseReply("DIPLAY_SOFTAP_BEGIN\nvia=su\n$body\nDIPLAY_SOFTAP_END\n")
            assertEquals("Monjaro", outcome.credentials?.ssid)
            assertEquals("su", outcome.via)
            assertNull(outcome.problem)
        }
        val root = CarHotspotRootRead.parseReply("noise\r\nDIPLAY_SOFTAP_BEGIN\r\nvia=root\r\n${hex(file)}\r\nDIPLAY_SOFTAP_END\r\n")
        assertEquals("root", root.via)
        assertEquals("12345678", root.credentials?.passphrase)
    }

    @Test fun eachFailureHasItsOwnWords() {
        fun problem(body: String) =
            CarHotspotRootRead.parseReply("DIPLAY_SOFTAP_BEGIN\n$body\nDIPLAY_SOFTAP_END").problem
        assertEquals("refused: no root (su not found)", problem("via=none"))
        assertEquals("refused: no root (su refused)", problem("via=su"))
        assertEquals("error: softap.conf not found", problem("via=su\nnofile"))
        assertEquals("error: no xxd or od to read softap.conf", problem("via=root\nnodump"))
        assertEquals("error: softap.conf damaged (odd hex)", problem("via=root\nabc"))
        assertEquals("error: no reply from the shell", CarHotspotRootRead.parseReply(null).problem)
        assertEquals("error: no reply from the shell", CarHotspotRootRead.parseReply("permission denied").problem)
    }

    @Test fun theCommandReadsAsRootAndNeverWrites() {
        val command = CarHotspotRootRead.command()
        assertTrue(command.contains("su 0 sh -c"))
        assertTrue(command.contains("su -c"))
        assertTrue(command.contains("xxd -p /data/misc/wifi/softap.conf"))
        assertTrue(command.contains("od -An -v -tx1 /data/misc/wifi/softap.conf"))
        assertFalse(command.contains(">/data") || command.contains("> /data") || command.contains("rm "))
        val outcome = CarHotspotRootRead.readWithShell({ shell, _ ->
            assertEquals(command, shell)
            "DIPLAY_SOFTAP_BEGIN\nvia=su\n${hex(softap(3, "Monjaro", 4, "12345678"))}\nDIPLAY_SOFTAP_END"
        }, 1_000)
        assertEquals("Monjaro", outcome.credentials?.ssid)
    }

    @Test fun onlyAndroid8To10() {
        assertFalse(CarHotspotRootRead.supported(25))
        assertTrue(CarHotspotRootRead.supported(26))
        assertTrue(CarHotspotRootRead.supported(28))
        assertTrue(CarHotspotRootRead.supported(29))
        assertFalse(CarHotspotRootRead.supported(30))
    }
}
