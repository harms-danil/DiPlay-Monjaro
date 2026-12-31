package com.shilapi.xcertplay.airplay

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Test

class NtpClockPeerTest {
    @org.junit.Before fun needsIpv6Loopback() {
        org.junit.Assume.assumeTrue("no IPv6 loopback", runCatching {
            java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("::1")).use { true }
        }.getOrDefault(false))
    }

    private val iphone = InetAddress.getByName("::1")
    private val stranger = InetAddress.getByName("127.0.0.1")

    private fun skewedResponse(request: ByteArray): ByteArray {
        val t1 = ByteBuffer.wrap(request).getLong(TRANSMIT)
        val response = ByteArray(32)
        response[0] = 0x80.toByte()
        response[1] = 211.toByte()
        val buffer = ByteBuffer.wrap(response)
        buffer.putLong(ORIGINATE, t1)
        buffer.putLong(RECEIVE, t1 + SKEW)
        buffer.putLong(TRANSMIT, t1 + SKEW)
        return response
    }

    /** Seconds the synced clock is ahead of this host's wall clock. */
    private fun driftSeconds(ntp: NtpClock): Long {
        val synced = ntp.syncedNtp().shiftRight(32).toLong()
        return synced - (System.currentTimeMillis() / 1000 + NTP_EPOCH_OFFSET)
    }

    private var heardNs: Long? = null

    private fun runExchange(replyFrom: InetAddress): Long {
        val ntp = NtpClock()
        val phone = DatagramSocket(InetSocketAddress(iphone, 0))
        val replier = DatagramSocket(InetSocketAddress(replyFrom, 0))
        try {
            phone.soTimeout = 3000
            val port = ntp.listen()
            ntp.start(iphone, phone.localPort)
            repeat(2) {
                val request = DatagramPacket(ByteArray(64), 64)
                phone.receive(request)
                val response = skewedResponse(request.data.copyOf(32))
                replier.send(DatagramPacket(response, response.size, replyFrom, port))
            }
            Thread.sleep(300)
            heardNs = ntp.lastReplyNs
            return driftSeconds(ntp)
        } finally {
            ntp.close()
            phone.close()
            replier.close()
        }
    }

    @Test
    fun aStrangersResponseCannotMoveTheClock() {
        val drift = runExchange(replyFrom = stranger)
        assertTrue("clock skewed by a non-peer source: drift=${drift}s", Math.abs(drift) < 60)
        org.junit.Assert.assertNull("a stranger is no sign of the iPhone", heardNs)
    }

    @Test
    fun thePhonesResponseStillMovesTheClock() {
        val drift = runExchange(replyFrom = iphone)
        assertTrue("clock did not follow the peer: drift=${drift}s", drift > 3000)
        assertTrue("the answer is remembered", System.nanoTime() - checkNotNull(heardNs) in 0..5_000_000_000L)
    }

    @Test
    fun aLateAnswerIsASignOfTheIPhoneButNoSampleForTheClock() {
        val ntp = NtpClock()
        DatagramSocket(InetSocketAddress(iphone, 0)).use { phone ->
            try {
                phone.soTimeout = 3000
                val port = ntp.listen()
                ntp.start(iphone, phone.localPort)
                fun request() = DatagramPacket(ByteArray(64), 64).also(phone::receive).data.copyOf(32)
                // Each answer leaves after the next request is out. The clock moves only after two samples.
                var asked = request()
                repeat(2) {
                    val next = request()
                    val late = skewedResponse(asked)
                    val before = ntp.lastReplyNs
                    phone.send(DatagramPacket(late, late.size, iphone, port))
                    val deadline = System.nanoTime() + 3_000_000_000L
                    while (ntp.lastReplyNs == before && System.nanoTime() < deadline) Thread.sleep(10)
                    org.junit.Assert.assertNotEquals("the late answer was heard", before, ntp.lastReplyNs)
                    asked = next
                }
                Thread.sleep(100)
                assertTrue("a late answer moved the clock", Math.abs(driftSeconds(ntp)) < 60)
            } finally {
                ntp.close()
            }
        }
    }

    private companion object {
        const val ORIGINATE = 8
        const val RECEIVE = 16
        const val TRANSMIT = 24
        const val SKEW = 3600L shl 32
        const val NTP_EPOCH_OFFSET = 2_208_988_800L
    }

    // Drive 17.12: one line a minute says how the clock sync went, even when nothing happened.
    @Test fun theSyncLineComesOnceAMinute() {
        val ntp = NtpClock()
        org.junit.Assert.assertNull(ntp.statsLine(0))
        org.junit.Assert.assertNull(ntp.statsLine(59_000_000_000L))
        org.junit.Assert.assertEquals("clock sync: windowMs=60000 phoneRequests=0 replies=0 used=0 steps=0 " +
            "adjustedMs=+0.00 rttMs=none", ntp.statsLine(60_000_000_000L))
        org.junit.Assert.assertNull(ntp.statsLine(61_000_000_000L))
    }
}
