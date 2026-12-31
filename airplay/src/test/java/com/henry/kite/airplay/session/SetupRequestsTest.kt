package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.asArray
import com.henry.kite.airplay.plist.asBool
import com.henry.kite.airplay.plist.asData
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asDouble
import com.henry.kite.airplay.plist.asInt
import com.henry.kite.airplay.plist.asLong
import com.henry.kite.airplay.plist.asString
import com.henry.kite.airplay.plist.plistDict
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * The stream SETUP bodies are parsed back here so a field that silently drifts
 * (a compression type the receiver rejects, a frame length that no longer
 * matches the RTP timestamp step) fails in a test instead of as silent audio
 * on real receivers. The ct value once went out as 0x80=128, which no receiver
 * accepts; these assertions pin the wire shape.
 */
class SetupRequestsTest {
    @Test
    fun `grouped HAP audio advertises the same lead as direct audio`() {
        val lead = MirrorPlayout.GROUPED_AUDIO.audioSamples
        val request = ModernSetupRequests.hapAudioSetup(
            streamConnectionId = 1L,
            shk = ByteArray(32),
            controlPort = 7001,
            uri = "rtsp://receiver/1",
            latencySamples = lead,
        )
        val stream = BinaryPlistReader.read(checkNotNull(request.body)).asDict()
            ?.get("streams").asArray()?.single().asDict()

        assertEquals(ModernAudioStream.DIRECT_AUDIO_LEAD_SAMPLES, lead)
        assertEquals(lead, stream?.get("latencyMax").asInt())
        assertEquals(MirrorPlayout.NORMAL.videoMs, MirrorPlayout.GROUPED_AUDIO.videoMs)
    }

    @Before
    fun pinOsVersion() {
        // android.os.Build is unavailable on the JVM.
        SetupRequests.osVersionOverride = "17"
    }

    @Test
    fun `mirror ELD setup uses the matching frame size and the normal audio lead`() {
        val request = ModernSetupRequests.modernAudioSetup(
            14L,
            ByteArray(32),
            6001,
            "rtsp://test",
            codec = MirrorAudioCodec.AAC_ELD,
            latencySamples = MirrorPlayout.NORMAL.audioSamples,
        )
        val stream = BinaryPlistReader.read(request.body!!).asDict()?.get("streams").asArray()?.single().asDict()
        assertEquals(8, stream?.get("ct").asInt())
        assertEquals(480, stream?.get("spf").asInt())
        assertEquals(1L shl 24, stream?.get("audioFormat").asLong())
        assertEquals(3_748, stream?.get("latencyMax").asInt())
    }

    @Test
    fun `screen mirroring announces a 75 millisecond video lead`() {
        val request = ModernSetupRequests.modernVideoSetup(
            streamConnectionId = 14L,
            shk = ByteArray(32),
            shiv = ByteArray(16),
            uri = "rtsp://test",
            latencyMs = MirrorPlayout.NORMAL.videoMs,
        )
        val stream = BinaryPlistReader.read(request.body!!).asDict()?.get("streams").asArray()?.single().asDict()
        assertEquals(75, stream?.get("latencyMs").asInt())
    }

    @Test
    fun `direct audio advertises a realtime ALAC media stream with both UDP ports`() {
        val key = ByteArray(32) { it.toByte() }
        val request = DirectAudioSetupRequests.stream("rtsp://127.0.0.1/1", 1L, key, 6001, 6002)
        val descriptor = BinaryPlistReader.read(request.body!!).asDict()
            ?.get("streams").asArray()?.single().asDict()

        assertEquals(96, descriptor?.get("type").asInt())
        assertEquals(2, descriptor?.get("ct").asInt())
        assertEquals(352, descriptor?.get("spf").asInt())
        assertEquals(44_100, descriptor?.get("sr").asInt())
        assertEquals(1L shl 18, descriptor?.get("audioFormat").asLong())
        assertEquals(true, descriptor?.get("isMedia").asBool())
        assertEquals(false, descriptor?.get("supportsDynamicStreamID").asBool())
        assertEquals(1L, descriptor?.get("streamConnectionID").asLong())
        assertEquals(6001, descriptor?.get("controlPort").asInt())
        assertEquals(6002, descriptor?.get("dataPort").asInt())
        assertEquals(11_025, descriptor?.get("latencyMin").asInt())
        assertEquals(88_200, descriptor?.get("latencyMax").asInt())
        assertArrayEquals(key, descriptor?.get("shk").asData())
        assertNull(descriptor?.get("usingScreen"))
    }

