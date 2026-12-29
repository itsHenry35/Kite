package com.henry.kite.service

import android.content.Context
import android.media.projection.MediaProjection
import android.util.Log
import com.henry.kite.KiteApplication
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.AirPlay2Session
import com.henry.kite.airplay.session.CredentialStore
import com.henry.kite.airplay.session.MirrorSession
import com.henry.kite.airplay.session.RaopAudioCodec
import com.henry.kite.airplay.session.RaopSession
import com.henry.kite.airplay.session.ReceiverVolumeControl
import com.henry.kite.capture.AlacAudioEncoder
import com.henry.kite.capture.AlacPcmFramer
import com.henry.kite.capture.EncodedAudioFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.Closeable
import java.io.IOException

internal fun Context.attachAudioOutputs(
    primary: AirPlayReceiver,
    clientName: String,
    fallbackProjection: MediaProjection? = null,
): MultiroomAudio {
    val fallback: (suspend (suspend (EncodedAudioFrame) -> Unit) -> Unit)? = if (fallbackProjection == null) {
        null
    } else {
        { send ->
            AlacAudioEncoder(fallbackProjection, retainPcm = { true }).use { source ->
                withPhoneMute { activity -> source.frames(activity).collect { send(it) } }
            }
        }
    }
    val group = MultiroomAudio(primary, (applicationContext as KiteApplication).credentialStore, clientName, fallback)
    MirrorController.publishMultiroom(group)
    return group
}

