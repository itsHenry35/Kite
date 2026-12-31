package com.henry.kite.service

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.rtsp.RtspException
import java.io.IOException

internal enum class DirectAudioRoute { AIRPLAY2, RAOP }

/** An AirPlay 2 speaker can advertise an AirPlay service without any screen mirroring capability. */
internal val AirPlayReceiver.castsAudioOnly: Boolean
    get() = !supportsMirroring && directAudioRoutes().isNotEmpty()

internal fun AirPlayReceiver.directAudioRoutes(): List<DirectAudioRoute> = buildList {
    // doubletake SupportsAirPlay2Audio, plus Kite's existing audio-only speaker profiles.
    val hasAirPlay2Endpoint = features.supportsUnifiedMediaControl &&
        (features.supportsHomeKitPairingAndAccessControl || features.supportsCoreUtilsPairingAndEncryption)
    val existingSpeakerRoute = isAudioOnly && (features.supportsBufferedAudio || features.supportsPtp)
    if (hasAirPlay2Endpoint || existingSpeakerRoute) add(DirectAudioRoute.AIRPLAY2)
    if (hasAudioOnlyService || isAudioOnly) add(DirectAudioRoute.RAOP)
}

/** Returns the last setup failure once every advertised route has been tried. */
internal suspend fun tryDirectAudioRoutes(
    routes: List<DirectAudioRoute>,
    run: suspend (DirectAudioRoute) -> Unit,
): Exception? {
    var failure: Exception = RtspException("No compatible direct audio endpoint")
    for (route in routes) {
        try {
            run(route)
            return null
        } catch (e: Exception) {
            if (!e.isRetryableAudioSetup()) throw e
            if (failure !== e) e.addSuppressed(failure)
            failure = e
        }
    }
    return failure
}

private fun Exception.isRetryableAudioSetup(): Boolean = when (this) {
    is RtspException -> statusCode != 401 && statusCode != 403
    is IOException -> true
    else -> false
}
