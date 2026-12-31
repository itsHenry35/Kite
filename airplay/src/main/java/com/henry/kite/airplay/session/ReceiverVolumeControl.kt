package com.henry.kite.airplay.session

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asBool
import com.henry.kite.airplay.plist.asDouble
import com.henry.kite.airplay.plist.asString
import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspRequest
import com.henry.kite.airplay.rtsp.RtspResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.truncate

class ReceiverVolumeControl internal constructor(
    private val uri: String,
    private val send: suspend (RtspRequest) -> RtspResponse,
) {
    internal constructor(client: RtspClient, uri: String, session: String? = null) : this(uri, { request ->
        val headers = session?.let { request.headers + ("Session" to it) } ?: request.headers
        client.sendWithReadTimeout(request.copy(headers = headers), READ_TIMEOUT_MS)
    })
    private val receiverLevel = MutableStateFlow<Double?>(null)
    val levels = receiverLevel.asStateFlow()
    val levelDb: Double? get() = receiverLevel.value

    internal fun updateFromReceiver(db: Double) {
        if (db in -30.0..0.0 || db == MUTED_VOLUME_DB) receiverLevel.value = db
    }

    internal fun observeInitialLevel(info: PlistValue.Dict?) {
        if (info?.get("isMuted").asBool() == true) {
            updateFromReceiver(MUTED_VOLUME_DB)
        } else {
            info?.get("initialVolume").asDouble()?.let(::updateFromReceiver)
        }
    }

    suspend fun setLevel(db: Double): Boolean {
        require(db.isFinite() && (db in -30.0..0.0 || db == MUTED_VOLUME_DB))
        val reply = send(ModernSetupRequests.modernVolume(uri, db))
        if (reply.isSuccess) receiverLevel.value = db
        return reply.isSuccess
    }

    internal suspend fun initialize(receiver: AirPlayReceiver, info: PlistValue.Dict?) {
        val initial = info?.get("initialVolume").asDouble()
            ?: if (receiver.features.supportsVolumeControl || sourceVersionAtLeast(receiver.sourceVersion, 120, 2, 0)) {
                getLevel()
            } else {
                null
            }
        val target = initialReceiverLevel(receiver, info, initial)
        initial?.let(::updateFromReceiver)
        observeInitialLevel(info)
        if (target.send) setLevel(target.db) else updateFromReceiver(target.db)
    }

    private suspend fun getLevel(): Double? {
        val request = RtspRequest(
            "GET_PARAMETER",
            uri,
            headers = mapOf("Content-Type" to "text/parameters"),
            body = "volume\r\n".encodeToByteArray(),
        )
        val response = send(request)
        return if (response.isSuccess) parseReceiverVolume(response.body.decodeToString()) else null
    }

    private companion object {
        const val READ_TIMEOUT_MS = 3_000
    }
}

internal class ReceiverInitialLevel(val db: Double, val send: Boolean)

/** doubletake applyInitialVolumeHeuristics: preserve valid levels and explicit mute. */
internal fun initialReceiverLevel(
    receiver: AirPlayReceiver,
    info: PlistValue.Dict?,
    initial: Double?,
): ReceiverInitialLevel {
    val family = receiverVolumeFamily(receiver, info)
    val muted = info?.get("isMuted").asBool() == true || initial == MUTED_VOLUME_DB
    return when {
        muted -> ReceiverInitialLevel(MUTED_VOLUME_DB, true)
        initial == null || !initial.isFinite() || initial > 0.0 -> ReceiverInitialLevel(DEFAULT_VOLUME_DB, true)
        family != VolumeFamily.PRESERVE && truncate(initial) <= -30.0 -> ReceiverInitialLevel(-27.0, true)
        family == VolumeFamily.GENERIC && truncate(initial) >= 0.0 -> ReceiverInitialLevel(DEFAULT_VOLUME_DB, true)
        else -> ReceiverInitialLevel(initial.coerceIn(-30.0, 0.0), family == VolumeFamily.GENERIC)
    }
}

private enum class VolumeFamily { PRESERVE, APPLE_PLAYER, GENERIC }

private fun receiverVolumeFamily(receiver: AirPlayReceiver, info: PlistValue.Dict?): VolumeFamily {
    val model = (info?.get("model").asString() ?: receiver.model).orEmpty().trim().lowercase()
    val apple = info?.get("manufacturer").asString().orEmpty().trim().startsWith("Apple", ignoreCase = true)
    return when {
        model.startsWith("appletv") || model.startsWith("airport") -> VolumeFamily.APPLE_PLAYER
        model.startsWith("audioaccessory") || apple || receiver.features.isThirdPartyTv -> VolumeFamily.PRESERVE
        else -> VolumeFamily.GENERIC
    }
}

internal fun parseReceiverVolume(text: String): Double? = text.lineSequence().mapNotNull { line ->
    val name = line.substringBefore(':').trim()
    if (name.equals("volume", ignoreCase = true)) {
        line.substringAfter(':', "").trim().toDoubleOrNull()?.takeIf(Double::isFinite)
    } else {
        null
    }
}.firstOrNull()

private const val DEFAULT_VOLUME_DB = -20.0
private const val MUTED_VOLUME_DB = -144.0
