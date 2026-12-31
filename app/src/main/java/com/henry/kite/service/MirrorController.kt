package com.henry.kite.service

import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.AirPlayMediaCommand
import com.henry.kite.airplay.session.AirPlayNowPlaying
import com.henry.kite.airplay.session.SessionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val nowPlayingState = MutableStateFlow<AirPlayNowPlaying?>(null)
    internal val nowPlaying = nowPlayingState.asStateFlow()
    internal var onMediaCommand: ((AirPlayMediaCommand) -> Unit)? = null

    internal fun publishNowPlaying(value: AirPlayNowPlaying?) {
        nowPlayingState.value = value
    }

    internal data class ReceiverLevel(val db: Float, val restoreDb: Float) {
        val isMuted: Boolean get() = db == MUTED_OUTPUT_VOLUME
    }

    private val receiverLevelState = MutableStateFlow<ReceiverLevel?>(null)
    internal val receiverVolume = receiverLevelState.asStateFlow()
    internal var onReceiverVolume: ((Float) -> Unit)? = null

    internal fun publishReceiverVolume(db: Float?) {
        receiverLevelState.update { previous ->
            db?.let {
                if (it == MUTED_OUTPUT_VOLUME) {
                    ReceiverLevel(it, previous?.restoreDb ?: DEFAULT_OUTPUT_VOLUME)
                } else {
                    val level = it.coerceIn(AUDIO_OUTPUT_VOLUME_RANGE)
                    ReceiverLevel(level, level)
                }
            }
        }
    }

    fun setReceiverVolume(db: Float) {
        onReceiverVolume?.invoke(db)
    }

    internal fun toggleReceiverMute() {
        val level = receiverLevelState.value ?: return
        setReceiverVolume(if (level.isMuted) level.restoreDb else MUTED_OUTPUT_VOLUME)
    }

    private val _pinRequest = MutableStateFlow<AirPlayReceiver?>(null)
    val pinRequest = _pinRequest.asStateFlow()
    private val _passwordRequest = MutableStateFlow<AirPlayReceiver?>(null)
    val passwordRequest = _passwordRequest.asStateFlow()

    /** Set by the service; mirrors every published state elsewhere, e.g. the QS tile. */
    var onPublish: ((SessionState) -> Unit)? = null

    @Volatile private var pendingPin: CompletableDeferred<String?>? = null

    @Volatile private var pendingPassword: CompletableDeferred<String?>? = null
    private val credentialPrompt = Mutex()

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
    internal suspend fun requestPin(receiver: AirPlayReceiver): String? = credentialPrompt.withLock {
        val deferred = CompletableDeferred<String?>()
        pendingPin = deferred
        _pinRequest.value = receiver
        try {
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
    internal suspend fun requestPassword(receiver: AirPlayReceiver): String? = credentialPrompt.withLock {
        val deferred = CompletableDeferred<String?>()
        pendingPassword = deferred
        _passwordRequest.value = receiver
        try {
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
