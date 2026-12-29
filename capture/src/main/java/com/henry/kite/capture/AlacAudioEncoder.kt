package com.henry.kite.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.projection.MediaProjection
import android.util.Log
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.concurrent.thread
import android.media.AudioFormat as AndroidAudioFormat

/**
 * Captures playback audio and emits ALAC frames (ct=2, 352 samples per frame).
 *
 * The legacy AirPlay receivers this app targets validate each ELD frame against
 * the header Apple's encoder emits (first byte 0x8c-0x8e/0x80-0x82) and drop
 * frames produced by other encoders — Android's AAC encoder fails that check.
 * ALAC frames start with the channel-pair element (0x20), which every receiver
 * accepts, and the encoder here is pure software (see [AlacEncoder]), so no
 * device codec capability is involved.
 *
 * Audio comes from [AudioPlaybackCaptureConfiguration] — the same projection
 * grant as the screen capture. Reading is synchronous: ALAC encodes in tens of
 * microseconds per frame, well within the 8 ms a 352-sample frame allows.
 */
class AlacAudioEncoder(private val projection: MediaProjection, private val retainPcm: () -> Boolean = { false }) :
    AudioFrameSource {

    private val encoder = AlacEncoder()
    private var record: AudioRecord? = null

    @Volatile
    private var isCapturing = false

    override fun frames(): Flow<EncodedAudioFrame> = frames(null)

    @SuppressLint("MissingPermission") // Playback capture is authorised by the projection.
    fun frames(activity: PlaybackActivity?): Flow<EncodedAudioFrame> = callbackFlow {
        isCapturing = true

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .build()

        val audioFormat = AndroidAudioFormat.Builder()
            .setEncoding(AndroidAudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AndroidAudioFormat.CHANNEL_IN_STEREO)
            .build()

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AndroidAudioFormat.CHANNEL_IN_STEREO,
            AndroidAudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(MIN_BUFFER_FLOOR_BYTES)

        val audioRecord = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuffer * BUFFER_SLACK)
            .build()
        record = audioRecord
        audioRecord.startRecording()

        val reader = thread(name = "kite-alac-reader") {
            readFrames(audioRecord, activity)
        }

        awaitClose {
            isCapturing = false
            runCatching { audioRecord.stop() }
            runCatching { audioRecord.release() }
            record = null
            runCatching { reader.join(500) }
        }
    }

    private fun ProducerScope<EncodedAudioFrame>.readFrames(audioRecord: AudioRecord, activity: PlaybackActivity?) {
        val pcm = ByteArray(FRAME_SAMPLES * CHANNELS * 2)
        val frame = ByteArray(AlacEncoder.MAX_FRAME_BYTES)
        val timestamp = AudioTimestamp()
        var samplesSubmitted = 0L
        var bytesInFrame = 0
        try {
            while (isCapturing) {
                val read = audioRecord.read(pcm, bytesInFrame, pcm.size - bytesInFrame)
                check(read >= 0 || !isCapturing) { "AudioRecord read returned $read" }
                bytesInFrame += read.coerceAtLeast(0)
                if (bytesInFrame == pcm.size) {
                    val capturedAt = captureTime(audioRecord, timestamp, samplesSubmitted)
                    activity?.onPcm(pcm, pcm.size)
                    val encoded = encoder.encode(frame, pcm)
                    val timestampUs = samplesSubmitted * 1_000_000L / SAMPLE_RATE
                    val packet = EncodedAudioFrame(
                        frame.copyOf(encoded),
                        timestampUs,
                        false,
                        capturedAt,
                        samplesSubmitted,
                        pcm = if (retainPcm()) pcm.copyOf() else null,
                    )
                    if (trySend(packet).isClosed) break
                    samplesSubmitted += FRAME_SAMPLES
                    bytesInFrame = 0
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ALAC capture ended with an error", e)
            channel.close(e)
        } finally {
            channel.close()
        }
    }

    private fun captureTime(audioRecord: AudioRecord, timestamp: AudioTimestamp, firstSample: Long): Long {
        val readFinishedAt = System.nanoTime()
        val status = audioRecord.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC)
        return audioCaptureTime(
            firstSample = firstSample,
            samplesRead = FRAME_SAMPLES,
            sampleRate = SAMPLE_RATE,
            readFinishedAt = readFinishedAt,
            deviceFrame = timestamp.framePosition.takeIf { status == AudioRecord.SUCCESS },
            deviceTime = timestamp.nanoTime,
        )
    }

    override fun close() {
        isCapturing = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
    }

    private companion object {
        const val TAG = "AlacAudioEncoder"
        const val SAMPLE_RATE = 44_100
        const val CHANNELS = 2
        const val FRAME_SAMPLES = AlacEncoder.FRAME_SAMPLES
        const val MIN_BUFFER_FLOOR_BYTES = 4 * 1024
        const val BUFFER_SLACK = 4
    }
}
