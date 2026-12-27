package com.henry.kite.airplay.session

import android.util.Log
import com.henry.kite.airplay.crypto.HkdfSha512
import com.henry.kite.airplay.crypto.Srp6aClient
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.FeatureFlags
import com.henry.kite.airplay.pairing.PairVerify
import com.henry.kite.airplay.pairing.PairingException
import com.henry.kite.airplay.pairing.PairingProtocol
import com.henry.kite.airplay.pairing.PairingTransport
import com.henry.kite.airplay.pairing.SessionKeys
import com.henry.kite.airplay.pairing.Tlv8
import com.henry.kite.airplay.pairing.TlvError
import com.henry.kite.airplay.pairing.TlvType
import com.henry.kite.airplay.plist.BinaryPlistReader
import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asArray
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asInt
import com.henry.kite.airplay.plist.asLong
import com.henry.kite.airplay.plist.asString
import com.henry.kite.airplay.plist.plistDict
import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspException
import com.henry.kite.airplay.rtsp.RtspRequest
import com.henry.kite.airplay.rtsp.RtspResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.net.DatagramSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.UUID
import kotlin.random.Random

/** Realtime non-screen AirPlay 2 audio, following doubletake OpenAirPlay2Audio. */
class AirPlay2Session(
    private val receiver: AirPlayReceiver,
    private val credentialStore: CredentialStore,
    private val clientName: String,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var active: Connection? = null
    private val clock = MirrorClock()
    private var senderIdentifier = UUID.randomUUID().toString()

    suspend fun connect(passwordProvider: suspend () -> String?): ModernAudioStream {
        var password = credentialStore.loadPassword(receiver.stableId)
        val resolvePassword: suspend () -> String = {
            password ?: passwordProvider()?.also { password = it } ?: throw PasswordRequiredException(receiver)
        }
        val stream = try {
            open(resolvePassword, tryPtp = true)
        } catch (e: PtpUnavailableException) {
            active?.close()
            active = null
            Log.i(TAG, "${e.message}; retrying direct audio with NTP")
            open(resolvePassword, tryPtp = false)
        }
        val established = checkNotNull(active)
        scope.launch {
            while (isActive && established.client.isConnected) {
                delay(2_000)
                runCatching { established.client.send(SetupRequests.feedback()) }
                    .onFailure { Log.d(TAG, "AirPlay 2 feedback failed", it) }
            }
        }
        stream.start()
        return stream
    }

    private suspend fun open(passwordProvider: suspend () -> String, tryPtp: Boolean): ModernAudioStream {
        val connection = Connection(RtspClient(receiver.address, receiver.port, clientName))
        active = connection
        val client = connection.client
        client.digestPasswordProvider = passwordProvider
        client.connect()
        val info = client.send(SetupRequests.info()).requireSuccess("GET /info").plist()
        val features = FeatureFlags(receiver.features.raw or (info["features"].asLong() ?: 0L))
        val keys = authenticate(client, info, features)
        client.enableEncryption(keys)
        client.sendIdentityHeaders = false

        val sourceVersion = info["sourceVersion"].asString() ?: receiver.sourceVersion
        if (tryPtp && preferredMirrorTiming(features, sourceVersion) == "PTP") {
            connection.ptp = tryBindPtp()
        }
        return try {
            openMedia(connection, keys)
        } catch (e: SocketTimeoutException) {
            if (connection.ptp == null) throw e
            throw PtpUnavailableException("Direct audio PTP setup timed out")
        }
    }

    private suspend fun authenticate(client: RtspClient, info: PlistValue.Dict, features: FeatureFlags): SessionKeys {
        val stored = credentialStore.load(receiver.stableId)
        checkReceiverIdentity(info)
        if (stored != null && stored.receiverPublicKey.isNotEmpty()) {
            if (stored.protocol == PairingProtocol.RAW) throw RtspException("Direct audio requires HAP credentials")
            senderIdentifier = stored.clientId
            return PairVerify(client, stored, PairingProtocol.HAP_LEGACY).verify()
        }
        val flags = info["statusFlags"].asLong() ?: 0L
        val supportsTransient = features.supportsSystemPairing || features.supportsCoreUtilsPairingAndEncryption
        val digestOnly = flags and (1L shl 7) != 0L && !features.supportsLegacyPairing
        val requiresPin = flags and (1L shl 9) != 0L && !digestOnly
        if (!supportsTransient || requiresPin) {
            throw RtspException("Direct audio requires an existing persistent pairing")
        }
        return pairTransient(client)
    }

    private fun checkReceiverIdentity(info: PlistValue.Dict) {
        val advertisedId = receiver.deviceId ?: return
        val reportedId = (info["deviceID"] ?: info["deviceid"]).asString() ?: return
        if (!advertisedId.replace(":", "").equals(reportedId.replace(":", ""), ignoreCase = true)) {
            throw PairingException("Direct audio receiver reported a different device ID")
        }
    }

    /** doubletake pairAudioTransient uses the verified M4 secret directly for HAP framing. */
    private suspend fun pairTransient(client: RtspClient): SessionKeys {
        val m1 = Tlv8.builder()
            .put(TlvType.METHOD, 0)
            .put(TlvType.STATE, 1)
            .put(TlvType.FLAGS, 0x10)
            .build()
        val m2 = exchangePairing(client, m1, expected = 2)
        val salt = m2[TlvType.SALT]?.takeIf { it.isNotEmpty() }
        val publicKey = m2[TlvType.PUBLIC_KEY]
        if (salt == null || publicKey == null || publicKey.size !in 1..384) {
            throw PairingException("Invalid direct audio pair-setup M2")
        }
        val srp = Srp6aClient()
        val m3 = Tlv8.builder()
            .put(TlvType.STATE, 3)
            .put(TlvType.PUBLIC_KEY, srp.generatePublicKey())
            .put(TlvType.PROOF, srp.computeProof(salt, publicKey, "3939"))
            .build()
        val m4 = exchangePairing(client, m3, expected = 4)
        val proof = m4[TlvType.PROOF]
        if (proof == null || !srp.verifyServerProof(proof)) throw PairingException("Invalid direct audio SRP proof")
        val secret = srp.sharedSecret
        return SessionKeys(
            sharedSecret = secret,
            writeKey = HkdfSha512.derive(secret, "Control-Salt", "Control-Write-Encryption-Key"),
            readKey = HkdfSha512.derive(secret, "Control-Salt", "Control-Read-Encryption-Key"),
        )
    }

    private suspend fun exchangePairing(client: RtspClient, request: Tlv8, expected: Int): Tlv8 {
        val response = Tlv8.decode(
            client.postTlv(
                PairingTransport.PAIR_SETUP,
                request.encode(),
                mapOf("X-Apple-HKP" to PairingTransport.HKP_TRANSIENT),
            ),
        )
        response.error?.let { throw directPairingRefusal(it) }
        if (response.state != expected) throw RtspException("Unexpected direct audio pairing state")
        return response
    }

    private fun tryBindPtp(): DirectPtpClock? = try {
        DirectPtpClock.bind(receiver.address).also { it.start() }
    } catch (e: SocketException) {
        Log.i(TAG, "Direct audio PTP ports unavailable; using NTP", e)
        null
    }

    private suspend fun openMedia(connection: Connection, keys: SessionKeys): ModernAudioStream {
        val client = connection.client
        val ptp = connection.ptp
        val address = checkNotNull(client.localAddress?.hostAddress)
        val id = Random.nextLong(1L shl 32) or 1L
        val uriHost = if (address.contains(':')) "[$address]" else address
        val uri = "rtsp://$uriHost:${client.localPort}/$id"
        val timing = DirectAudioTiming(id.toInt(), ptp)
        val ntp = if (ptp == null) TimingServer { timing.ntpAt(System.nanoTime()) }.also { it.start() } else null
        connection.ntp = ntp
        val sessionId = UUID.randomUUID().toString()
        val sender = ptp?.groupId ?: senderIdentifier
        val base = DirectAudioSetupRequests.session(
            uri,
            macLikeId(sender),
            sessionId,
            ntp?.port ?: 0,
            ptp?.peerInfo(address),
            clientName,
        )
        val baseResponse = connection.sendMedia(base)
        connection.uri = uri
        connection.session = baseResponse["Session"]
        ntp?.probeAdvertisedPort(receiver.address, baseResponse)
        val eventPort = baseResponse.plist()["eventPort"].asInt()?.takeIf { it in 1..65535 }
        if (eventPort != null) {
            connection.events = EventChannel.connect(receiver.address, eventPort, keys.sharedSecret, clock)
        }
        connection.sendMedia(RtspRequest("RECORD", uri))
        val stream = configureStream(connection, uri, id, timing)
        if (ptp != null) {
            val receiverAddress = checkNotNull(receiver.address.hostAddress)
            connection.sendMedia(DirectAudioSetupRequests.setPeers(uri, receiverAddress, address))
            if (!ptp.awaitPeer()) throw PtpUnavailableException("Direct audio PTP peer did not synchronize")
        }
        Log.i(TAG, "Direct audio ready with ${if (ptp == null) "NTP" else "PTP"}")
        return stream
    }

    private suspend fun configureStream(
        connection: Connection,
        uri: String,
        id: Long,
        timing: DirectAudioTiming,
    ): ModernAudioStream {
        val control = DatagramSocket().also { connection.control = it }
        val data = DatagramSocket().also { connection.data = it }
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        val response = connection.sendMedia(
            DirectAudioSetupRequests.stream(uri, id, key, control.localPort, data.localPort),
        )
        val descriptor = response.plist()["streams"].asArray()?.singleOrNull().asDict()
        if (descriptor?.get("type").asInt() != 96) throw RtspException("No realtime audio stream in SETUP response")
        val lead = ModernAudioStream.DIRECT_AUDIO_LEAD_SAMPLES
        val min = descriptor?.get("latencyMin").asInt() ?: 0
        val max = descriptor?.get("latencyMax").asInt() ?: 0
        if (min !in 0..lead || max < 0 || max in 1 until lead) {
            throw RtspException(
                "Receiver rejected direct audio lead",
            )
        }
        val ports = response.audioSetupPorts()
        return ModernAudioStream(
            receiver.address,
            ports.dataPort,
            ports.controlPort,
            data,
            control,
            key,
            clock,
            direct = timing,
        ).also { connection.stream = it }
    }

    override fun close() {
        scope.cancel()
        active?.close()
        active = null
    }

    private class Connection(val client: RtspClient) : Closeable {
        var uri: String? = null
        var session: String? = null
        var ptp: DirectPtpClock? = null
        var ntp: TimingServer? = null
        var events: EventChannel? = null
        var data: DatagramSocket? = null
        var control: DatagramSocket? = null
        var stream: ModernAudioStream? = null

        suspend fun sendMedia(request: RtspRequest): RtspResponse {
            val withSession = session?.let { request.copy(headers = request.headers + ("Session" to it)) } ?: request
            val response = client.sendWithReadTimeout(withSession, readTimeoutMs = 3_000)
            if (!response.isSuccess) {
                val message = "${request.method} (direct audio): ${response.statusCode} ${response.reason}"
                if (ptp != null && response.statusCode in listOf(400, 405, 415, 455, 461, 501, 551)) {
                    throw PtpUnavailableException(message)
                }
                // Pairing and Digest errors are raised separately by the control client.
                throw RtspException(message)
            }
            return response
        }

        override fun close() {
            stream?.close()
            data?.close()
            control?.close()
            ptp?.close()
            ntp?.close()
            events?.close()
            uri?.let {
                val headers = session?.let { value -> mapOf("Session" to value) }.orEmpty()
                runCatching { client.writeOnly(RtspRequest("TEARDOWN", it, headers)) }
            }
            client.close()
        }
    }

    private companion object {
        const val TAG = "AirPlay2Session"
    }
}

private fun RtspResponse.requireSuccess(operation: String): RtspResponse {
    if (!isSuccess) throw RtspException("$operation returned $statusCode $reason", statusCode)
    return this
}

private fun RtspResponse.plist(): PlistValue.Dict = runCatching { BinaryPlistReader.read(body).asDict() }.getOrNull()
    ?: throw RtspException("Expected a binary plist dictionary from the receiver")

private fun DirectPtpClock.peerInfo(address: String): PlistValue.Dict = plistDict {
    "ID" to groupId
    "DeviceType" to 0
    "ClockID" to clockId
    "Addresses" to PlistValue.Array(listOf(PlistValue.Str(address)))
    "SupportsClockPortMatchingOverride" to false
}

private fun macLikeId(id: String): String = id.replace("-", "").take(12).chunked(2).joinToString(":").uppercase()

private fun directPairingRefusal(error: TlvError): Exception = if (error == TlvError.UNAVAILABLE) {
    RtspException("Direct audio transient pairing unavailable")
} else {
    PairingException("Direct audio pairing refused: $error", error)
}
