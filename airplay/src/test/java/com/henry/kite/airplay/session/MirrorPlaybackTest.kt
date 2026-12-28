package com.henry.kite.airplay.session

import com.henry.kite.airplay.crypto.HkdfSha512
import com.henry.kite.airplay.pairing.SessionKeys
import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.BinaryPlistWriter
import com.henry.kite.airplay.plist.asArray
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asLong
import com.henry.kite.airplay.plist.plistDict
import com.henry.kite.airplay.rtsp.EncryptedStream
import com.henry.kite.airplay.rtsp.FrameReassemblingStream
import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspRequest
import com.henry.kite.airplay.rtsp.readLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

class MirrorPlaybackTest {
    private val address = InetAddress.getByName("127.0.0.1")
    private val key = ByteArray(32) { it.toByte() }
    private val reverseKey = key.reversedArray()
    private val streamId = 12L

    @Test
    fun `HEVC sender negotiates and sends a decodable wire frame over TCP`() {
        assertArrayEquals(HEVC_ACCESS_UNIT, receiveHevc())
    }

    @Test
    fun `an independent decoder renders the received HEVC frame`() {
        assumeTrue("ffmpeg is available", hasFfmpeg())
        val frame = decodeWithFfmpeg(
            receiveHevc(),
            "hevc",
            listOf("-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "gray"),
        )
        assertEquals(64 * 64, frame.size)
    }

    @Test
    fun `an independent decoder plays the received ALAC frame`() {
        assumeTrue("ffmpeg is available", hasFfmpeg())
        // FFmpeg, 352 stereo samples with constant level 1/8, ALAC in M4A.
        val fixture = checkNotNull(javaClass.getResourceAsStream("/alac-constant.b64")).use {
            Base64.getMimeDecoder().decode(it.readBytes())
        }
        val payloadOffset = 727
        val received = receiveAlac(fixture.copyOfRange(payloadOffset, fixture.size))
        assertEquals(148, received.size)
        received.copyInto(fixture, payloadOffset)
        val pcm = decodeWithFfmpeg(fixture, "mov", listOf("-f", "s16le", "-acodec", "pcm_s16le"))
        assertEquals(352 * 2 * 2, pcm.size)
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        repeat(352 * 2) { assertEquals(4096, samples.get().toInt()) }
    }

    private fun decodeWithFfmpeg(input: ByteArray, format: String, outputArgs: List<String>): ByteArray {
        val command = listOf("ffmpeg", "-v", "error", "-f", format, "-i", "pipe:0") + outputArgs + "pipe:1"
        val decoder = ProcessBuilder(command).redirectErrorStream(true).start()
        try {
            val output = FutureTask<ByteArray> { decoder.inputStream.use { it.readBytes() } }
            thread(isDaemon = true, name = "kite-test-decoder", block = output::run)
            decoder.outputStream.use { it.write(input) }
            assertTrue(decoder.waitFor(7, TimeUnit.SECONDS))
            assertEquals(0, decoder.exitValue())
            return output.get(2, TimeUnit.SECONDS)
        } finally {
            decoder.destroyForcibly()
        }
    }

    private fun receiveAlac(payload: ByteArray): ByteArray = DatagramSocket(0, address).use { media ->
        DatagramSocket(0, address).use { control ->
            media.soTimeout = 2_000
            val sender = ModernAudioStream(
                address,
                media.localPort,
                control.localPort,
                DatagramSocket(0, address),
                DatagramSocket(0, address),
                key,
                MirrorClock(),
                timingProtocol = "NTP",
            ).apply { trace = {} }
            try {
                sender.sendDataFrame(payload, System.nanoTime(), 0)
                decryptAudio(media.receiveBytes(), 12)
            } finally {
                sender.close()
            }
        }
    }

    @Test
    fun `RED receiver decrypts both blocks and receives the requested primary packet`() {
        DatagramSocket(0, address).use { media ->
            DatagramSocket(0, address).use { control ->
                receiveRed(media, control)
            }
        }
    }

    private fun receiveRed(media: DatagramSocket, control: DatagramSocket) {
        media.soTimeout = 2_000
        control.soTimeout = 2_000
        val audioControl = DatagramSocket(0, address)
        val sender = ModernAudioStream(
            address, media.localPort, control.localPort, DatagramSocket(0, address), audioControl,
            key, MirrorClock(), timingProtocol = "NTP", useRed = true,
        ).apply { trace = {} }
        try {
            sender.start()
            val older = byteArrayOf(1, 2, 3)
            val newer = byteArrayOf(4, 5, 6, 7)
            val now = System.nanoTime()
            sender.sendDataFrame(older, now, 0)
            sender.sendDataFrame(newer, now + 7_981_859L, 352)
            assertEquals(0x61, media.receiveBytes()[1].toInt())
            val red = media.receiveBytes()
            assertEquals(0x61, red[1].toInt())
            assertEquals(0xe0000000.toInt() or (352 shl 10) or older.size, ByteBuffer.wrap(red).getInt(12))
            assertEquals(0x60, red[16].toInt())
            assertArrayEquals(older + newer, decryptAudio(red, 17))
            val resend = byteArrayOf(0x80.toByte(), 0xd5.toByte(), 0, 9, 0, 1, 0, 1)
            control.send(DatagramPacket(resend, resend.size, address, audioControl.localPort))
            val reply = generateSequence { control.receiveBytes() }.first { it[1].toInt() and 0xff == 0xd6 }
            assertEquals(9, reply[3].toInt())
            assertEquals(0x60, reply[5].toInt())
            assertArrayEquals(older, decryptAudio(reply.copyOfRange(4, reply.size), 12))
        } finally {
            sender.close()
        }
    }

    private fun receiveHevc(): ByteArray = ServerSocket(0, 1, address).use { rtsp ->
        ServerSocket(0, 1, address).use { video ->
            rtsp.soTimeout = 2_000
            video.soTimeout = 2_000
            val receiver = FutureTask { receiveVideo(rtsp, video) }
            thread(isDaemon = true, name = "kite-test-receiver", block = receiver::run)
            runBlocking { sendVideo(rtsp.localPort) }
            receiver.get(4, TimeUnit.SECONDS)
        }
    }

    private suspend fun sendVideo(port: Int) {
        RtspClient(address, port, "Kite test").apply { trace = {} }.use { client ->
            client.connect()
            client.enableEncryption(SessionKeys(key, key, reverseKey))
            val setup = ModernSetupRequests.modernVideoSetup(streamId, ByteArray(16), ByteArray(16), "rtsp://test/1")
            val response = client.send(setup)
            assertTrue(response.isSuccess)
            val dataPort = BinaryPlistReader.read(response.body).asDict()?.get("dataPort").asLong()
            val stream = MirrorStream(
                address,
                checkNotNull(dataPort).toInt(),
                null,
                ChaChaFrameCipher(key, streamId),
                modern = true,
                clock = MirrorClock(),
            ).apply { trace = {} }
            stream.use {
                assertTrue(client.send(RtspRequest("RECORD", setup.uri)).isSuccess)
                stream.connect()
                stream.sendHevcConfig(HEVC_ACCESS_UNIT, 64, 64, 1_000)
                stream.sendVideoFrame(HEVC_PICTURE, 1_000, codecKeyFrame = true)
            }
        }
    }

    private fun receiveVideo(rtsp: ServerSocket, video: ServerSocket): ByteArray {
        rtsp.accept().use { peer ->
            peer.soTimeout = 2_000
            val control = EncryptedStream(
                peer.getInputStream(),
                peer.getOutputStream(),
                SessionKeys(key, reverseKey, key),
            )
            val input = DataInputStream(FrameReassemblingStream(control))
            val setup = input.receiveRequest("SETUP")
            val plist = BinaryPlistReader.read(setup).asDict()
            val stream = plist?.get("streams").asArray()?.single().asDict()
            assertEquals(110L, stream?.get("type").asLong())
            assertEquals(streamId, stream?.get("streamConnectionID").asLong())
            val body = BinaryPlistWriter.write(plistDict { "dataPort" to video.localPort })
            control.write(
                "RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Length: ${body.size}\r\n\r\n".encodeToByteArray() + body,
            )
            input.receiveRequest("RECORD")
            control.write("RTSP/1.0 200 OK\r\nCSeq: 2\r\nContent-Length: 0\r\n\r\n".encodeToByteArray())
            return video.accept().use { socket ->
                socket.soTimeout = 2_000
                val media = DataInputStream(socket.getInputStream())
                val config = media.mirrorPacket()
                assertEquals(0x1e, config.first[6].toInt())
                val picture = media.mirrorPacket()
                assertEquals(0x10, picture.first[5].toInt())
                val videoKey = HkdfSha512.derive(key, "DataStream-Salt$streamId", "DataStream-Output-Encryption-Key")
                val plaintext = decrypt(videoKey, ByteArray(12), picture.first, picture.second)
                receiverHevcConfig(config.second) + annexBPicture(plaintext)
            }
        }
    }

    private fun DataInputStream.receiveRequest(method: String): ByteArray {
        assertTrue(checkNotNull((this as java.io.InputStream).readLine()).startsWith("$method "))
        var bytes = 0
        while (true) {
            val line = checkNotNull((this as java.io.InputStream).readLine())
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) bytes = line.substringAfter(':').trim().toInt()
        }
        return ByteArray(bytes).also(::readFully)
    }

