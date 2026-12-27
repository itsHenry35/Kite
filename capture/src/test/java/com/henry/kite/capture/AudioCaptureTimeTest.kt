package com.henry.kite.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioCaptureTimeTest {
    @Test
    fun `device sample position locates the start of a buffered frame`() {
        assertEquals(
            990_000_000L,
            audioCaptureTime(441, 441, 44_100, 1_010_000_000L, 882, 1_000_000_000L),
        )
    }

    @Test
    fun `a missing or implausible timestamp falls back to the read boundary`() {
        assertEquals(990_000_000L, audioCaptureTime(0, 441, 44_100, 1_000_000_000L, null, 0))
        assertEquals(990_000_000L, audioCaptureTime(0, 441, 44_100, 1_000_000_000L, 0, 2_000_000_000L))
    }
}
