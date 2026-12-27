package com.henry.kite.airplay.session

import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.rtsp.RtspRequest
import com.henry.kite.airplay.rtsp.RtspResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioSetupNegotiationTest {
    @Test
    fun `feature 59 selects streamConnections and a shape rejection retries once`() = runBlocking {
        val requests = mutableListOf<String>()
        val result = negotiateAudioSetup(
            features = FeatureFlags(1L shl 59),
            send = {
                requests.add(it.uri)
                reply(if (requests.size == 1) 400 else 200)
            },
        ) { RtspRequest("SETUP", it.name) }

        assertEquals(listOf("STREAM_CONNECTIONS", "CONTROL_PORT"), requests)
        assertEquals(200, result.statusCode)
    }

    @Test
    fun `authentication failure keeps the original response and layout`() = runBlocking {
        val requests = mutableListOf<String>()
        val result = negotiateAudioSetup(
            features = FeatureFlags.NONE,
            send = {
                requests.add(it.uri)
                reply(403)
            },
        ) { RtspRequest("SETUP", it.name) }

        assertEquals(listOf("CONTROL_PORT"), requests)
        assertEquals(403, result.statusCode)
    }

    private fun reply(status: Int) = RtspResponse(status, "", emptyMap(), ByteArray(0))
}
