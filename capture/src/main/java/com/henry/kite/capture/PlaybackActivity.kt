package com.henry.kite.capture

import android.os.SystemClock
import kotlin.math.abs

/** Tracks audible playback capture for the optional phone mute. */
class PlaybackActivity {

    @Volatile
    var lastAudibleAtMs: Long = 0L
        private set

    internal fun onPcm(buffer: ByteArray, length: Int) {
        for (offset in 0 until length - 1 step 2) {
            val sample = (buffer[offset].toInt() and 0xFF) or (buffer[offset + 1].toInt() shl 8)
            if (abs(sample) >= AUDIBLE_PEAK) {
                lastAudibleAtMs = SystemClock.elapsedRealtime()
                return
            }
        }
    }

    private companion object {
        const val AUDIBLE_PEAK = 32
    }
}
