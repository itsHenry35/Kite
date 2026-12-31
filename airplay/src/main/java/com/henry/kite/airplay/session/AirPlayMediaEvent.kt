package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asDouble
import com.henry.kite.airplay.plist.asString
import kotlin.math.roundToLong

internal sealed interface AirPlayMediaEvent {
    data class Command(val command: AirPlayMediaCommand) : AirPlayMediaEvent
    data class Volume(val db: Double) : AirPlayMediaEvent
}

/** Known playback controls and volume notifications observed in XiangTou's AirPlaySession. */
internal fun airPlayMediaEvent(
    method: String,
    path: String,
    body: String,
    plist: PlistValue.Dict?,
): AirPlayMediaEvent? {
    if (plist == null) {
        return if (method == "SET_PARAMETER") parseReceiverVolume(body)?.let(::volumeEvent) else null
    }
    val type = plist["type"].asString()
    return mediaRemoteVolume(plist) ?: when {
        method == "SET_PARAMETER" || type?.contains("volume", ignoreCase = true) == true ->
            (numberAt(plist, "volume") ?: numberAt(plist, "mrVolume"))?.let(::volumeEvent)

        method == "POST" && path.substringBefore('?') == "/command" && type == "sendMediaRemoteCommand" ->
            parseMediaCommand(plist)?.let { AirPlayMediaEvent.Command(it) }

        else -> null
    }
}

private fun parseMediaCommand(plist: PlistValue.Dict): AirPlayMediaCommand? = when (plist["value"].asString()) {
    "play" -> AirPlayMediaCommand(MediaAction.PLAY)
    "paus" -> AirPlayMediaCommand(MediaAction.PAUSE)
    "plps" -> AirPlayMediaCommand(MediaAction.TOGGLE)
    "stop" -> AirPlayMediaCommand(MediaAction.STOP)
    "nitm" -> AirPlayMediaCommand(MediaAction.NEXT)
    "pitm" -> AirPlayMediaCommand(MediaAction.PREVIOUS)
    "spos" -> timedCommand(MediaAction.SEEK, plist, "kMRMediaRemoteOptionPlaybackPosition")
    "skpf" -> timedCommand(MediaAction.SKIP_FORWARD, plist, "kMRMediaRemoteOptionSkipInterval")
    "skpb" -> timedCommand(MediaAction.SKIP_BACK, plist, "kMRMediaRemoteOptionSkipInterval")
    else -> null
}

private fun volumeEvent(value: Double): AirPlayMediaEvent.Volume? = when {
    value == -144.0 || value in -30.0..0.0 -> AirPlayMediaEvent.Volume(value)
    value > 0.0 && value <= 1.0 -> AirPlayMediaEvent.Volume(-30.0 + 30.0 * value)
    else -> null
}

private fun timedCommand(action: MediaAction, dict: PlistValue.Dict, key: String): AirPlayMediaCommand? {
    val seconds = numberAt(dict, key) ?: return null
    return seconds.takeIf { it in 0.0..10_000_000.0 }?.let { AirPlayMediaCommand(action, (it * 1_000).roundToLong()) }
}

private fun numberAt(value: PlistValue, key: String, depth: Int = 0): Double? {
    if (depth > 6) return null
    return when (value) {
        is PlistValue.Dict -> value[key].asDouble()
            ?: value.entries.values.firstNotNullOfOrNull { numberAt(it, key, depth + 1) }

        is PlistValue.Array -> value.items.firstNotNullOfOrNull { numberAt(it, key, depth + 1) }

        else -> null
    }
}
