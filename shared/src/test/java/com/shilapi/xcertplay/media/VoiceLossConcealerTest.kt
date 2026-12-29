package com.shilapi.xcertplay.media

import org.concentus.OpusApplication
import org.concentus.OpusEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLossConcealerTest {
    private val rate = 48_000
    private val frame = 960 // 20 ms

    private fun packets(count: Int): List<ByteArray> {
        val encoder = OpusEncoder(rate, 1, OpusApplication.OPUS_APPLICATION_VOIP)
        val out = ByteArray(1500)
        return (0 until count).map { n ->
            val pcm = ShortArray(frame) { i -> (8000 * Math.sin(2 * Math.PI * 300 * (n * frame + i) / rate)).toInt().toShort() }
            val length = encoder.encode(pcm, 0, frame, out, 0, out.size)
            out.copyOf(length)
        }
    }

    private fun decode(concealer: VoiceLossConcealer, packet: ByteArray, lost: Int) =
        concealer.decode(packet, 0, packet.size, lost)

    @Test fun eachPacketIsOneFrameOfLittleEndianPcm() {
        val concealer = VoiceLossConcealer(rate, 1)
        packets(3).forEach { assertEquals(frame * 2, decode(concealer, it, 0)!!.size) }
        assertEquals(3, concealer.decoded)
        assertEquals(0, concealer.concealed)
    }

    /** What the iPhone sends while the other side of a call is quiet: a whole 20 ms frame in three bytes. */
    @Test fun aThreeByteSilenceFrameIsAWholeFrame() {
        val concealer = VoiceLossConcealer(rate, 1)
        packets(3).forEach { decode(concealer, it, 0) }
        val silence = byteArrayOf(0xf8.toByte(), 0xff.toByte(), 0xfe.toByte())
        repeat(10) { assertEquals(960 * rate / 48_000 * 2, decode(concealer, silence, 0)!!.size) }
        assertEquals(0, concealer.failures)
    }

    @Test fun lostPacketsAreGuessedInFrontOfTheNextOne() {
        val concealer = VoiceLossConcealer(rate, 1)
        val (first, second) = packets(2)
        decode(concealer, first, 0)
        // Two packets lost before the second one: two guessed frames, then the packet itself.
        assertEquals(3 * frame * 2, decode(concealer, second, 2)!!.size)
        assertEquals(2, concealer.concealed)
    }

    @Test fun aLongGapIsAPauseNotALoss() {
        val concealer = VoiceLossConcealer(rate, 1)
        val (first, second) = packets(2)
        decode(concealer, first, 0)
        val pcm = decode(concealer, second, 50)
        assertEquals((VoiceLossConcealer.MAX_CONCEALED_PACKETS + 1) * frame * 2, pcm!!.size)
    }

    @Test fun afterFiveBadPacketsTheCarDecoderTakesOver() {
        val concealer = VoiceLossConcealer(rate, 1)
        // A TOC byte for a code 3 packet with an impossible frame count.
        val bad = byteArrayOf(0xff.toByte(), 0x00, 0x00)
        repeat(VoiceLossConcealer.MAX_FAILURES - 1) { decode(concealer, bad, 0) }
        assertFalse(concealer.gaveUp)
        decode(concealer, bad, 0)
        assertTrue(concealer.gaveUp)
    }

    @Test fun stereoAndTheRatesOpusDecodes() {
        assertTrue(VoiceLossConcealer.supports(16_000, 1))
        assertTrue(VoiceLossConcealer.supports(48_000, 2))
        assertFalse(VoiceLossConcealer.supports(44_100, 2))
        assertFalse(VoiceLossConcealer.supports(32_000, 1))
        assertNotNull(VoiceLossConcealer(24_000, 2))
    }
}
