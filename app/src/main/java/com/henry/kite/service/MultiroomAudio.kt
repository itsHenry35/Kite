package com.henry.kite.service

import android.content.Context
import android.media.projection.MediaProjection
import android.util.Log
import com.henry.kite.KiteApplication
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.AirPlay2Session
import com.henry.kite.airplay.session.AudioReceiverDisconnectedException
import com.henry.kite.airplay.session.CredentialStore
import com.henry.kite.airplay.session.DacpIdentity
import com.henry.kite.airplay.session.MirrorSession
import com.henry.kite.airplay.session.RaopAudioCodec
import com.henry.kite.airplay.session.RaopSession
import com.henry.kite.airplay.session.ReceiverNowPlaying
import com.henry.kite.airplay.session.ReceiverVolumeControl
import com.henry.kite.capture.AlacAudioEncoder
import com.henry.kite.capture.AlacPcmFramer
import com.henry.kite.capture.EncodedAudioFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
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
import java.util.concurrent.atomic.AtomicLong

internal fun Context.attachAudioOutputs(
    videoReceiver: AirPlayReceiver?,
    clientName: String,
    media: CastMediaBridge,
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
    val group = MultiroomAudio(
        videoReceiver,
        (applicationContext as KiteApplication).credentialStore,
        applicationContext,
        clientName,
        media,
        fallback,
    )
    MirrorController.publishMultiroom(group)
    return group
}

