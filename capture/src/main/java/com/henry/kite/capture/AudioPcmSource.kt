package com.henry.kite.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.io.Closeable
import android.media.AudioFormat as AndroidAudioFormat

/**
 * Emits raw playback-audio PCM chunks (little-endian 16-bit, stereo).
 *
 * The RAOP (classic AirPlay) path needs uncompressed L16 audio rather than the
 * AAC-ELD the mirroring path encodes, so this is [AudioEncoder]'s capture half
 * without the codec. Chunks come out at exactly [chunkBytes] so the packetiser
 * downstream never has to re-buffer.
 *
 * Same capture rules as [AudioEncoder]: rides on the MediaProjection grant,
 * only USAGE_MEDIA/GAME playback is capturable, and apps that forbid capture
 * stay silent — a silent stream is normal, not a failure.
 */
class AudioPcmSource(
    private val projection: MediaProjection,
    private val format: AudioFormat = AudioFormat(),
    private val chunkBytes: Int,
) : Closeable {

    private var record: AudioRecord? = null

    @Volatile
    private var isCapturing = false

    @SuppressLint("MissingPermission") // Playback capture is authorised by the projection.
    fun frames(activity: PlaybackActivity? = null, onPcm: PcmTap? = null): Flow<ByteArray> = callbackFlow {
        val audioRecord = createAudioRecord()
        record = audioRecord
        try {
            audioRecord.startRecording()
            isCapturing = true
            Log.i(
                TAG,
                "Capturing PCM ${format.sampleRate}Hz x${format.channelCount}, $chunkBytes-byte chunks",
            )
            val buffer = ByteArray(chunkBytes)
            var filled = 0
            while (isCapturing && isActive) {
                val read = audioRecord.read(buffer, filled, buffer.size - filled)
                check(read >= 0 || !isCapturing) { "AudioRecord read returned $read" }
                filled += read.coerceAtLeast(0)
                if (filled == buffer.size) {
                    activity?.onPcm(buffer, filled)
                    val duration = filled * 1_000_000_000L / (format.sampleRate * format.channelCount * 2)
                    onPcm?.invoke(buffer, filled, System.nanoTime() - duration)
                    if (trySend(buffer.copyOf()).isClosed) break
                    filled = 0
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "PCM capture ended with an error", e)
            channel.close(e)
        } finally {
            isCapturing = false
            runCatching { audioRecord.stop() }
            runCatching { audioRecord.release() }
            record = null
        }
        channel.close()
    }.flowOn(Dispatchers.IO)

    @SuppressLint("MissingPermission") // Playback capture is authorised by the projection.
    private fun createAudioRecord(): AudioRecord {
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()

        val channelMask = if (format.channelCount == 1) {
            AndroidAudioFormat.CHANNEL_IN_MONO
        } else {
            AndroidAudioFormat.CHANNEL_IN_STEREO
        }

        val audioFormat = AndroidAudioFormat.Builder()
            .setEncoding(AndroidAudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(format.sampleRate)
            .setChannelMask(channelMask)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            format.sampleRate,
            channelMask,
            AndroidAudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(MIN_BUFFER_FLOOR_BYTES)

        return AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuffer * BUFFER_SLACK)
            .build()
    }

    override fun close() {
        isCapturing = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
    }

    private companion object {
        const val TAG = "AudioPcmSource"
        const val MIN_BUFFER_FLOOR_BYTES = 4 * 1024
        const val BUFFER_SLACK = 4
    }
}
