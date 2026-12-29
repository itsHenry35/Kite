package com.henry.kite.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AlacPcmFramerTest {
    @Test
    fun `additional outputs are framed from original PCM across AAC input boundaries`() {
        val pcm = ByteArray(704 * 4) { (it % 251).toByte() }
        val frames = mutableListOf<EncodedAudioFrame>()
        val framer = AlacPcmFramer()
        val start = 1_000_000_000L
        val split = 480 * 4
        framer.append(pcm, split, start, frames::add)
        framer.append(
            pcm.copyOfRange(split, pcm.size),
            pcm.size - split,
            start + 480 * 1_000_000_000L / 44_100,
            frames::add,
        )

        assertEquals(listOf(0L, 352L), frames.map { it.samplePosition })
        assertEquals(start + 352 * 1_000_000_000L / 44_100, frames.last().capturedAtNanos)
        assertArrayEquals(pcm.copyOfRange(0, 352 * 4), frames.first().pcm)
        assertArrayEquals(pcm.copyOfRange(352 * 4, pcm.size), frames.last().pcm)
    }
}
