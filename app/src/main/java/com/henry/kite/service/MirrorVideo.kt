package com.henry.kite.service

import com.henry.kite.airplay.session.MirrorStream
import com.henry.kite.airplay.session.NaluRepacker
import com.henry.kite.airplay.session.ReceiverVideoCapabilities
import com.henry.kite.airplay.session.VideoCanvas
import com.henry.kite.capture.ScreenEncoder
import com.henry.kite.capture.VideoFormat
import com.henry.kite.capture.supportsHevcScreen
import kotlinx.coroutines.flow.buffer

internal suspend fun pumpMirrorVideo(
    encoder: ScreenEncoder,
    stream: MirrorStream,
    format: VideoFormat,
    automaticRate: Boolean,
) {
    val rate = if (automaticRate) VideoSendRate(format.bitRate, format.frameRate) else null
    var configured = false
    encoder.frames().buffer(VIDEO_FRAME_BUFFER).collect { frame ->
        if (frame.isCodecConfig) {
            if (encoder.hevc) {
                stream.sendHevcConfig(frame.data, frame.width, frame.height, frame.presentationTimeUs)
            } else {
                val sets = checkNotNull(NaluRepacker.parseParameterSets(frame.data)) { "Missing AVC SPS/PPS" }
                stream.sendCodecConfig(sets, frame.width, frame.height, frame.presentationTimeUs)
            }
            configured = true
        } else if (configured) {
            val start = System.nanoTime()
            stream.sendVideoFrame(frame.data, frame.presentationTimeUs, frame.isKeyFrame)
            val frameAge = start - frame.presentationTimeUs * 1_000L
            val captureDelay = if (frameAge in 125_000_000L..2_000_000_000L) frameAge - 125_000_000L else 0L
            val delay = maxOf(System.nanoTime() - start, captureDelay)
            rate?.afterWrite(delay)?.let { encoder.adapt(it, rate.framesPerSecond) }
        }
    }
}

private const val VIDEO_FRAME_BUFFER = 8

internal class MirrorVideoCapture(val format: VideoFormat, val hevc: Boolean)

internal fun selectMirrorVideo(
    requested: VideoFormat,
    receiver: ReceiverVideoCapabilities,
    bitRateOverride: Int?,
    ignoreReceiverResolutionLimit: Boolean = false,
): MirrorVideoCapture {
    if (ignoreReceiverResolutionLimit) {
        val requestedSize = VideoCanvas(requested.width, requested.height)
        val avcSize = receiver.avc?.fit(requested.width, requested.height) ?: requestedSize
        val useHevc = receiver.hevc != null && avcSize != requestedSize && supportsHevcScreen(requested)
        return MirrorVideoCapture(requested, hevc = useHevc)
    }

    fun fit(canvas: VideoCanvas?): VideoFormat {
        val size = canvas?.fit(requested.width, requested.height) ?: return requested
        return VideoFormat.forDisplay(
            size.width,
            size.height,
            frameRate = requested.frameRate,
            bitRate = bitRateOverride,
            maxLongEdge = VideoFormat.LONG_EDGE_UNLIMITED,
        )
    }
    val avc = fit(receiver.avc)
    val hevc = receiver.hevc?.let(::fit)
    val higherResolution = hevc?.let { it.width > avc.width || it.height > avc.height } ?: false
    return if (hevc != null && higherResolution && supportsHevcScreen(hevc)) {
        MirrorVideoCapture(hevc, hevc = true)
    } else {
        MirrorVideoCapture(avc, hevc = false)
    }
}
