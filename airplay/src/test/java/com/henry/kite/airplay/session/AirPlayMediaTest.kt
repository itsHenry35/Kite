package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asString
import com.henry.kite.airplay.plist.plistDict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayMediaTest {
    @Test
    fun parsesKnownPlaybackCommands() {
        fun event(code: String) = airPlayMediaEvent(
            "POST",
            "/command",
            "",
            plistDict {
                "type" to "sendMediaRemoteCommand"
                "value" to code
                dict("params") { "kMRMediaRemoteOptionPlaybackPosition" to 12.5 }
            },
        )

        assertEquals(AirPlayMediaEvent.Command(AirPlayMediaCommand(MediaAction.NEXT)), event("nitm"))
        assertEquals(AirPlayMediaEvent.Command(AirPlayMediaCommand(MediaAction.SEEK, 12_500)), event("spos"))
        assertNull(event("unsupported"))
    }

    @Test
    fun decodesReceiverVolumeInTheUnitsOfEachProtocol() {
        val volumeMessage = byteArrayOf(0x08, 52, 0xC2.toByte(), 3, 5, 0x0D, 0, 0, 0, 0)
        val event = plistDict {
            dict("params") { "data" to volumeMessage }
        }
        assertEquals(AirPlayMediaEvent.Volume(-30.0), airPlayMediaEvent("POST", "/command", "", event))
        assertEquals(AirPlayMediaEvent.Volume(0.0), airPlayMediaEvent("SET_PARAMETER", "/", "volume: 0.0", null))
    }

    @Test
    fun publishesTextAndTimestampWithoutArtworkWhenDisabled() {
        val state = AirPlayNowPlaying(
            AirPlayTrack("Test title", "Test artist", "Test album", byteArrayOf(1, 2, 3)),
            30_000,
            2_000,
            1.0,
            setOf(MediaAction.PAUSE),
        )
        val body = checkNotNull(MediaRemoteRequests.info(state, replace = true, artwork = false).body)
        val root = BinaryPlistReader.read(body).asDict()
        val info = root?.get("params").asDict()?.get("params").asDict()
        assertEquals("updateMRNowPlayingInfo", root?.get("type").asString())
        assertEquals("Test title", info?.get("kMRMediaRemoteNowPlayingInfoTitle").asString())
        assertTrue(info?.get("kMRMediaRemoteNowPlayingInfoTimestamp") is PlistValue.Date)
        assertNull(info?.get("kMRMediaRemoteNowPlayingInfoArtworkData"))
    }
}
