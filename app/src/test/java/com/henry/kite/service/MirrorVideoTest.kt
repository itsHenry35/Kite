package com.henry.kite.service

import com.henry.kite.airplay.session.ReceiverVideoCapabilities
import com.henry.kite.airplay.session.VideoCanvas
import com.henry.kite.capture.VideoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MirrorVideoTest {
    private val requested = VideoFormat.forDisplay(1920, 1080, frameRate = 60, bitRate = 12_000_000)
    private val receiver = ReceiverVideoCapabilities(avc = VideoCanvas(1280, 720), hevc = null)

    @Test
    fun `receiver resolution limit reduces the capture by default`() {
        val capture = selectMirrorVideo(requested, receiver, bitRateOverride = requested.bitRate)

        assertEquals(requested.copy(width = 1280, height = 704), capture.format)
        assertFalse(capture.hevc)
    }

    @Test
    fun `ignoring the receiver resolution limit keeps the requested format`() {
        val capture = selectMirrorVideo(
            requested,
            receiver,
            bitRateOverride = requested.bitRate,
            ignoreReceiverResolutionLimit = true,
        )

        assertEquals(requested, capture.format)
        assertFalse(capture.hevc)
    }
}
