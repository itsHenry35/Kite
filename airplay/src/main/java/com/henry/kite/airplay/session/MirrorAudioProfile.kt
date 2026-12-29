package com.henry.kite.airplay.session

import com.henry.kite.airplay.plist.PlistValue
import com.henry.kite.airplay.plist.asDict
import com.henry.kite.airplay.plist.asLong

/** doubletake AudioCodec.Info, matching the sender encoder and RTP sample step. */
enum class MirrorAudioCodec(val compressionType: Int, val samplesPerFrame: Int, val formatMask: Long) {
    ALAC(2, 352, 1L shl 18),
    AAC_ELD(8, 480, 1L shl 24),
}

/** Android keeps ALAC where both codecs work, and uses ELD for ELD-only endpoints. */
internal fun mirrorAudioCodec(info: PlistValue.Dict?, hasAacEld: () -> Boolean): MirrorAudioCodec {
    val mask = info?.get("supportedFormats").asDict()?.get("screenStream").asLong() ?: 0L
    return if (mask and MirrorAudioCodec.ALAC.formatMask == 0L &&
        mask and MirrorAudioCodec.AAC_ELD.formatMask != 0L && hasAacEld()
    ) {
        MirrorAudioCodec.AAC_ELD
    } else {
        MirrorAudioCodec.ALAC
    }
}

/** doubletake screenLatenciesForHint, retaining the normal profile for unknown routes. */
internal enum class MirrorPlayout(val audioMs: Int, val videoMs: Int) {
    NORMAL(85, 75),
    WIFI(170, 100),
    GROUPED_AUDIO(MULTIROOM_PLAYOUT_MS, NORMAL.videoMs),
    ;

    val audioSamples: Int get() = audioMs * 44_100 / 1_000
}

/** Realtime AirPlay 2's two-second lead, also applied to supplementary audio outputs. */
const val MULTIROOM_PLAYOUT_MS = 2_000
