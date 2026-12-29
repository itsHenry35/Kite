package com.henry.kite.capture

/** Frame the original PCM for supplemental outputs without changing the primary encoder. */
class AlacPcmFramer {
    private val encoder = AlacEncoder()
    private val pcm = ByteArray(AlacEncoder.FRAME_SAMPLES * BYTES_PER_SAMPLE)
    private val encoded = ByteArray(AlacEncoder.MAX_FRAME_BYTES)
    private var filled = 0
    private var firstSampleNanos = 0L
    private var position = 0L

    fun append(buffer: ByteArray, length: Int, capturedAtNanos: Long, emit: (EncodedAudioFrame) -> Unit) {
        require(length in 0..buffer.size && length % BYTES_PER_SAMPLE == 0)
        var offset = 0
        while (offset < length) {
            if (filled == 0) {
                firstSampleNanos = capturedAtNanos +
                    offset / BYTES_PER_SAMPLE * 1_000_000_000L / AudioFormat.SAMPLE_RATE
            }
            val count = minOf(length - offset, pcm.size - filled)
            buffer.copyInto(pcm, filled, offset, offset + count)
            filled += count
            offset += count
            if (filled == pcm.size) {
                val size = encoder.encode(encoded, pcm)
                emit(
                    EncodedAudioFrame(
                        data = encoded.copyOf(size),
                        presentationTimeUs = firstSampleNanos / 1_000L,
                        isCodecConfig = false,
                        capturedAtNanos = firstSampleNanos,
                        samplePosition = position,
                        pcm = pcm.copyOf(),
                    ),
                )
                position += AlacEncoder.FRAME_SAMPLES
                filled = 0
            }
        }
    }

    fun discardPartialFrame() {
        filled = 0
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 4 // Two interleaved 16-bit channels.
    }
}
