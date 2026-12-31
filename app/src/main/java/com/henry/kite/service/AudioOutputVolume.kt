package com.henry.kite.service

internal val AUDIO_OUTPUT_VOLUME_RANGE = -30f..0f
internal const val MUTED_OUTPUT_VOLUME = -144f
internal const val DEFAULT_OUTPUT_VOLUME = -20f

/** Like XiangTou's default linking, scale each slider's position relative to the highest one. */
internal fun adjustOutputVolumes(reference: Map<String, Float>, master: Float): Map<String, Float> {
    val peak = reference.values.maxOrNull() ?: return emptyMap()
    val floor = AUDIO_OUTPUT_VOLUME_RANGE.start
    val target = master.coerceIn(AUDIO_OUTPUT_VOLUME_RANGE) - floor
    return reference.mapValues { (_, db) ->
        val ratio = if (peak > floor) (db - floor) / (peak - floor) else 1f
        floor + target * ratio
    }
}
