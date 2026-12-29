package com.henry.kite.ui.components

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.session.SessionState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress

class StatusPanelTest {
    private val receiver = AirPlayReceiver(
        name = "Living Room",
        address = InetAddress.getLoopbackAddress(),
        port = 7000,
        deviceId = null,
        model = null,
        sourceVersion = null,
        publicIdentifier = null,
        publicKeyHex = null,
        features = FeatureFlags(0L),
    )

    @Test
    fun `live statistics do not change the indicator animation key`() {
        val first = SessionState.Mirroring(receiver, width = 1280, height = 720, frameRate = 30)
        val second = first.copy(kilobitsPerSecond = 735)
        val audio = SessionState.StreamingAudio(receiver, 160)

        assertEquals(StatusIndicator.ACTIVE, first.statusIndicator())
        assertEquals(first.statusIndicator(), second.statusIndicator())
        assertEquals(audio.statusIndicator(), audio.copy(kilobitsPerSecond = 172).statusIndicator())
    }
}
