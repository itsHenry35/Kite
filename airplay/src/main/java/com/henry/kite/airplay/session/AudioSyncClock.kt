package com.henry.kite.airplay.session

import kotlin.math.abs

/** doubletake audioRTPClock: smooth capture callback jitter against the RTP sample clock. */
internal class AudioSyncClock(private val samplesPerFrame: Int) {
    data class Anchor(val rtp: Int, val capturedAtNanos: Long)

    @Volatile
    var latest: Anchor? = null
        private set

    /** Returns true when the first or a discontinuous capture anchor needs an announcement. */
    fun update(rtp: Int, capturedAtNanos: Long): Boolean {
        val previous = latest
        if (previous == null) {
            latest = Anchor(rtp, capturedAtNanos)
            return true
        }
        val samples = rtp - previous.rtp
        val expected = previous.capturedAtNanos + samples.toLong() * NANOS_PER_SECOND / SAMPLE_RATE
        val phase = capturedAtNanos - expected
        val discontinuity = samples != samplesPerFrame || abs(phase) >= RESET_THRESHOLD_NS
        latest = Anchor(rtp, if (discontinuity) capturedAtNanos else expected + phase / 64)
        return discontinuity
    }

    /** doubletake audioRTPClock.rtpAt: announce the clock at the current monotonic time. */
    fun at(monotonicNanos: Long): Anchor? {
        val anchor = latest ?: return null
        val delta = monotonicNanos - anchor.capturedAtNanos
        val elapsedSamples = delta / NANOS_PER_SECOND * SAMPLE_RATE +
            delta % NANOS_PER_SECOND * SAMPLE_RATE / NANOS_PER_SECOND
        return Anchor(anchor.rtp + elapsedSamples.toInt(), monotonicNanos)
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val RESET_THRESHOLD_NS = 100_000_000L
    }
}
