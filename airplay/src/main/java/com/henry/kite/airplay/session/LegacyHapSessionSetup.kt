package com.henry.kite.airplay.session

import android.util.Log
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.pairing.PairingCredentials
import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.asArray
import com.henry.kite.airplay.plist.asBool
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asInt
import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspException
import com.henry.kite.airplay.rtsp.RtspResponse
import java.net.DatagramSocket
import java.security.SecureRandom
import java.util.UUID
import kotlin.random.Random

/**
 * SETUP sequence for encrypted HAP receivers that omit FairPlay and speak the
 * legacy media-first dialect (doubletake's Samsung/LG profile).
 *
 * Pair-verify supplies the media encryption key, so there is no `/fp-setup`.
 * The audio SETUP creates the session (session fields plus the type-96
 * descriptor), the video SETUP attaches the ChaCha video stream, and RECORD
 * starts the session. This is the FairPlay-free analogue of
 * [ModernSessionSetup]; macOS-class receivers still use that class because
 * they accept the control-first descriptor-only dialect.
 */
internal class LegacyHapSessionSetup(
    private val client: RtspClient,
    private val receiver: AirPlayReceiver,
    private val sessionUuid: String,
    private val clientName: String,
    private val clock: MirrorClock,
) {

    class SetupResult(
        val stream: MirrorStream?,
        val skipRecord: Boolean,
        val audioUri: String,
        val audio: ModernAudioStream,
        val eventChannel: EventChannel?,
    )

    // Sequential SETUP handshake; splitting it would scatter the socket and
    // stream ownership it threads through.
    @Suppress("LongMethod", "ThrowsCount")
    suspend fun setup(
        pairing: PairingCredentials,
        sharedSecret: ByteArray,
        timing: TimingServer,
        videoEnabled: Boolean = true,
    ): SetupResult {
        client.sendIdentityHeaders = false

        val hostAddress = receiver.address.hostAddress
        val port = receiver.port
        val senderId = senderDeviceId(pairing.identity().publicKey.toHex())
        val audioConnectionId = Random.nextLong(1, Long.MAX_VALUE)
        val audioUri = "rtsp://$hostAddress:$port/$audioConnectionId"
        val audioShk = ByteArray(32).also(SecureRandom()::nextBytes)
        val audioControl = DatagramSocket().apply { reuseAddress = true }
        val audioData = DatagramSocket()
        var eventChannel: EventChannel? = null

        try {
            // Doubletake starts with a control-first probe and switches to the
            // legacy media-first dialect on a 400-class rejection. Samsung/LG
            // implementations differ by firmware, so negotiate instead of
            // assuming the setup order from the feature mask.
            val controlResponse = client.send(
                ModernSetupRequests.modernSessionSetup(
                    deviceId = senderId,
                    sessionUuid = sessionUuid,
                    clientName = clientName,
                    timingPeerId = UUID.randomUUID().toString(),
                    localAddress = client.localAddress?.hostAddress ?: hostAddress,
                    timingProtocol = "NTP",
                    timingPort = timing.port,
                    uri = audioUri,
                ),
            )
            val audioResponse: RtspResponse
            var acceptedControl: RtspResponse? = null
            if (controlResponse.isSuccess) {
                Log.i(TAG, "Control SETUP accepted with NTP timing")
                acceptedControl = controlResponse
                timing.probeAdvertisedPort(receiver.address, controlResponse)
                audioResponse = client.send(
                    ModernSetupRequests.hapAudioSetup(
                        streamConnectionId = audioConnectionId,
                        shk = audioShk,
                        controlPort = audioControl.localPort,
                        uri = audioUri,
                    ),
                ).requireSuccess("SETUP (audio)")
            } else if (isSetupOrderRejected(controlResponse.statusCode)) {
                logRejection("SETUP (control)", controlResponse)
                Log.i(TAG, "Control-first SETUP rejected; trying legacy media-first SETUP")
                audioResponse = client.send(
                    SetupRequests.hapLegacyAudioSessionSetup(
                        deviceId = senderId,
                        sessionUuid = sessionUuid,
                        clientName = clientName,
                        timingPort = timing.port,
                        streamConnectionId = audioConnectionId,
                        controlPort = audioControl.localPort,
                        shk = audioShk,
                        uri = audioUri,
                    ),
                ).requireSuccess("SETUP (audio)")
            } else {
                controlResponse.requireSuccess("SETUP (control)")
                throw RtspException("Control SETUP failed without a fallback", controlResponse.statusCode)
            }

            timing.probeAdvertisedPort(receiver.address, audioResponse)
            val audioPorts = audioPorts(audioResponse)
            val eventPort = eventPort(acceptedControl) ?: eventPort(audioResponse) ?: 0
            if (eventPort > 0) {
                eventChannel = EventChannel.connect(receiver.address, eventPort, sharedSecret, clock)
            } else {
                Log.i(TAG, "Receiver published no eventPort; continuing without the event channel")
            }

            var stream: MirrorStream? = null
            if (videoEnabled) {
                val videoConnectionId = Random.nextLong(1, Long.MAX_VALUE)
                val videoUri = "rtsp://$hostAddress:$port/$videoConnectionId"
                val random = SecureRandom()
                val videoShk = ByteArray(16).also(random::nextBytes)
                val videoShiv = ByteArray(16).also(random::nextBytes)
                val streamResponse = client.send(
                    ModernSetupRequests.modernVideoSetup(
                        streamConnectionId = videoConnectionId,
                        shk = videoShk,
                        shiv = videoShiv,
                        uri = videoUri,
                    ),
                ).requireSuccess("SETUP (stream)")
                timing.probeAdvertisedPort(receiver.address, streamResponse)

                val dataPort = dataPort(streamResponse)
                    ?: throw RtspException("SETUP reply carried no dataPort; cannot open the video channel")
                Log.i(TAG, "Resolved dataPort = $dataPort")
                stream = MirrorStream(
                    address = receiver.address,
                    port = dataPort,
                    cipher = null,
                    chacha = ChaChaFrameCipher(sharedSecret, videoConnectionId),
                    timelineId = clock.ptpTimelineId(),
                    modern = true,
                    clock = clock,
                )
            }

            val skipRecord = parseSkipRecord(acceptedControl) || parseSkipRecord(audioResponse)
            if (!skipRecord) {
                client.send(ModernSetupRequests.modernRecord(audioUri, sessionUuid))
                    .requireSuccess("RECORD")
            }

            // Real senders set the receiver volume after RECORD; a refusal here
            // must not tear down an accepted media session.
            repeat(2) {
                runCatching { client.send(ModernSetupRequests.modernVolume(audioUri)) }
                    .onFailure { error -> Log.w(TAG, "SET_PARAMETER (volume) failed", error) }
            }

            val sender = ModernAudioStream(
                remoteAddress = receiver.address,
                remoteDataPort = audioPorts.dataPort,
                remoteControlPort = audioPorts.controlPort,
                dataSocket = audioData,
                controlSocket = audioControl,
                streamKey = audioShk,
                clock = clock,
                timelineId = 0L,
                timingProtocol = "NTP",
            )
            sender.start()
            client.sendIdentityHeaders = true
            Log.i(
                TAG,
                "FairPlay-free HAP session ready: audio=" +
                    "${audioPorts.dataPort}/${audioPorts.controlPort}",
            )
            return SetupResult(stream, skipRecord, audioUri, sender, eventChannel)
        } catch (error: Exception) {
            runCatching { eventChannel?.close() }
            runCatching { audioControl.close() }
            runCatching { audioData.close() }
            client.sendIdentityHeaders = true
            throw error
        }
    }

    private fun isSetupOrderRejected(statusCode: Int): Boolean =
        statusCode == 400 || statusCode == 405 || statusCode == 406 ||
            statusCode == 415 || statusCode == 455 || statusCode == 501

    private fun eventPort(response: RtspResponse?): Int? = response?.let {
        runCatching {
            BinaryPlistReader.read(it.body).asDict()?.get("eventPort")?.asInt()
        }.getOrNull()
    }

    private fun parseSkipRecord(response: RtspResponse?): Boolean = response?.let {
        runCatching {
            BinaryPlistReader.read(it.body).asDict()?.get("skipRecord")?.asBool()
        }.getOrNull()
    } ?: false

    private fun logRejection(what: String, response: RtspResponse) {
        Log.w(
            TAG,
            "$what rejected: ${response.statusCode} ${response.reason} " +
                "body=${response.body.decodeToString()} hex=${response.body.toHex()}",
        )
    }

    private fun dataPort(response: RtspResponse): Int? {
        val plist = runCatching { BinaryPlistReader.read(response.body) }.getOrNull() ?: return null
        val stream = plist.asDict()?.get("streams").asArray()?.firstOrNull().asDict() ?: return null
        return stream["dataPort"].asInt()
    }

    /** Ports from either the modern streamConnections or the legacy controlPort reply. */
    private fun audioPorts(response: RtspResponse): AudioPorts {
        val plist = runCatching { BinaryPlistReader.read(response.body) }.getOrNull()
        val stream = plist?.asDict()?.get("streams").asArray()?.firstOrNull().asDict()
        val connections = stream?.get("streamConnections").asDict()
        val rtp = connections?.get("streamConnectionTypeRTP").asDict()
        val rtcp = connections?.get("streamConnectionTypeRTCP").asDict()
        return AudioPorts(
            dataPort = rtp?.get("streamConnectionKeyPort")?.asInt()
                ?: stream?.get("dataPort").asInt()
                ?: throw RtspException("Audio SETUP reply carried no RTP dataPort"),
            controlPort = rtcp?.get("streamConnectionKeyPort")?.asInt()
                ?: stream?.get("controlPort").asInt()
                ?: throw RtspException("Audio SETUP reply carried no RTCP controlPort"),
        )
    }

    private class AudioPorts(val dataPort: Int, val controlPort: Int)

    private fun senderDeviceId(id: String): String {
        val hex = id.lowercase().replace("-", "").removePrefix("0x")
        if (hex.length < 12) return "02:00:00:00:00:01"
        val first = (hex.substring(0, 2).toInt(16) and 0xFC) or 0x02
        return (listOf("%02x".format(first)) + (1 until 6).map { hex.substring(it * 2, it * 2 + 2) })
            .joinToString(":")
    }

    private fun RtspResponse.requireSuccess(what: String): RtspResponse {
        if (!isSuccess) {
            logRejection(what, this)
            throw RtspException("$what failed: $statusCode $reason", statusCode)
        }
        return this
    }

    private companion object {
        const val TAG = "LegacyHapSessionSetup"
    }
}
