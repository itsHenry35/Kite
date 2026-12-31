package com.henry.kite.airplay.session

import com.henry.kite.airplay.rtsp.RtspClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** A receiver can reject the optional feedback request and still have a live RTSP session. */
internal suspend fun RtspClient.waitForAudioDisconnect(
    intervalMs: Long,
    session: String? = null,
): AudioReceiverDisconnectedException {
    val feedback = SetupRequests.feedback().let { request ->
        if (session == null) request else request.withHeader("Session", session)
    }
    try {
        while (isConnected) {
            delay(intervalMs)
            if (!isConnected || (send(feedback).statusCode == SESSION_NOT_FOUND && session != null)) break
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return AudioReceiverDisconnectedException(e)
    }
    return AudioReceiverDisconnectedException()
}

private const val SESSION_NOT_FOUND = 454