    @Test
    fun `direct audio announces either an NTP port or PTP peer information`() {
        val peer = plistDict {
            "ID" to "clock-group"
            "ClockID" to Long.MIN_VALUE
        }
        val ptp = DirectAudioSetupRequests.session("rtsp://127.0.0.1/1", "device", "session", 0, peer, "Kite")
        val ntp = DirectAudioSetupRequests.session("rtsp://127.0.0.1/1", "device", "session", 6000, null, "Kite")
        val ptpBody = BinaryPlistReader.read(ptp.body!!).asDict()
        val ntpBody = BinaryPlistReader.read(ntp.body!!).asDict()

        assertEquals("PTP", ptpBody?.get("timingProtocol").asString())
        assertEquals(peer, ptpBody?.get("timingPeerInfo"))
        assertEquals(peer, ptpBody?.get("timingPeerList").asArray()?.single())
        assertEquals("Kite", ptpBody?.get("name").asString())
        assertNull(ptpBody?.get("timingPort"))
        assertEquals("NTP", ntpBody?.get("timingProtocol").asString())
        assertEquals("Kite", ntpBody?.get("name").asString())
        assertEquals(6000, ntpBody?.get("timingPort").asInt())
        assertNull(ntpBody?.get("timingPeerInfo"))
    }

    @Test
    fun `mirror feedback seed is carried only in the stream connections layout`() {
        val uri = "rtsp://127.0.0.1/1"
        val key = ByteArray(32)
        val modern = ModernSetupRequests.modernAudioSetup(1L, key, 5000, uri, feedbackSeed = Long.MIN_VALUE)
        val legacy = ModernSetupRequests.modernAudioSetup(
            1L,
            key,
            5000,
            uri,
            AudioSetupLayout.CONTROL_PORT,
            feedbackSeed = Long.MIN_VALUE,
        )
        val modernStream = BinaryPlistReader.read(modern.body!!).asDict()
            ?.get("streams").asArray()?.single().asDict()
        val legacyStream = BinaryPlistReader.read(legacy.body!!).asDict()
            ?.get("streams").asArray()?.single().asDict()
        val feedback = modernStream?.get(
            "streamConnections",
        ).asDict()?.get("streamConnectionTypeMediaDataControl").asDict()
        assertEquals(Long.MIN_VALUE, feedback?.get("streamConnectionKeyEncryptionSeed").asLong())
        assertEquals(5000, legacyStream?.get("controlPort").asInt())
        assertNull(legacyStream?.get("streamConnections"))
    }

    @Test
    fun `legacy audio setup declares ALAC with the matching frame length`() {
        val body = BinaryPlistReader.read(
            SetupRequests.audioStreamSetup(
                deviceId = "02:00:00:00:00:01",
                sessionUuid = "uuid",
                streamConnectionId = 42L,
                controlPort = 5000,
            ).body!!,
        ).asDict()

        val stream = body?.get("streams").asArray()?.first().asDict()
        assertEquals(2L, stream?.get("ct")?.asLong()) // ALAC
        assertEquals(352L, stream?.get("spf")?.asLong()) // must equal the RTP timestamp step
        assertEquals(1L shl 18, stream?.get("audioFormat")?.asLong())
        assertEquals(5000, stream?.get("controlPort")?.asInt())
        assertEquals(42L, stream?.get("streamConnectionID")?.asLong())
        assertEquals(false, stream?.get("isMedia")?.asBool())
        assertEquals(true, stream?.get("usingScreen")?.asBool())
    }

