package com.shilapi.xcertplay.media

/** Tracks the unsigned AudioTrack head across wrap without flushing already queued sound. */
internal class AudioBufferProgress(private val frameBytes: Int) {
    private var writtenBytes = 0L
    private var playedFrames = 0L
    private var lastHead = 0L

    fun written(bytes: Int) { writtenBytes += bytes }

    fun queuedBytes(rawHead: Int): Long {
        val head = rawHead.toLong() and 0xffff_ffffL
        playedFrames += (head - lastHead) and 0xffff_ffffL
        lastHead = head
        return (writtenBytes - playedFrames * frameBytes).coerceAtLeast(0)
    }

    /** [rebuffers]: see [rebuffersAfterStarving]. */
    fun shouldRebuffer(rebuffers: Boolean, playing: Boolean, underrunSinceStart: Boolean,
        compressedQueueEmpty: Boolean, rawHead: Int, floorBytes: Long): Boolean =
        rebuffers && playing && underrunSinceStart && compressedQueueEmpty &&
            queuedBytes(rawHead) <= floorBytes

    companion object {
        /**
         * Which streams fill their start level again after the track starved: music, and a call that has a start
         * level of its own (Wi-Fi, [MediaAudioBuffer.WIRELESS_CALL_MILLIS]). A Monjaro call over Wi-Fi
         * (2026-12-13) lost its 120 ms in one 100 ms gap at 17:08:19 and never got it back: packets then came
         * exactly as fast as they played, at most 40 ms queued, 25 underruns a second and a crackle to the end
         * of the call. Filling up again costs one short pause. Siri and a USB call keep the low-latency level.
         */
        fun rebuffersAfterStarving(channel: AudioChannel?, callBufferMillis: Int): Boolean =
            channel == AudioChannel.MEDIA || (channel == AudioChannel.PHONE && callBufferMillis > 0)
    }
}
