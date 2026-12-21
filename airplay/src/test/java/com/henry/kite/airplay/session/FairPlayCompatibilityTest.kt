package com.henry.kite.airplay.session

import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.asArray
import com.henry.kite.airplay.plist.asBool
import com.henry.kite.airplay.plist.asData
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asInt
import com.henry.kite.airplay.plist.asLong
import com.henry.kite.airplay.plist.asString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FairPlayCompatibilityTest {

    @Test
    fun `samsung tizen mask is HAP but not FairPlay`() {
        val features = FeatureFlags.parse("0x7F8AD0,0x38BCB46")

        assertFalse(features.supportsFairPlaySap)
        assertTrue(features.supportsUnifiedPairSetup)
        assertTrue(features.supportsCoreUtilsPairing)
        assertTrue(features.supportsCoreUtilsPairingAndEncryption)
        assertFalse(features.usesModernPairing) // third-party bit 51: media-first dialect
    }

    @Test
    fun `apple modern mask advertises FairPlay SAP`() {
        val features = FeatureFlags.parse("0x4A7FDFD5,0x3C177FDE")

        assertTrue(features.supportsFairPlaySap)
        assertTrue(features.usesModernPairing)
    }

    @Test
    fun `fairplay-free HAP first SETUP creates the session with encrypted audio`() {
        val shk = ByteArray(32) { it.toByte() }
        val body = BinaryPlistReader.read(
            SetupRequests.hapLegacyAudioSessionSetup(
                deviceId = "02:00:00:00:00:01",
                sessionUuid = "uuid",
                clientName = "Kite",
                timingPort = 4000,
                streamConnectionId = 42L,
                controlPort = 6000,
                shk = shk,
                uri = "rtsp://1.2.3.4:7000/42",
            ).body!!,
        ).asDict()

        assertEquals("NTP", body?.get("timingProtocol")?.asString())
        assertEquals("980.71.1", body?.get("sourceVersion")?.asString())
        assertEquals(true, body?.get("isScreenMirroringSession")?.asBool())
        val stream = body?.get("streams").asArray()?.first().asDict()
        assertEquals(96L, stream?.get("type")?.asLong())
        assertEquals(2L, stream?.get("ct")?.asLong())
        assertEquals(352L, stream?.get("spf")?.asLong())
        assertEquals(1L shl 18, stream?.get("audioFormat")?.asLong())
        assertEquals(6000, stream?.get("controlPort")?.asInt())
        assertEquals(32, stream?.get("shk")?.asData()?.size)
        assertEquals(null, body?.get("ekey"))
        assertEquals(null, body?.get("eiv"))
    }
}
