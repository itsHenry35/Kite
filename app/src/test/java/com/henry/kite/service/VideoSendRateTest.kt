package com.henry.kite.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoSendRateTest {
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
