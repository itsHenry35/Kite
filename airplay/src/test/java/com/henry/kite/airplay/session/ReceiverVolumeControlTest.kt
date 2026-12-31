package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.plistDict
import com.henry.kite.airplay.rtsp.RtspResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverVolumeControlTest {
    @Test
    fun `records a requested volume only after the receiver accepts it`() = runBlocking {
        var status = 501
        val control = ReceiverVolumeControl("rtsp://receiver/audio") {
            RtspResponse(status, "", emptyMap(), ByteArray(0))
        }

        assertNull(control.levelDb)
        assertFalse(control.setLevel(-12.0))
        assertNull(control.levelDb)

        status = 200
        assertTrue(control.setLevel(-12.0))
        assertEquals(-12.0, checkNotNull(control.levelDb), 0.0)
    }

    @Test
    fun `observes reported level and explicit mute without sending a request`() {
        val control = ReceiverVolumeControl("rtsp://receiver/audio") { error("Unexpected RTSP request") }

        control.observeInitialLevel(plistDict { "initialVolume" to -9.0 })
        assertEquals(-9.0, checkNotNull(control.levelDb), 0.0)

        control.observeInitialLevel(
            plistDict {
                "isMuted" to true
                "initialVolume" to -9.0
            },
        )
        assertEquals(-144.0, checkNotNull(control.levelDb), 0.0)
    }
}