/** Additional audio destinations for the active cast. */
internal class MultiroomAudio(
    val videoReceiver: AirPlayReceiver?,
    private val credentialStore: CredentialStore,
    private val context: Context,
    private val clientName: String,
    private val media: CastMediaBridge,
    fallback: (suspend (suspend (EncodedAudioFrame) -> Unit) -> Unit)?,
) : Closeable {
    val carriesScreenAudio = videoReceiver != null && fallback == null

    enum class Status { CONNECTING, CONNECTED, FAILED }

    data class Destination(
        val receiver: AirPlayReceiver,
        val status: Status,
        val volume: Float? = null,
        val failure: Exception? = null,
        val canAdjustVolume: Boolean = false,
    )

    private class Output(
        val session: Closeable,
        val volume: ReceiverVolumeControl?,
        val bytesSent: () -> Long,
        val awaitDisconnect: (suspend () -> AudioReceiverDisconnectedException)? = null,
        val nowPlaying: ReceiverNowPlaying? = null,
        val remote: Closeable? = null,
        val send: (EncodedAudioFrame) -> Unit,
    ) : Closeable {
        override fun close() {
            try {
                remote?.close()
            } finally {
                session.close()
            }
        }
    }

    private class Member(val receiver: AirPlayReceiver) {
        var destination = Destination(receiver, Status.CONNECTING)
        lateinit var job: Job
        var output: Output? = null
        val volumeLock = Mutex()
        var restoreVolume = DEFAULT_OUTPUT_VOLUME
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val members = linkedMapOf<String, Member>()
    private val _destinations = MutableStateFlow<List<Destination>>(emptyList())
    val destinations = _destinations.asStateFlow()
    private var closed = false
    private val audioBytes = AtomicLong()
    val bytesSent: Long get() = audioBytes.get()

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

    fun canAdd(receiver: AirPlayReceiver): Boolean = receiver.stableId != videoReceiver?.stableId &&
        (receiver.directAudioRoutes().isNotEmpty() || receiver.supportsMirroring)

    fun add(receiver: AirPlayReceiver) {
        synchronized(lock) {
            if (closed || !canAdd(receiver)) return
            val previous = members[receiver.stableId]
            if (previous != null && previous.destination.status != Status.FAILED) return
            previous?.job?.cancel()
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
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            member.volumeLock.withLock {
                val volume = synchronized(lock) {
                    member.output?.volume?.takeIf {
                        members[receiver.stableId] === member && member.destination.canAdjustVolume
                    }
                } ?: return@withLock
                try {
                    if (!volume.setLevel(level.toDouble())) {
                        Log.d(TAG, "Receiver declined volume update for ${receiver.name}")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not adjust ${receiver.name}", e)
                }
            }
        }
    }

    fun toggleMute(receiver: AirPlayReceiver) {
        val level = synchronized(lock) {
            val member = members[receiver.stableId] ?: return
            if (!member.destination.canAdjustVolume) return
            when (member.destination.volume) {
                MUTED_OUTPUT_VOLUME -> member.restoreVolume
                else -> MUTED_OUTPUT_VOLUME
            }
        }
        setLevel(receiver, level)
    }

    private suspend fun play(member: Member) {
        val receiver = member.receiver
        val startedAt = System.nanoTime()
        try {
            connect(receiver).use { output ->
                synchronized(lock) { member.output = output }
                Log.i(TAG, "Connected ${receiver.name} in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                update(member, Status.CONNECTED, output.volume?.levelDb?.toFloat())
                coroutineScope {
                    output.awaitDisconnect?.let { await -> launch { throw await() } }
                    output.nowPlaying?.let { publisher -> launch { media.publishTo(publisher) } }
                    output.volume?.let { control ->
                        launch {
                            control.levels.collect { level ->
                                update(
                                    member,
                                    Status.CONNECTED,
                                    level?.toFloat(),
                                )
                            }
                        }
                    }
                    frames.buffer(SEND_QUEUE_FRAMES, BufferOverflow.DROP_OLDEST).collect { frame ->
                        val before = output.bytesSent()
                        output.send(frame.getOrThrow())
                        audioBytes.addAndGet(output.bytesSent() - before)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Room ${receiver.name} stopped", e)
            update(member, Status.FAILED, failure = e)
        } finally {
            synchronized(lock) { member.output = null }
        }
    }

    private suspend fun connect(receiver: AirPlayReceiver): Output {
        var output: Output? = null
        val failure = tryDirectAudioRoutes(receiver.directAudioRoutes()) { route ->
            Log.i(TAG, "Connecting ${receiver.name} via $route")
            output = when (route) {
                DirectAudioRoute.AIRPLAY2 -> connectAirPlay2(receiver)
                DirectAudioRoute.RAOP -> connectRaop(receiver)
            }
        }
        output?.let { return it }
        if (!receiver.supportsMirroring) throw checkNotNull(failure)
        Log.i(TAG, "Connecting ${receiver.name} via mirror audio with video disabled")
        return connectMirrorAudio(receiver)
    }

    private suspend fun connectAirPlay2(receiver: AirPlayReceiver): Output {
        val session = AirPlay2Session(receiver, credentialStore, clientName)
        session.onMediaCommand = { media.command(receiver.stableId, it) }
        return session.open {
            val stream = session.connect { MirrorController.requestPassword(receiver) }
            Output(
                session,
                session.receiverVolume,
                { stream.statistics.bytes },
                session::awaitDisconnect,
                session.nowPlaying,
            ) { frame ->
                stream.sendDataFrame(frame.data, checkNotNull(frame.capturedAtNanos), frame.samplePosition)
            }
        }
    }

    private suspend fun connectRaop(receiver: AirPlayReceiver): Output {
        val target = receiver.raopPort?.let { receiver.copy(port = it) } ?: receiver
        val identity = DacpIdentity()
        val session = RaopSession(
            target,
            credentialStore,
            multiroom = true,
            dacpIdentity = identity,
            clientName = clientName,
        )
        return session.open {
            val stream = session.connect { MirrorController.requestPassword(receiver) }
            val remote = session.localAddress?.let { address -> openLegacyRemote(receiver, address, identity) }
            Output(
                session,
                session.receiverVolume,
                { stream.bytesSent },
                session::awaitDisconnect,
                session.nowPlaying,
                remote,
            ) { frame ->
                if (session.audioCodec == RaopAudioCodec.PCM) {
                    stream.send(checkNotNull(frame.pcm), frame.capturedAtNanos, frame.samplePosition)
                } else {
                    stream.sendAlac(frame.data, frame.capturedAtNanos, frame.samplePosition)
                }
            }
        }
    }

    private fun openLegacyRemote(receiver: AirPlayReceiver, bindAddress: java.net.InetAddress, identity: DacpIdentity) =
        runCatching {
            DacpRemote(
                context,
                bindAddress,
                receiver.address,
                identity,
                scope,
                onMedia = { media.command(receiver.stableId, it) },
                onVolume = { value, absolute ->
                    val current = synchronized(lock) { members[receiver.stableId]?.destination?.volume }
                    if (current != null) {
                        val level = if (absolute) value else current.coerceIn(AUDIO_OUTPUT_VOLUME_RANGE) + value
                        setLevel(receiver, level.coerceIn(AUDIO_OUTPUT_VOLUME_RANGE))
                    }
                },
            )
        }.onFailure { Log.d(TAG, "Legacy remote control unavailable", it) }.getOrNull()

    private suspend fun connectMirrorAudio(receiver: AirPlayReceiver): Output {
        val session = MirrorSession(
            receiver,
            credentialStore,
            clientName,
            groupedAudio = true,
        )
        session.onMediaCommand = { media.command(receiver.stableId, it) }
        return session.open {
            session.connect(
                width = 1280,
                height = 720,
                frameRate = 30,
                pinProvider = { MirrorController.requestPin(receiver) },
                passwordProvider = { MirrorController.requestPassword(receiver) },
                videoEnabled = false,
            )
            val disconnected = CompletableDeferred<AudioReceiverDisconnectedException>()
            session.onConnectionLost = { error ->
                disconnected.complete(AudioReceiverDisconnectedException(IOException(error)))
            }
            val modern = session.modernAudio
            if (modern != null) {
                Output(
                    session,
                    session.receiverVolume,
                    { modern.statistics.bytes },
                    disconnected::await,
                    session.nowPlaying,
                ) { frame ->
                    modern.sendDataFrame(frame.data, checkNotNull(frame.capturedAtNanos), frame.samplePosition)
                }
            } else {
                val legacy = session.audioStream ?: throw IOException("Receiver accepted no audio stream")
                legacy.sendPrimingPackets()
                Output(
                    session,
                    session.receiverVolume,
                    { legacy.statistics.bytes },
                    disconnected::await,
                ) { frame -> legacy.sendAudioFrame(frame.data) }
            }
        }
    }

    private suspend fun Closeable.open(connect: suspend () -> Output): Output = try {
        connect()
    } catch (e: Exception) {
        runCatching { close() }
        throw e
    }

    private fun update(member: Member, status: Status, volume: Float? = null, failure: Exception? = null) {
        synchronized(lock) {
            if (members[member.receiver.stableId] === member && member.destination.status != Status.FAILED) {
                if (volume != null && volume in AUDIO_OUTPUT_VOLUME_RANGE) member.restoreVolume = volume
                val canAdjustVolume = status == Status.CONNECTED && member.output?.volume != null
                member.destination = Destination(member.receiver, status, volume, failure, canAdjustVolume)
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