    @Test
    fun `legacy video setup carries the encoded geometry`() {
        val body = BinaryPlistReader.read(
            SetupRequests.videoStreamSetup(
                deviceId = "02:00:00:00:00:01",
                sessionUuid = "uuid",
                streamConnectionId = 7L,
                width = 1072,
                height = 2400,
                frameRate = 120,
            ).body!!,
        ).asDict()

        val stream = body?.get("streams").asArray()?.first().asDict()
        assertEquals(110L, stream?.get("type")?.asLong())
        assertEquals(7L, stream?.get("streamConnectionID")?.asLong())
        assertEquals(1072, stream?.get("width")?.asInt())
        assertEquals(2400, stream?.get("height")?.asInt())
        // refreshRate is the frame PERIOD in seconds (1/120 = 0.008333…), as on the wire.
        assertEquals(1.0 / 120, stream?.get("refreshRate")?.asDouble() ?: 0.0, 1e-9)
    }

    @Test
    fun `modern audio setup declares ALAC with the ChaCha stream key`() {
        val shk = ByteArray(32) { it.toByte() }
        val body = BinaryPlistReader.read(
            ModernSetupRequests.modernAudioSetup(
                streamConnectionId = 9L,
                shk = shk,
                controlPort = 6000,
                uri = "rtsp://1.2.3.4:7000/9",
            ).body!!,
        ).asDict()

        val stream = body?.get("streams").asArray()?.first().asDict()
        assertEquals(2L, stream?.get("ct")?.asLong()) // ALAC — doubletake's default for macOS
        assertEquals(352L, stream?.get("spf")?.asLong())
        assertEquals(1L shl 18, stream?.get("audioFormat")?.asLong())
        assertEquals(2L, stream?.get("redundantAudio")?.asLong())
        assertEquals(shk.size, stream?.get("shk")?.asData()?.size)
        val connections = stream?.get("streamConnections").asDict()
        assertEquals(
            true,
            connections?.get("streamConnectionTypeRTP").asDict()
                ?.get("streamConnectionKeyUseStreamEncryptionKey")?.asBool(),
        )
        assertEquals(
            6000,
            connections?.get("streamConnectionTypeRTCP").asDict()?.get("streamConnectionKeyPort")?.asInt(),
        )
    }

    @Test
    fun `controlPort layout can create an encrypted audio stream`() {
        val request = ModernSetupRequests.modernAudioSetup(
            streamConnectionId = 9L,
            shk = ByteArray(32),
            controlPort = 6000,
            uri = "rtsp://1.2.3.4:7000/9",
            layout = AudioSetupLayout.CONTROL_PORT,
        )
        val body = BinaryPlistReader.read(request.body!!).asDict()
        val stream = body?.get("streams").asArray()?.first().asDict()
        assertEquals(6000, stream?.get("controlPort").asInt())
        assertEquals(null, stream?.get("streamConnections"))
        assertEquals(32, stream?.get("shk").asData()?.size)
    }

    @Test
    fun `legacy session setup carries the FairPlay key material at the root`() {
        val eiv = ByteArray(16) { 1 }
        val ekey = ByteArray(72) { 2 }
        val body = BinaryPlistReader.read(
            SetupRequests.sessionSetup(
                deviceId = "02:00:00:00:00:01",
                sessionUuid = "uuid",
                clientName = "Test",
                timingPort = 4000,
                eiv = eiv,
                ekey = ekey,
            ).body!!,
        ).asDict()

        assertEquals(16, body?.get("eiv")?.asData()?.size)
        assertEquals(72, body?.get("ekey")?.asData()?.size)
        assertEquals(4000, body?.get("timingPort")?.asInt())
        assertEquals(true, body?.get("isScreenMirroringSession")?.asBool())
    }
}
