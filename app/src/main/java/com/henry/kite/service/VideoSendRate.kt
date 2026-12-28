package com.henry.kite.service

import com.henry.kite.capture.VideoFormat

/** Android adaptation of doubletake's queue-delay based video rate recovery. */
internal class VideoSendRate(private val nominalRate: Int, frameRate: Int) {
    private val nominalFrameRate = frameRate
    private val minimumRate = (nominalRate / 2).coerceAtLeast(VideoFormat.BIT_RATE_MIN_BPS)
    private var rate = nominalRate
    private var slowFrames = 0
    private var healthyFrames = 0
    private val minimumFrameRate = minOf(nominalFrameRate, maxOf(15, nominalFrameRate / 2))
    var framesPerSecond: Int = nominalFrameRate
        private set

    fun afterWrite(elapsedNs: Long): Int? {
        val framePeriodNs = 1_000_000_000L / framesPerSecond
        val nextRate = if (elapsedNs > framePeriodNs) {
            healthyFrames = 0
            slowFrames++
            if (slowFrames >= SLOW_FRAMES) (rate * 4 / 5).coerceAtLeast(minimumRate) else rate
        } else {
            slowFrames = 0
            healthyFrames++
            if (healthyFrames >= HEALTHY_FRAMES) (rate + nominalRate / 10).coerceAtMost(nominalRate) else rate
        }
        val nextFrameRate = when {
            rate == minimumRate && slowFrames >= SLOW_FRAMES * 3 ->
                (framesPerSecond * 3 / 4).coerceAtLeast(minimumFrameRate)

            rate == nominalRate && healthyFrames >= HEALTHY_FRAMES ->
                (framesPerSecond + 5).coerceAtMost(nominalFrameRate)

            else -> framesPerSecond
        }
        if (nextRate == rate && nextFrameRate == framesPerSecond) return null
        slowFrames = 0
        healthyFrames = 0
        rate = nextRate
        framesPerSecond = nextFrameRate
        return nextRate
    }

    private companion object {
        const val SLOW_FRAMES = 4
        const val HEALTHY_FRAMES = 120
    }
}
