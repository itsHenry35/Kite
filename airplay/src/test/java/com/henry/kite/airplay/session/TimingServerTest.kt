package com.henry.kite.airplay.session

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class TimingServerTest {

    @Test
    fun `NTP timing reply has d3 type and echoes client transmit timestamp`() {
        val server = TimingServer()
        val client = DatagramSocket()
        try {
            server.start()
            val request = ByteArray(32)
            request[0] = 0x80.toByte()
            request[1] = 0xd2.toByte()
            val clientTransmit = byteArrayOf(
                0x11,
                0x22,
                0x33,
                0x44,
                0x55,
                0x66,
                0x77,
                0x08,
            )
            clientTransmit.copyInto(request, 24)

            client.send(
                DatagramPacket(
                    request,
                    request.size,
                    InetAddress.getByName("127.0.0.1"),
                    server.port,
                ),
            )

            val reply = ByteArray(128)
            val packet = DatagramPacket(reply, reply.size)
            client.soTimeout = 2_000
            client.receive(packet)

            assertEquals(32, packet.length)
            assertEquals(0x80, reply[0].toInt() and 0xFF)
            assertEquals(0xd3, reply[1].toInt() and 0xFF)
            assertArrayEquals(clientTransmit, reply.copyOfRange(8, 16))
        } finally {
            client.close()
            // android.util.Log is not mocked in JVM tests; close still closes
            // the socket before it logs, so ignore the logging failure.
            runCatching { server.close() }
        }
    }
}
