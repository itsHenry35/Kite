package com.henry.kite.service

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log

/**
 * Mutes the phone's media output once playback capture is actually delivering
 * audio, so the receiver becomes the only audible output.
 *
 * Android's playback capture takes a copy of another app's audio; it does not
 * stop that audio from playing on the phone. Muting STREAM_MUSIC is the only
 * public way to silence the local output, but on some devices that also
 * silences REMOTE_SUBMIX. The first two seconds after muting therefore act as
 * a probe: if capture stops showing audible PCM, the mute is reverted and the
 * phone stays audible for the rest of the session.
 */
internal class PhoneAudioMute(context: Context) {

    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)

    private var savedVolume = -1
    private var savedMuted = false
    private var mutedAtMs = 0L
    private var active = false
    private var verified = false
    private var disabled = false

    /** Called periodically with the source's last non-silent PCM timestamp. */
    fun onAudioActivity(lastAudibleAtMs: Long) {
        val manager = audioManager ?: return
        if (disabled) return
        val now = SystemClock.elapsedRealtime()

        if (!active) {
            if (lastAudibleAtMs > 0 && now - lastAudibleAtMs <= AUDIO_FRESH_MS) {
                muteNow(manager, now)
            }
        } else if (!verified) {
            verifyMute(now, lastAudibleAtMs)
        }
    }

    private fun muteNow(manager: AudioManager, now: Long) {
        savedVolume = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        savedMuted = manager.isStreamMute(AudioManager.STREAM_MUSIC)
        val muted = runCatching {
            manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        }.isSuccess
        if (!muted) {
            disabled = true
            return
        }
        mutedAtMs = now
        active = true
        verified = false
        Log.i(TAG, "Muting phone media during cast (saved=$savedVolume, wasMuted=$savedMuted)")
    }

    private fun verifyMute(now: Long, lastAudibleAtMs: Long) {
        if (lastAudibleAtMs > mutedAtMs) {
            verified = true
            Log.i(TAG, "Playback capture remains audible after muting phone")
        } else if (now - mutedAtMs > VERIFY_WINDOW_MS) {
            Log.w(TAG, "Muting phone also silenced capture; restoring local audio")
            restore()
            disabled = true
        }
    }

    fun restore() {
        val manager = audioManager ?: return
        if (!active) return
        active = false
        runCatching {
            manager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (savedMuted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                0,
            )
            if (!savedMuted && savedVolume >= 0) {
                manager.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
            }
        }.onFailure { Log.w(TAG, "Failed to restore phone media volume", it) }
        Log.i(TAG, "Restored phone media volume")
    }

    private companion object {
        const val TAG = "PhoneAudioMute"

        /** The source may pause briefly; still consider it playing for this long. */
        const val AUDIO_FRESH_MS = 750L

        /** How long capture has to keep receiving audio after the mute. */
        const val VERIFY_WINDOW_MS = 2_000L
    }
}
