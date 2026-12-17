package com.shilapi.xcertplay.airplay

/**
 * How fast the iPhone sends a stream's audio against how fast DiPlay says it plays, over windows of
 * [windowNs] (drive 17.12: after a call the iPhone sent music at about 77 % of its speed for 11 minutes,
 * with no packet lost). sentHz is the newest received RTP sample's advance per second, reportedHz the
 * advance of the position DiPlay answers in /feedback; both near the clock rate means a healthy stream.
 * Diagnostics only.
 */
internal class AudioPaceWindow(private val windowNs: Long = 15_000_000_000L) {
    private var newest: Long? = null
    private var packets = 0
    private var feedbacks = 0
    private var startNs: Long? = null
    private var startNewest = 0L
    private var startReported = 0L
    private var jumped = false

    /**
     * [sample] is the RTP timestamp of a received packet, which may arrive out of order. A step of more than
     * [JUMP_SAMPLES] either way is a new timestamp base, not audio sent: the window starts again from it.
     */
    @Synchronized
    fun observeRtp(sample: Int) {
        val unsigned = sample.toLong() and U32
        val current = newest
        val ahead = current?.let { FeedbackPositionMonitor.samplesAhead(unsigned, it) }
        when {
            ahead == null -> newest = unsigned
            ahead > JUMP_SAMPLES || ahead < -JUMP_SAMPLES -> {
                newest = unsigned
                jumped = true
            }
            ahead > 0 -> newest = unsigned
        }
        packets += 1
    }

    /**
     * [reported] is the position just answered in /feedback. Returns a line once a window has passed since the
     * first answer with audio received, and starts the next window there.
     */
    @Synchronized
    fun onFeedback(type: Int, audioType: String, reported: Long, nowNs: Long): String? {
        val received = newest ?: return null
        feedbacks += 1
        if (jumped) {
            jumped = false
            begin(received, reported, nowNs)
            return "Audio: pace type=$type audioType=$audioType rtp jump, new window"
        }
        val start = startNs
        if (start == null) {
            begin(received, reported, nowNs)
            return null
        }
        val elapsedNs = nowNs - start
        if (elapsedNs < windowNs) return null
        val sent = FeedbackPositionMonitor.samplesAhead(received, startNewest)
        val played = FeedbackPositionMonitor.samplesAhead(reported and U32, startReported)
        val line = "Audio: pace type=$type audioType=$audioType windowMs=${elapsedNs / 1_000_000} " +
            "sentHz=${perSecond(sent, elapsedNs)} reportedHz=${perSecond(played, elapsedNs)} " +
            "packets=$packets feedbacks=$feedbacks"
        begin(received, reported, nowNs)
        return line
    }

    private fun begin(received: Long, reported: Long, nowNs: Long) {
        startNs = nowNs
        startNewest = received
        startReported = reported and U32
        packets = 0
        feedbacks = 0
    }

    private fun perSecond(samples: Long, elapsedNs: Long): Long = Math.round(samples * 1e9 / elapsedNs)

    private companion object {
        const val U32 = 0xffff_ffffL
        /** Ten seconds at 48 kHz; a packet holds 1024 samples at most for these streams. */
        const val JUMP_SAMPLES = 480_000L
    }
}
