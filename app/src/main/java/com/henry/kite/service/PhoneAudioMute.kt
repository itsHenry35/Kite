package com.henry.kite.service

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import com.henry.kite.KiteApplication
import com.henry.kite.capture.PlaybackActivity
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

internal suspend fun Context.withPhoneMute(pump: suspend (PlaybackActivity?) -> Unit) {
    val mutePhone = try {
        (applicationContext as KiteApplication).settingsRepository.current().mutePhoneAudio
    } catch (e: IOException) {
        Log.w("PhoneAudioMute", "Could not read phone mute setting", e)
        false
    }

    val manager = if (mutePhone) getSystemService(AudioManager::class.java) else null
    if (manager == null) {
        pump(null)
    } else {
        coroutineScope {
            val activity = PlaybackActivity()
            val monitor = launch { PhoneAudioMute.monitor(manager, activity) }
            try {
                pump(activity)
            } finally {
                monitor.cancel()
            }
        }
    }
}

/** Mutes local media from the first audible capture until the audio pump ends. */
internal object PhoneAudioMute {

    // A new pump must wait for an earlier pump to restore the shared media stream.
    private val mediaMute = Mutex()

    suspend fun monitor(manager: AudioManager, activity: PlaybackActivity) {
        if (manager.isVolumeFixed) return
        while (!activity.isAudibleNow()) {
            delay(POLL_MS)
        }

        mediaMute.withLock {
            if (manager.isStreamMute(AudioManager.STREAM_MUSIC) || !activity.isAudibleNow()) return@withLock
            try {
                manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not mute phone media", e)
                return@withLock
            }

            try {
                awaitCancellation()
            } finally {
                // ADJUST_MUTE preserves the volume index. Leave volume adjustments
                // made during the cast in place.
                runCatching {
                    if (manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                        manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    }
                }.onFailure { Log.w(TAG, "Could not unmute phone media", it) }
            }
        }
    }

    private fun PlaybackActivity.isAudibleNow(): Boolean {
        val lastAudible = lastAudibleAtMs
        return lastAudible > 0 && SystemClock.elapsedRealtime() - lastAudible <= AUDIO_FRESH_MS
    }

    private const val TAG = "PhoneAudioMute"
    private const val POLL_MS = 250L
    private const val AUDIO_FRESH_MS = 750L
}
