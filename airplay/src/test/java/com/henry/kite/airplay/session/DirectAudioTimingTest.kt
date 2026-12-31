package com.henry.kite.airplay.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class DirectAudioTimingTest {
    @Test
    fun `grouped RAOP maps late join and dropped frames to captured audio time`() {
        val earliest = RaopGroupTimeline()
        val joined = RaopGroupTimeline()
        val step = RaopAudioStream.SAMPLES_PER_FRAME
        val origin = RaopAudioStream.FIRST_TIMESTAMP

        assertEquals(origin, earliest.append(25 * step, 100L))
        assertEquals(origin + 3 * step, earliest.append(28 * step, 200L))
        assertEquals(origin, joined.append(28 * step, 200L))

        assertEquals(earliest.anchor?.ntp, joined.anchor?.ntp)
        assertEquals(origin + step, joined.append(29 * step, 210L))
    }

    @Test
    fun `direct TimeAnnounce maps both positions to one playhead`() {
        val ntp = ByteBuffer.wrap(directAudioTimeAnnounce(true, -12, 123L, null))
        assertEquals(20, ntp.capacity())
        assertEquals(0x90, ntp[0].toUByte().toInt())
        assertEquals(0xd4, ntp[1].toUByte().toInt())
        assertEquals(7, ntp.getShort(2).toInt())
        assertEquals(-12, ntp.getInt(4))
        assertEquals(123L, ntp.getLong(8))
        assertEquals(-12, ntp.getInt(16))

        val ptp = ByteBuffer.wrap(directAudioTimeAnnounce(false, 111, 456L, Long.MIN_VALUE))
        assertEquals(28, ptp.capacity())
        assertEquals(0xd7, ptp[1].toUByte().toInt())
        assertEquals(6, ptp.getShort(2).toInt())
        assertEquals(111, ptp.getInt(4))
        assertEquals(456L, ptp.getLong(8))
        assertEquals(111, ptp.getInt(16))
        assertEquals(Long.MIN_VALUE, ptp.getLong(20))
    }

    @Test
    fun `PTP follow up carries the sync sequence and full clock timestamp`() {
        val clockId = 0x1020304050607080L
        val packet = PtpPackets.followUp(clockId, 0x1234, 1_700_000_000_123_456_789L)
        val header = checkNotNull(PtpPackets.read(packet, packet.size))
        assertEquals(0x18, header[0].toInt())
        assertEquals(96, header.getShort(2).toInt())
        assertEquals(clockId, header.getLong(20))
        assertEquals(0x1234, header.getShort(30).toInt())
        assertEquals(1_700_000_000, header.getInt(36))
        assertEquals(123_456_789, header.getInt(40))
        assertEquals(clockId, header.getLong(86))
        assertNull(PtpPackets.read(packet, packet.size - 1))
    }
}
