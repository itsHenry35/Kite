package com.henry.kite.airplay.session

import com.henry.kite.airplay.discovery.FeatureFlags
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorTimingTest {
    @Test
    fun `PTP needs the capability and a supported source version`() {
        val ptp = FeatureFlags(1L shl 41)
        assertEquals("PTP", preferredMirrorTiming(ptp, "354.54.6"))
        assertEquals("NTP", preferredMirrorTiming(ptp, "354.54.5"))
        assertEquals("NTP", preferredMirrorTiming(ptp, null))
        assertEquals("NTP", preferredMirrorTiming(FeatureFlags.NONE, "980.71.1"))
    }

    @Test
    fun `an async clock update establishes and preserves the PTP timeline`() = runBlocking {
        val clock = MirrorClock()
        clock.reanchorTimeline(7)
        assertEquals(0L, clock.ptpTimelineId())
        assertFalse(clock.awaitPtpAnchor(5))
        clock.reanchorTimeline(9, allowInitialAnchor = true)
        assertTrue(clock.awaitPtpAnchor(5))
        val sameInstant = System.nanoTime()
        val (before, timeline) = clock.ptpAt(sameInstant)
        assertEquals(9L, timeline)
        clock.reanchorTimeline(12)
        assertEquals(before to 12L, clock.ptpAt(sameInstant))
    }
}