    private fun DataInputStream.mirrorPacket(): Pair<ByteArray, ByteArray> {
        val header = ByteArray(128).also(::readFully)
        val size = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
        require(size in 1..4096)
        return header to ByteArray(size).also(::readFully)
    }

    private fun receiverHevcConfig(payload: ByteArray): ByteArray {
        assertEquals("hvc1", payload.decodeToString(4, 8))
        assertEquals("hvcC", payload.decodeToString(90, 94))
        val input = ByteBuffer.wrap(payload)
        assertEquals(64, input.getShort(32).toInt())
        val parameterSets = ByteArrayOutputStream()
        input.position(116)
        repeat(input.get().toInt()) {
            input.get()
            repeat(input.short.toInt()) {
                parameterSets.write(START_CODE)
                parameterSets.write(ByteArray(input.short.toInt()).also(input::get))
            }
        }
        return parameterSets.toByteArray()
    }

    private fun annexBPicture(payload: ByteArray): ByteArray {
        val input = ByteBuffer.wrap(payload)
        val picture = ByteArray(input.int).also(input::get)
        return byteArrayOf(0, 0, 1) + picture
    }

    private fun DatagramSocket.receiveBytes(): ByteArray {
        val packet = DatagramPacket(ByteArray(4096), 4096)
        try {
            receive(packet)
        } catch (e: SocketException) {
            throw AssertionError("Test receiver socket closed early", e)
        }
        return packet.data.copyOf(packet.length)
    }

