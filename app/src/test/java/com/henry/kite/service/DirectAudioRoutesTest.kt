package com.henry.kite.service

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.pairing.PairingException
import com.henry.kite.airplay.rtsp.RtspException
import com.henry.kite.airplay.session.AudioApprovalTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.SocketTimeoutException

class DirectAudioRoutesTest {
    @Test
    fun `Shairport Sync can start audio from its AirPlay service alone`() {
        val receiver = AirPlayReceiver(
            name = "Kite Living Room",
            address = InetAddress.getLoopbackAddress(),
            port = 7000,
            deviceId = null,
            model = "ShairportSync",
            sourceVersion = "366.0",
            publicIdentifier = null,
            publicKeyHex = null,
            features = FeatureFlags.parse("0x405C4A00,0x5C340"),
        )
        val restored = SerializableReceiver.from(receiver).toReceiver()

        assertTrue(restored.castsAudioOnly)
        assertEquals(listOf(DirectAudioRoute.AIRPLAY2), restored.directAudioRoutes())
        assertFalse(restored.copy(features = FeatureFlags(restored.features.raw or (1L shl 7))).castsAudioOnly)
        assertFalse(restored.copy(features = FeatureFlags.NONE).castsAudioOnly)
    }

    @Test
    fun `serialization keeps direct audio discovery and AirPlay 2 is tried before RAOP`() = runBlocking {
        val receiver = AirPlayReceiver(
            name = "Mac",
            address = InetAddress.getLoopbackAddress(),
            port = 7000,
            deviceId = null,
            model = null,
            sourceVersion = "450.1.0",
            publicIdentifier = null,
            publicKeyHex = null,
            features = FeatureFlags((1L shl 38) or (1L shl 48)),
            hasAudioOnlyService = true,
            raopPort = 6000,
        )
        val restored = SerializableReceiver.from(receiver).toReceiver()
        assertEquals(receiver.sourceVersion, restored.sourceVersion)
        assertEquals(6000, restored.raopPort)
        val attempted = mutableListOf<DirectAudioRoute>()
        val failure = tryDirectAudioRoutes(restored.directAudioRoutes()) { route ->
            attempted += route
            if (route == DirectAudioRoute.AIRPLAY2) throw RtspException("Rejected SETUP", 400)
        }
        assertNull(failure)
        assertEquals(listOf(DirectAudioRoute.AIRPLAY2, DirectAudioRoute.RAOP), attempted)
    }

    @Test
    fun `failed identity verification ends the direct route without downgrading`() = runBlocking {
        val error = PairingException("Receiver identity changed")
        val routes = listOf(DirectAudioRoute.AIRPLAY2, DirectAudioRoute.RAOP)
        val attempted = mutableListOf<DirectAudioRoute>()
        val result = runCatching {
            tryDirectAudioRoutes(routes) { route ->
                attempted += route
                throw error
            }
        }
        assertSame(error, result.exceptionOrNull())
        assertEquals(listOf(DirectAudioRoute.AIRPLAY2), attempted)
    }

    @Test
    fun `a receiver approval timeout does not prompt again via another route`() = runBlocking {
        val timeout = AudioApprovalTimeoutException("SETUP", SocketTimeoutException())
        val attempted = mutableListOf<DirectAudioRoute>()

        val result = runCatching {
            tryDirectAudioRoutes(listOf(DirectAudioRoute.AIRPLAY2, DirectAudioRoute.RAOP)) { route ->
                attempted += route
                throw timeout
            }
        }

        assertSame(timeout, result.exceptionOrNull())
        assertEquals(listOf(DirectAudioRoute.AIRPLAY2), attempted)
    }
}
