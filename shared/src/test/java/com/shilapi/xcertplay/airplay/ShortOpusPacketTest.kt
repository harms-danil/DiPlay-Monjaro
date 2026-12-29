package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.media.AudioFocusCoordinator
import java.util.concurrent.LinkedBlockingQueue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The iPhone's silence in a call is a whole Opus frame in three bytes; a shorter packet carries no frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ShortOpusPacketTest {
    private val type = Class.forName("com.shilapi.xcertplay.media.AudioRenderer")
    private val renderer = renderer("telephony")

    private fun renderer(audioType: String) = type.declaredConstructors.single { it.parameterCount == 12 }.apply { isAccessible = true }
        .newInstance(AudioFormat(AudioCodecKind.OPUS, 24_000, 1, 100, audioType), false, false, 0, 0,
            AudioFocusCoordinator(null, false), 0, 300, { _: String -> }, false, null, false)
        .also { field("started").set(it, true) }

    // No decoder is set up here, so a packet that got as far as the decoder is counted as undecodable.
    @Test fun threeBytesReachTheDecoderAndOneDoesNot() {
        handle(renderer, 0xf8, 0xff, 0xfe)
        assertEquals(listOf(0, 0, 1), counts(renderer))
        handle(renderer, 0xf8)
        assertEquals(listOf(1, 0, 1), counts(renderer))
    }

    /** Speech held back by Wi-Fi catches up in the pauses, and no speech is left out. */
    @Test fun silenceIsLeftOutOnlyWhileTheCallRunsLate() {
        handle(renderer, 0xf8, 0xff, 0xfe, waitingMs = 80)
        assertEquals(listOf(0, 0, 1), counts(renderer))
        handle(renderer, 0xf8, 0xff, 0xfe, waitingMs = 1000)
        assertEquals(listOf(0, 1, 1), counts(renderer))
        handle(renderer, 0xf8, 1, 2, 3, 4, waitingMs = 1000)
        assertEquals(listOf(0, 1, 2), counts(renderer))
    }

    @Test fun promptsStillSkipSilence() {
        val prompts = renderer("default")
        handle(prompts, 0xf8, 0xff, 0xfe)
        assertEquals(listOf(1, 0, 0), counts(prompts))
    }

    private fun counts(renderer: Any) = listOf("shortOpusPackets", "lateSilencePackets", "decoderUnavailablePackets")
        .map { (field(it).get(renderer) as Number).toInt() }

    private fun handle(renderer: Any, vararg opus: Int, waitingMs: Int = 0) {
        val rtp = ByteArray(12) + ByteArray(opus.size) { opus[it].toByte() }
        type.getDeclaredMethod("submit", ByteArray::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(renderer, rtp, 0)
        val packet = (field("queue").get(renderer) as LinkedBlockingQueue<*>).poll()!!
        val clockRate = (field("format").get(renderer) as AudioFormat).rtpClockRate
        field("newestRtpSample").set(renderer, waitingMs * clockRate / 1000)
        type.getDeclaredMethod("handle", packet.javaClass).apply { isAccessible = true }.invoke(renderer, packet)
    }

    private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
}