    private fun decryptAudio(packet: ByteArray, payloadOffset: Int): ByteArray {
        val nonce = ByteArray(4) + packet.takeLast(8).toByteArray()
        return decrypt(key, nonce, packet.copyOfRange(4, 12), packet.copyOfRange(payloadOffset, packet.size - 8))
    }

    private fun decrypt(secret: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray =
        Cipher.getInstance("ChaCha20-Poly1305").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "ChaCha20"), IvParameterSpec(nonce))
            updateAAD(aad)
            doFinal(sealed)
        }

    private fun hasFfmpeg(): Boolean = runCatching {
        val process = ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start()
        try {
            process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() == 0
        } finally {
            process.destroyForcibly()
        }
    }.getOrDefault(false)

    private companion object {
        val START_CODE = byteArrayOf(0, 0, 0, 1)

        // FFmpeg libx265, one synthetic black 64x64 frame with encoder metadata omitted.
        val HEVC_PICTURE = "0000012801af0860f929e3ffecb5958ba0".hex()
        val HEVC_ACCESS_UNIT = (
            "0000000140010c01ffff01600000030090000003000003001e959809" +
                "0000000142010101600000030090000003000003001ea020810596566924caf0168080000003008000000f04" +
                "000000014401c172b42240"
            ).hex() + HEVC_PICTURE

        fun String.hex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
