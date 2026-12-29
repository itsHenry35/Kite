package com.henry.kite.service

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Shared handle between the UI and [MirrorService].
 *
 * The session outlives any one Activity, so state lives here rather than in a
 * ViewModel. One projection owns the picture session and any audio destinations.
 */
object MirrorController {

    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()
    private val multiroomState = MutableStateFlow<MultiroomAudio?>(null)
    internal val multiroom = multiroomState.asStateFlow()
    private val _receiverVolume = MutableStateFlow<Float?>(null)
    val receiverVolume: StateFlow<Float?> = _receiverVolume.asStateFlow()
    internal var onReceiverVolume: ((Float) -> Unit)? = null

    internal fun publishReceiverVolume(db: Float?) {
        _receiverVolume.value = db
    }

    fun setReceiverVolume(db: Float) {
        onReceiverVolume?.invoke(db)
    }

    private val _pinRequest = MutableStateFlow<AirPlayReceiver?>(null)
    val pinRequest = _pinRequest.asStateFlow()
    private val _passwordRequest = MutableStateFlow<AirPlayReceiver?>(null)
    val passwordRequest = _passwordRequest.asStateFlow()

    /** Set by the service; mirrors every published state elsewhere, e.g. the QS tile. */
    var onPublish: ((SessionState) -> Unit)? = null

    @Volatile private var pendingPin: CompletableDeferred<String?>? = null

    @Volatile private var pendingPassword: CompletableDeferred<String?>? = null

    internal fun publish(state: SessionState) {
        _state.value = state
        onPublish?.invoke(state)
    }

    internal fun publishMultiroom(audio: MultiroomAudio?) {
        multiroomState.getAndUpdate { audio }?.close()
    }

    /**
     * Suspends until the UI supplies a PIN, or null if the user backs out.
     * Called from the session's pairing step.
     */
    internal suspend fun requestPin(receiver: AirPlayReceiver): String? {
        val deferred = CompletableDeferred<String?>()
        pendingPin = deferred
        _pinRequest.value = receiver
        return try {
            deferred.await()
        } finally {
            _pinRequest.value = null
            pendingPin = null
        }
    }

    fun providePin(pin: String?) {
        pendingPin?.complete(pin)
    }

    /**
     * Suspends until the UI supplies the receiver's AirPlay password, or null if
     * the user backs out. Called when RTSP Digest auth hits a 401.
     */
    internal suspend fun requestPassword(receiver: AirPlayReceiver): String? {
        val deferred = CompletableDeferred<String?>()
        pendingPassword = deferred
        _passwordRequest.value = receiver
        return try {
            deferred.await()
        } finally {
            _passwordRequest.value = null
            pendingPassword = null
        }
    }

    fun providePassword(password: String?) {
        pendingPassword?.complete(password)
    }

    fun clearError() {
        if (_state.value is SessionState.Failed) _state.value = SessionState.Idle
    }
}
