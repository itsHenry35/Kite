package com.henry.kite.airplay.session

import android.util.Log
import com.henry.kite.airplay.rtsp.RtspClient
import com.henry.kite.airplay.rtsp.RtspRequest
import kotlinx.coroutines.CancellationException

/** The session owns RTSP; metadata is optional and must never end an audio stream. */
class ReceiverNowPlaying internal constructor(
    private val client: RtspClient,
    private val uri: String,
    private val session: String? = null,
    private val mediaRemote: Boolean = false,
    private val rtpInfo: () -> String? = { null },
) {
    private var previous: AirPlayNowPlaying? = null
    private var previousArtwork = false
    private var remoteRegistered = false

    suspend fun publish(state: AirPlayNowPlaying?, shareArtwork: Boolean) {
        val old = previous
        if (state == old && (state == null || shareArtwork == previousArtwork)) return
        val replace = state?.track != old?.track || previousArtwork != shareArtwork
        try {
            if (mediaRemote) publishMediaRemote(state, old, replace, shareArtwork)
            if (replace) publishDmap(state, old, shareArtwork)
            if (!mediaRemote && state != null) publishRaopProgress(state)
            previous = state
            previousArtwork = shareArtwork
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Now Playing update did not reach receiver", e)
        }
    }

    private suspend fun publishDmap(state: AirPlayNowPlaying?, old: AirPlayNowPlaying?, artwork: Boolean) {
        sendParameter("application/x-dmap-tagged", MediaRemoteRequests.dmap(state))
        if (state?.track?.artwork != null || old?.track?.artwork != null) {
            val image = state?.track?.artwork?.takeIf { artwork }
            sendParameter(if (image == null) "image/none" else "image/jpeg", image ?: byteArrayOf())
        }
    }

    private suspend fun publishRaopProgress(state: AirPlayNowPlaying) {
        val current = rtpInfo()?.substringAfter("rtptime=")?.toLongOrNull() ?: return
        val start = current - state.positionMs * 441 / 10
        val end = start + state.durationMs * 441 / 10
        val progress = "progress: ${start and RTP_MASK}/$current/${end and RTP_MASK}\r\n"
        sendParameter("text/parameters", progress.encodeToByteArray())
    }

    private suspend fun publishMediaRemote(
        state: AirPlayNowPlaying?,
        old: AirPlayNowPlaying?,
        replace: Boolean,
        artwork: Boolean,
    ) {
        val actions = state?.actions.orEmpty()
        if (!remoteRegistered && state != null) {
            send(MediaRemoteRequests.device(client.sessionId))
            remoteRegistered = send(MediaRemoteRequests.client())
        }
        send(MediaRemoteRequests.info(state, replace, artwork))
        if (actions != old?.actions.orEmpty()) send(MediaRemoteRequests.supported(actions))
        if (old?.playbackRate != state?.playbackRate) send(MediaRemoteRequests.state(state?.playbackRate))
    }

    private suspend fun sendParameter(type: String, body: ByteArray) {
        val headers = buildMap {
            put("Content-Type", type)
            rtpInfo()?.let { put("RTP-Info", it) }
        }
        send(RtspRequest("SET_PARAMETER", uri, headers, body))
    }

    private suspend fun send(request: RtspRequest): Boolean {
        val identified = session?.let { request.withHeader("Session", it) } ?: request
        val response = client.send(identified)
        if (!response.isSuccess) Log.d(TAG, "${request.method} ${request.uri} returned ${response.statusCode}")
        return response.isSuccess
    }

    private companion object {
        const val TAG = "ReceiverNowPlaying"
        const val RTP_MASK = 0xFFFFFFFFL
    }
}
