package com.henry.kite.airplay.session

import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.ServerSocket

class AudioConnectionMonitorTest {
    @Test
    fun `rejecting feedback keeps the connection alive but closing the socket ends it`() = runBlocking {
        val address = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, address).use { listener ->
            listener.soTimeout = 3_000
            val receiver = async(Dispatchers.IO) {
                listener.accept().use { socket ->
                    socket.soTimeout = 3_000
                    val input = socket.getInputStream().bufferedReader()
                    assertEquals("POST /feedback RTSP/1.0", input.readRequestLine())
                    socket.getOutputStream().apply {
                        write("RTSP/1.0 501 Not Implemented\r\nContent-Length: 0\r\n\r\n".encodeToByteArray())
                        flush()
                    }
                    assertEquals("POST /feedback RTSP/1.0", input.readRequestLine())
                }
            }
            RtspClient(address, listener.localPort, "Kite test").apply { trace = {} }.use { client ->
                client.connect()
                val disconnected = withTimeout(5_000) { client.waitForAudioDisconnect(10) }
                assertTrue(disconnected.cause is RtspException)
            }
            receiver.await()
        }
    }

    private fun BufferedReader.readRequestLine(): String {
        val firstLine = checkNotNull(readLine())
        while (!readLine().isNullOrEmpty()) {
            // Skip request headers.
        }
        return firstLine
    }
}
