package com.henry.kite.service

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioOutputVolumeTest {
    @Test
    fun `group volume preserves the ratio of slider positions`() {
        val balance = mapOf("screen" to -10f, "speaker" to -20f)

        assertEquals(mapOf("screen" to -20f, "speaker" to -25f), adjustOutputVolumes(balance, -20f))
        assertEquals(mapOf("screen" to 0f, "speaker" to -15f), adjustOutputVolumes(balance, 0f))
    }

    @Test
    fun `raising the master from the floor recovers the original balance`() {
        val balance = mapOf("screen" to -10f, "speaker" to -20f)

        assertEquals(mapOf("screen" to -30f, "speaker" to -30f), adjustOutputVolumes(balance, -30f))
        assertEquals(balance, adjustOutputVolumes(balance, -10f))
    }

    @Test
    fun `a group already at the minimum rises together`() {
        val balance = mapOf("screen" to -30f, "speaker" to -30f)

        assertEquals(mapOf("screen" to -20f, "speaker" to -20f), adjustOutputVolumes(balance, -20f))
    }
}
