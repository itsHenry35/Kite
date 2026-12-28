package com.henry.kite.airplay.session

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.plistDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class ReceiverMediaCapabilitiesTest {
    @Test
    fun `AVC honors an advertised 1080p decoder maximum and preserves portrait aspect ratio`() {
        val info = display(1920, 1080)
        val canvas = checkNotNull(receiverVideoCapabilities(FeatureFlags(1L shl 7), info).avc)
        assertEquals(VideoCanvas(1920, 1080), canvas)
        assertEquals(VideoCanvas(864, 1920), canvas.fit(1080, 2400))
    }

    @Test
    fun `only a multi-codec receiver gets the 4K HEVC canvas`() {
        val info = display(3840, 2160)
        val caps = receiverVideoCapabilities(FeatureFlags((1L shl 7) or (1L shl 42)), info)
        assertEquals(VideoCanvas(1280, 720), caps.avc)
        assertEquals(VideoCanvas(3840, 2160), caps.hevc)
        assertEquals(null, receiverVideoCapabilities(FeatureFlags(1L shl 7), info).hevc)
    }

    @Test
    fun `receiver volume preserves mute and applies model-specific correction`() {
        val tv = AirPlayReceiver(
            "TV", InetAddress.getLoopbackAddress(), 7000, null, "AppleTV", null,
            null, null, FeatureFlags(0),
        )
        assertEquals(-27.0, initialReceiverLevel(tv, null, -31.0).db, 0.001)
        assertFalse(initialReceiverLevel(tv, null, -18.0).send)
        val mute = initialReceiverLevel(tv, plistDict { "isMuted" to true }, -12.0)
        assertEquals(-144.0, mute.db, 0.001)
        assertTrue(mute.send)
    }

    private fun display(maxWidth: Int, maxHeight: Int): PlistValue.Dict = plistDict {
        "displays" to PlistValue.Array(
            listOf(
                plistDict {
                    "widthPixels" to 1280
                    "heightPixels" to 720
                    "widthPixelsMax" to maxWidth
                    "heightPixelsMax" to maxHeight
                },
            ),
        )
    }
}
