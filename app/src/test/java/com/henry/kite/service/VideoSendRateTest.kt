package com.henry.kite.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoSendRateTest {
    @Test
    fun `sustained pressure at the bitrate floor lowers the capture frame rate`() {
        val rate = VideoSendRate(10_000_000, frameRate = 60)
        repeat(28) { rate.afterWrite(100_000_000L) }
        assertEquals(45, rate.framesPerSecond)
        repeat(1_000) { rate.afterWrite(100_000L) }
        assertEquals(60, rate.framesPerSecond)
    }

    @Test
    fun `persistent slow writes reduce auto bitrate and stable writes restore it`() {
        val rate = VideoSendRate(10_000_000, 30)
        repeat(3) { assertNull(rate.afterWrite(40_000_000L)) }
        assertEquals(8_000_000, rate.afterWrite(40_000_000L))

        repeat(119) { assertNull(rate.afterWrite(1_000_000L)) }
        assertEquals(9_000_000, rate.afterWrite(1_000_000L))
        repeat(119) { assertNull(rate.afterWrite(1_000_000L)) }
        assertEquals(10_000_000, rate.afterWrite(1_000_000L))
    }
}
