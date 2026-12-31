package com.henry.kite.airplay.session

/** Metadata and capability snapshot supplied by the active Android player. */
data class AirPlayNowPlaying(
    val track: AirPlayTrack,
    val durationMs: Long,
    val positionMs: Long,
    val playbackRate: Double,
    val actions: Set<MediaAction>,
)

data class AirPlayTrack(
    val title: String,
    val artist: String,
    val album: String,
    /** Optional JPEG shared with the selected receiver. */
    val artwork: ByteArray?,
)

enum class MediaAction(internal val commandId: Int) {
    PLAY(0),
    PAUSE(1),
    TOGGLE(2),
    STOP(3),
    NEXT(4),
    PREVIOUS(5),
    SKIP_FORWARD(17),
    SKIP_BACK(18),
    SEEK(24),
}

data class AirPlayMediaCommand(val action: MediaAction, val positionMs: Long = 0)
