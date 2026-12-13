package com.shilapi.xcertplay.media

import org.concentus.OpusDecoder

/**
 * Calls and Siri over Wi-Fi lose a packet now and then, and the hardware Opus decoder plays the gap as a click
 * of silence. This decodes the voice in software instead and, for each packet missing before the next one,
 * lets the Opus decoder guess a frame from the speech before it (packet loss concealment).
 *
 * Not thread-safe: the renderer's worker thread owns it. After [MAX_FAILURES] decode errors it gives up, and the
 * renderer goes back to the hardware decoder for the rest of the stream.
 */
internal class VoiceLossConcealer(sampleRate: Int, private val channels: Int) {
    private val decoder = OpusDecoder(sampleRate, channels)
    private val samples = ShortArray(MAX_FRAME_SAMPLES * channels)
    /** The size of the last frame that decoded, which a guessed frame repeats; 20 ms at 48 kHz until then. */
    private var frameSamples = DEFAULT_FRAME_SAMPLES
    var decoded = 0
        private set
    var concealed = 0
        private set
    var failures = 0
        private set
    val gaveUp: Boolean get() = failures >= MAX_FAILURES

    /**
     * Little-endian 16-bit PCM for the [lostBefore] frames guessed in front of [packet] (at most
     * [MAX_CONCEALED_PACKETS]: a longer gap is a pause, not a loss) and for the packet itself;
     * null when the packet did not decode.
     */
    fun decode(packet: ByteArray, offset: Int, length: Int, lostBefore: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        repeat(lostBefore.coerceIn(0, MAX_CONCEALED_PACKETS)) {
            val count = runCatching { decoder.decode(null, 0, 0, samples, 0, frameSamples, false) }.getOrDefault(0)
            if (count > 0) {
                concealed++
                write(out, count)
            }
        }
        val count = try {
            decoder.decode(packet, offset, length, samples, 0, MAX_FRAME_SAMPLES, false)
        } catch (_: Exception) {
            failures++
            return out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: AssertionError) {
            // Concentus checks the reference library's debug assertions and throws an Error (#865): this packet only.
            failures++
            return out.toByteArray().takeIf { it.isNotEmpty() }
        }
        if (count <= 0) {
            failures++
            return out.toByteArray().takeIf { it.isNotEmpty() }
        }
        frameSamples = count
        decoded++
        write(out, count)
        return out.toByteArray()
    }

    private fun write(out: java.io.ByteArrayOutputStream, count: Int) {
        val bytes = ByteArray(count * channels * 2)
        for (i in 0 until count * channels) {
            val value = samples[i].toInt()
            bytes[i * 2] = (value and 0xff).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        out.write(bytes)
    }

    companion object {
        const val DEFAULT_FRAME_SAMPLES = 960
        /** 120 ms at 48 kHz, the longest Opus frame. */
        const val MAX_FRAME_SAMPLES = 5760
        const val MAX_CONCEALED_PACKETS = 6
        const val MAX_FAILURES = 5

        /** Opus decodes at these rates only. */
        fun supports(sampleRate: Int, channels: Int): Boolean =
            sampleRate in setOf(8000, 12000, 16000, 24000, 48000) && channels in 1..2
    }
}
