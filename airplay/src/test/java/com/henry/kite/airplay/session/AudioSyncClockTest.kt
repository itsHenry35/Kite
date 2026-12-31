package com.henry.kite.airplay.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSyncClockTest {
    @Test
    fun `media starts one frame after RECORD and retains capture gaps`() {
        val clock = MirrorAudioRtpClock()

        assertEquals(352, clock.next(sourcePosition = 9_000L))
        assertEquals(704, clock.next(sourcePosition = 9_352L))
        assertEquals(1_408, clock.next(sourcePosition = 10_056L))
    }

    @Test
    fun `jitter is smoothed and a dropped frame reanchors the sync clock`() {
        val clock = AudioSyncClock(MirrorAudioCodec.ALAC.samplesPerFrame)
        val first = 1_000_000_000L
        val next = first + 352L * 1_000_000_000L / 44_100
        assertTrue(clock.update(100, first))
        assertFalse(clock.update(452, next + 6_400_000L))
        assertEquals(AudioSyncClock.Anchor(452, next + 100_000L), clock.latest)
        assertTrue(clock.update(1156, next + 16_000_000L))
        assertEquals(AudioSyncClock.Anchor(1156, next + 16_000_000L), clock.latest)
        assertEquals(AudioSyncClock.Anchor(1597, next + 26_000_000L), clock.at(next + 26_000_000L))
    }

    @Test
    fun `a normal AAC ELD frame keeps the audio clock anchored`() {
        val clock = AudioSyncClock(MirrorAudioCodec.AAC_ELD.samplesPerFrame)
        val first = 1_000_000_000L
        val next = first + 480L * 1_000_000_000L / 44_100

        assertTrue(clock.update(480, first))
        assertFalse(clock.update(960, next))
        assertEquals(AudioSyncClock.Anchor(960, next), clock.latest)
    }
}
