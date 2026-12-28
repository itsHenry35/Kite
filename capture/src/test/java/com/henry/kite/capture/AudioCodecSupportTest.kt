package com.henry.kite.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioCodecSupportTest {
    @Test
    fun `AirPlay ELD requires stereo 480-sample AudioSpecificConfig without SBR`() {
        assertTrue(isAirPlayEldConfig(byteArrayOf(0xf8.toByte(), 0xe8.toByte(), 0x50)))
        assertFalse(isAirPlayEldConfig(byteArrayOf(0xf8.toByte(), 0xe8.toByte(), 0x40)))
        assertFalse(isAirPlayEldConfig(byteArrayOf(0xf8.toByte(), 0xe8.toByte(), 0x51)))
    }
}