/** Additional audio destinations for the active cast. */
internal class MultiroomAudio(
    val primary: AirPlayReceiver,
    private val credentialStore: CredentialStore,
    private val clientName: String,
    fallback: (suspend (suspend (EncodedAudioFrame) -> Unit) -> Unit)?,
) : Closeable {
    enum class Status { CONNECTING, PLAYING, FAILED }

    data class Destination(val receiver: AirPlayReceiver, val status: Status, val volume: Float? = null)

    private class Output(
        val session: Closeable,
        val volume: ReceiverVolumeControl?,
        val send: (EncodedAudioFrame) -> Unit,
    ) : Closeable by session

    private class Member(val receiver: AirPlayReceiver) {
        var destination = Destination(receiver, Status.CONNECTING)
        lateinit var job: Job
        var output: Output? = null
        val volumeLock = Mutex()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pairing = Mutex()
    private val lock = Any()
    private val members = linkedMapOf<String, Member>()
    private val _destinations = MutableStateFlow<List<Destination>>(emptyList())
    val destinations = _destinations.asStateFlow()
    private var closed = false

    // Each subscriber also has its own bounded send queue. A slow destination
    // sheds old capture frames without stalling the shared source or other rooms.
    private val captured = MutableSharedFlow<Result<EncodedAudioFrame>>(
        extraBufferCapacity = SEND_QUEUE_FRAMES,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val frames = if (fallback == null) {
        captured
    } else {
        flow {
            fallback { frame -> emit(Result.success(frame)) }
            throw IOException("Playback capture ended")
        }.catch { emit(Result.failure(it)) }
            .buffer(0)
            .shareIn(scope, SharingStarted.WhileSubscribed())
    }
    private val pcmFramer = AlacPcmFramer()

    fun needsAudio(): Boolean = captured.subscriptionCount.value > 0

    fun offer(frame: EncodedAudioFrame) {
        if (frame.pcm != null) captured.tryEmit(Result.success(frame))
    }

    fun offerPcm(buffer: ByteArray, length: Int, capturedAtNanos: Long) {
        if (needsAudio()) {
            pcmFramer.append(buffer, length, capturedAtNanos, ::offer)
        } else {
            pcmFramer.discardPartialFrame()
        }
    }

    fun canAdd(receiver: AirPlayReceiver): Boolean = receiver.stableId != primary.stableId &&
        (receiver.directAudioRoutes().isNotEmpty() || receiver.supportsMirroring)

    fun add(receiver: AirPlayReceiver) {
        synchronized(lock) {
            if (closed || !canAdd(receiver) || members.containsKey(receiver.stableId)) return
            val member = Member(receiver)
            member.job = scope.launch(start = CoroutineStart.LAZY) { play(member) }
            members[receiver.stableId] = member
            publish()
            member.job.start()
        }
    }

    fun remove(receiver: AirPlayReceiver) {
        synchronized(lock) {
            members.remove(receiver.stableId)?.job?.cancel()
            publish()
        }
    }

    fun setLevel(receiver: AirPlayReceiver, level: Float) {
        val member = synchronized(lock) { members[receiver.stableId] } ?: return
        scope.launch {
            member.volumeLock.withLock {
                val volume = synchronized(lock) { member.output?.volume } ?: return@withLock
                try {
                    if (volume.setLevel(level.toDouble())) update(member, Status.PLAYING, level)
                } catch (e: IOException) {
                    Log.w(TAG, "Could not adjust ${receiver.name}", e)
                }
            }
        }
    }

    private suspend fun play(member: Member) {
        val receiver = member.receiver
        try {
            pairing.withLock { connect(receiver) }.use { output ->
                synchronized(lock) { member.output = output }
                var waitingForAudio = true
                frames.buffer(SEND_QUEUE_FRAMES, BufferOverflow.DROP_OLDEST).collect { frame ->
                    output.send(frame.getOrThrow())
                    if (waitingForAudio) {
                        waitingForAudio = false
                        update(member, Status.PLAYING, output.volume?.levelDb?.toFloat())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Room ${receiver.name} stopped", e)
            update(member, Status.FAILED)
        } finally {
            synchronized(lock) { member.output = null }
        }
    }

    private suspend fun connect(receiver: AirPlayReceiver): Output {
        var output: Output? = null
        val failure = tryDirectAudioRoutes(receiver.directAudioRoutes()) { route ->
            output = when (route) {
                DirectAudioRoute.AIRPLAY2 -> connectAirPlay2(receiver)
                DirectAudioRoute.RAOP -> connectRaop(receiver)
            }
        }
        return output ?: if (receiver.supportsMirroring) connectMirrorAudio(receiver) else throw checkNotNull(failure)
    }

    private suspend fun connectAirPlay2(receiver: AirPlayReceiver): Output {
        val session = AirPlay2Session(receiver, credentialStore, clientName)
        return session.open {
            val stream = session.connect { MirrorController.requestPassword(receiver) }
            Output(session, session.receiverVolume) { frame ->
                stream.sendDataFrame(frame.data, checkNotNull(frame.capturedAtNanos), frame.samplePosition)
            }
        }
    }

    private suspend fun connectRaop(receiver: AirPlayReceiver): Output {
        val target = receiver.raopPort?.let { receiver.copy(port = it) } ?: receiver
        val session = RaopSession(target, credentialStore, multiroom = true)
        return session.open {
            val stream = session.connect { MirrorController.requestPassword(receiver) }
            Output(session, session.receiverVolume) { frame ->
                if (session.audioCodec == RaopAudioCodec.PCM) {
                    stream.send(checkNotNull(frame.pcm), frame.capturedAtNanos, frame.samplePosition)
                } else {
                    stream.sendAlac(frame.data, frame.capturedAtNanos, frame.samplePosition)
                }
            }
        }
    }

    private suspend fun connectMirrorAudio(receiver: AirPlayReceiver): Output {
        val session = MirrorSession(
            receiver,
            credentialStore,
            clientName,
            groupedAudio = true,
        )
        return session.open {
            session.connect(
                width = 1280,
                height = 720,
                frameRate = 30,
                pinProvider = { MirrorController.requestPin(receiver) },
                passwordProvider = { MirrorController.requestPassword(receiver) },
                videoEnabled = false,
            )
            val modern = session.modernAudio ?: throw IOException("Receiver cannot join the shared audio timeline")
            Output(session, session.receiverVolume) { frame ->
                modern.sendDataFrame(frame.data, checkNotNull(frame.capturedAtNanos), frame.samplePosition)
            }
        }
    }

    private suspend fun Closeable.open(connect: suspend () -> Output): Output = try {
        connect()
    } catch (e: Exception) {
        runCatching { close() }
        throw e
    }

    private fun update(member: Member, status: Status, volume: Float? = null) {
        synchronized(lock) {
            if (members[member.receiver.stableId] === member) {
                member.destination = Destination(member.receiver, status, volume)
                publish()
            }
        }
    }

    private fun publish() {
        _destinations.value = members.values.map { it.destination }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            members.clear()
            publish()
            scope.cancel()
        }
    }

    private companion object {
        const val SEND_QUEUE_FRAMES = 32
        const val TAG = "MultiroomAudio"
    }
}
