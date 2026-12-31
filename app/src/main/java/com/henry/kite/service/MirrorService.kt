package com.henry.kite.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.henry.kite.KiteApplication
import com.henry.kite.MainActivity
import com.henry.kite.R
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.pairing.PairingException
import com.henry.kite.airplay.pairing.TlvError
import com.henry.kite.airplay.session.AudioApprovalTimeoutException
import com.henry.kite.airplay.session.AudioReceiverDisconnectedException
import com.henry.kite.airplay.session.MirrorAudioCodec
import com.henry.kite.airplay.session.MirrorSession
import com.henry.kite.airplay.session.ReceiverVolumeControl
import com.henry.kite.airplay.session.SessionState
import com.henry.kite.airplay.session.VideoCanvas
import com.henry.kite.airplay.session.activeReceiver
import com.henry.kite.capture.AlacAudioEncoder
import com.henry.kite.capture.AudioCodecSupport
import com.henry.kite.capture.AudioEncoder
import com.henry.kite.capture.AudioFrameSource
import com.henry.kite.capture.PlaybackActivity
import com.henry.kite.capture.ScreenEncoder
import com.henry.kite.capture.VideoFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the mirroring session in the foreground.
 *
 * MediaProjection needs a foreground service of type `mediaProjection` to already
 * be running on API 34+, so the projection result from the Activity is handed here
 * and only turned into a capture session after [startForeground].
 */
class MirrorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sessionJob: Job? = null
    private var metricJob: Job? = null
    private var mediaJob: Job? = null
    private var videoMetadataJob: Job? = null
    private var volumeEventsJob: Job? = null
    private val media by lazy { CastMediaBridge(application as KiteApplication) }
    private var wakeLock: PowerManager.WakeLock? = null

    private var projection: MediaProjection? = null
    private var encoder: ScreenEncoder? = null
    private var audioEncoder: AudioFrameSource? = null
    private var session: MirrorSession? = null

    @Volatile
    private var receiverVolume: ReceiverVolumeControl? = null
    private val receiverVolumeLock = Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Keep the Quick Settings tile in step with the session state.
        MirrorController.onPublish = { KiteTileService.requestRefresh(this) }
        MirrorController.onReceiverVolume = ::setReceiverVolume
        MirrorController.onMediaCommand = { media.command("Kite", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> stopMirroring()
            else -> Log.w(TAG, "Ignoring unknown action ${intent?.action}")
        }
        return START_NOT_STICKY
    }

    // Straight-line intent dispatch (stop / audio-only / video-only / mirror);
    // each branch is two or three lines, splitting would add indirection only.
    @Suppress("LongMethod")
    private fun handleStart(intent: Intent) {
        @Suppress("DEPRECATION")
        val receiver = intent.getSerializableExtra(EXTRA_RECEIVER) as? SerializableReceiver
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = intent.projectionResult(EXTRA_RESULT_DATA)

        if (receiver == null || resultData == null) {
            Log.e(TAG, "Start request was missing the receiver or the projection grant")
            stopSelf()
            return
        }

        val target = receiver.toReceiver()
        // A mirroring-capable receiver can still be casted to in audio-only
        // mode (the receiver card's long-press); that routes like any other
        // audio session. The reverse — video without sound — is the same
        // mirroring session with the audio feed skipped.
        val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
        val videoOnly = intent.getBooleanExtra(EXTRA_VIDEO_ONLY, false)
        // Promote before touching MediaProjection: API 34+ throws otherwise.
        // The microphone type may only be claimed with RECORD_AUDIO granted;
        // claiming it ungranted throws SecurityException and would take down
        // video-only casts, so the mask follows the actual grant.
        val serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
            if (hasAudioPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(target.name), serviceTypes)

        val manager = getSystemService(MediaProjectionManager::class.java)
        val mediaProjection = manager.getMediaProjection(resultCode, resultData)
        if (mediaProjection == null) {
            Log.e(TAG, "getMediaProjection returned null; the grant was probably consumed already")
            MirrorController.publish(
                SessionState.Failed(target, getString(R.string.error_projection_grant_invalid)),
            )
            stopSelf()
            return
        }
        projection = mediaProjection
        mediaProjection.observeCastStop({ projection }, ::stopMirroring)

        acquireWakeLock()

        // Live metrics in the notification: the once-per-second session states
        // that drive the status panel also refresh the notification's text.
        metricJob = scope.launch {
            MirrorController.state.collect { state ->
                val metrics = metricsText(state) ?: return@collect
                // POST_NOTIFICATIONS may be denied: the foreground-service
                // notification itself is exempt, but re-posting it needs the
                // grant on API 33+; without it the initial notification stays.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this@MirrorService,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return@collect
                }
                runCatching {
                    NotificationManagerCompat.from(this@MirrorService)
                        .notify(NOTIFICATION_ID, buildNotification(state.activeReceiver?.name ?: target.name, metrics))
                }
            }
        }

        mediaJob = scope.launch { media.observe() }
        sessionJob = scope.launch {
            if (target.castsAudioOnly || audioOnly) {
                runAudioSession(target, mediaProjection)
            } else {
                runSession(
                    receiver = target,
                    mediaProjection = mediaProjection,
                    maxLongEdge = intent.qualityLongEdge(),
                    frameRate = intent.qualityFrameRate(),
                    bitRateOverride = intent.bitRateOverride(),
                    videoOnly = videoOnly,
                    ignoreReceiverResolutionLimit = intent.getBooleanExtra(
                        EXTRA_IGNORE_RECEIVER_RESOLUTION_LIMIT,
                        false,
                    ),
                )
            }
        }
    }

    private suspend fun runAudioSession(receiver: AirPlayReceiver, projection: MediaProjection) {
        if (!hasAudioPermission()) {
            MirrorController.publish(SessionState.Failed(receiver, getString(R.string.error_audio_permission_needed)))
            stopSelf()
            return
        }
        MirrorController.publish(SessionState.Connecting(receiver))
        val outputs = attachAudioOutputs(null, deviceName(), media, fallbackProjection = projection)
        outputs.add(receiver)
        try {
            outputs.destinations.combine(audioRates(outputs)) { rooms, rate -> rooms to rate }
                .takeWhile { (rooms, _) -> rooms.isNotEmpty() }.collect { (rooms, rate) ->
                    val playing = rooms.firstOrNull { it.status == MultiroomAudio.Status.CONNECTED }
                    val connecting = rooms.firstOrNull { it.status == MultiroomAudio.Status.CONNECTING }
                    when {
                        playing != null -> MirrorController.publish(SessionState.StreamingAudio(playing.receiver, rate))
                        connecting != null -> MirrorController.publish(SessionState.Connecting(connecting.receiver))
                        else -> throw rooms.last().failure ?: AudioReceiverDisconnectedException()
                    }
                }
            MirrorController.publish(SessionState.Idle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Audio outputs disconnected", e)
            val affected = MirrorController.state.value.activeReceiver ?: receiver
            MirrorController.publish(SessionState.Failed(affected, pairingFailureReason(e), e))
        } finally {
            cleanupSession()
            stopSelf()
        }
    }

    private fun launchAudioPump(pump: suspend (PlaybackActivity?) -> Unit): Job = scope.launch {
        try {
            withPhoneMute(pump)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Audio pump stopped", e)
        }
    }

    // Session bring-up with per-mode knobs (audio/video/skip-video); the
    // branches are independent setup steps rather than nested decisions.
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun runSession(
        receiver: AirPlayReceiver,
        mediaProjection: MediaProjection,
        maxLongEdge: Int,
        frameRate: Int,
        bitRateOverride: Int?,
        videoOnly: Boolean = false,
        ignoreReceiverResolutionLimit: Boolean = false,
    ) {
        val metrics = currentDisplayMetrics()
        val requestedFormat = VideoFormat.forDisplay(
            displayWidth = metrics.widthPixels,
            displayHeight = metrics.heightPixels,
            maxLongEdge = maxLongEdge,
            frameRate = frameRate,
            bitRate = bitRateOverride,
        )
        var capture = MirrorVideoCapture(requestedFormat, hevc = false)

        val app = application as KiteApplication
        // Route the whole process over the Wi-Fi network for the session's
        // lifetime: with a VPN up, RTSP/data/audio sockets would otherwise go
        // through the tunnel and the receiver would never see them.
        bindCastWifi()

        var eldEncoderName: String? = null
        val mirrorSession = MirrorSession(
            receiver = receiver,
            credentialStore = app.credentialStore,
            // The user-visible device name ("Henry's Phone"), not the model —
            // receivers show this in their AirPlay prompts.
            clientName = deviceName(),
            allowAudioFeedback = !videoOnly && hasAudioPermission(),
            hasAacEld = {
                if (!videoOnly && hasAudioPermission()) eldEncoderName = AudioCodecSupport.findAirPlayEldEncoder()
                eldEncoderName != null
            },
        )
        session = mirrorSession
        mirrorSession.onMediaCommand = { media.command(receiver.stableId, it) }
        // The receiver stopped mirroring (closed its data channel): end the
        // session instead of streaming into a dead socket until something
        // throws somewhere unguarded.
        mirrorSession.onConnectionLost = { error ->
            MirrorController.publish(
                SessionState.Failed(receiver, getString(R.string.error_receiver_disconnected), error),
            )
            sessionJob?.cancel()
        }

        // Mirror the session's own state out to the UI.
        scope.launch {
            mirrorSession.state.collect { MirrorController.publish(it) }
        }

        var audioJob: Job? = null
        try {
            val stream = mirrorSession.connect(
                width = requestedFormat.width,
                height = requestedFormat.height,
                frameRate = requestedFormat.frameRate,
                pinProvider = { MirrorController.requestPin(receiver) },
                passwordProvider = { MirrorController.requestPassword(receiver) },
                selectCanvas = { receiverVideo ->
                    capture = selectMirrorVideo(
                        requestedFormat,
                        receiverVideo,
                        bitRateOverride,
                        ignoreReceiverResolutionLimit,
                    )
                    VideoCanvas(capture.format.width, capture.format.height)
                },
            )
            val format = capture.format
            useReceiverVolume(mirrorSession.receiverVolume)
            Log.i(TAG, "Mirror encoder: ${format.width}x${format.height}@${format.frameRate} HEVC=${capture.hevc}")

            val screenEncoder = ScreenEncoder(
                context = this,
                projection = mediaProjection,
                format = format,
                maxLongEdge = maxLongEdge,
                bitRateOverride = bitRateOverride,
                hevc = capture.hevc,
            ).also { encoder ->
                encoder.onFormatChanged = { updated ->
                    mirrorSession.updateVideoFormat(updated.width, updated.height, updated.frameRate)
                }
            }
            encoder = screenEncoder

            // Audio encoder reuses the same projection grant. The stream can be null
            // if the receiver declined audio or if capture is unavailable.
            // Assigned to the field, not a local, so cleanupSession() can close it —
            // AudioRecord is exclusive and a leak breaks the next session's audio.
            // Without the mic permission there is no capture; video carries on.
            val hasMirrorAudio = mirrorSession.modernAudio != null || mirrorSession.audioStream != null
            val canCaptureAudio = hasAudioPermission()
            val sendPrimaryAudio = !videoOnly && canCaptureAudio && hasMirrorAudio
            if (sendPrimaryAudio) {
                mirrorSession.nowPlaying?.let { publisher ->
                    videoMetadataJob = scope.launch { media.publishTo(publisher) }
                }
            }
            val outputs = if (canCaptureAudio) {
                val standaloneCapture = mediaProjection.takeUnless { sendPrimaryAudio }
                attachAudioOutputs(receiver, deviceName(), media, fallbackProjection = standaloneCapture)
            } else {
                null
            }
            audioEncoder = when {
                // "Screen without sound" from the long-press menu.
                videoOnly -> null

                !canCaptureAudio -> {
                    Log.w(TAG, "RECORD_AUDIO not granted; casting video without sound")
                    null
                }

                sendPrimaryAudio ->
                    if (mirrorSession.audioCodec == MirrorAudioCodec.AAC_ELD) {
                        AudioEncoder(projection = mediaProjection, encoderName = checkNotNull(eldEncoderName))
                    } else {
                        AlacAudioEncoder(
                            projection = mediaProjection,
                            retainPcm = { outputs?.needsAudio() == true },
                        )
                    }

                else -> null
            }

            // Start audio feed before video so priming packets arrive first.
            audioJob = audioEncoder?.let { audio ->
                launchAudioPump { activity -> pumpAudio(audio, mirrorSession, activity, checkNotNull(outputs)) }
            }

            // Statistics ticker; cheap enough to run while mirroring.
            scope.launch {
                while (isActive) {
                    delay(STATS_INTERVAL_MS)
                    mirrorSession.refreshStatistics()
                }
            }

            pumpMirrorVideo(screenEncoder, checkNotNull(stream), format, automaticRate = bitRateOverride == null)
        } catch (e: Exception) {
            audioJob?.cancel()
            Log.e(TAG, "Mirroring session ended with an error", e)
            // MirrorSession already published Failed for its own errors.
            if (MirrorController.state.value !is SessionState.Failed) {
                MirrorController.publish(
                    SessionState.Failed(receiver, pairingFailureReason(e), e),
                )
            }
        } finally {
            cleanupSession()
            stopSelf()
        }
    }

    private suspend fun pumpAudio(
        encoder: AudioFrameSource,
        session: MirrorSession,
        activity: PlaybackActivity?,
        outputs: MultiroomAudio,
    ) {
        val frames = when (encoder) {
            is AlacAudioEncoder -> encoder.frames(activity)
            is AudioEncoder -> encoder.frames(activity, outputs::offerPcm)
            else -> encoder.frames()
        }
        session.modernAudio?.let { modern ->
            frames.collect { frame ->
                if (!frame.isCodecConfig) {
                    outputs.offer(frame)
                    modern.sendDataFrame(frame.data, frame.capturedAtNanos ?: System.nanoTime(), frame.samplePosition)
                }
            }
            return
        }
        val stream = session.audioStream ?: return
        stream.sendPrimingPackets()
        frames.collect { frame ->
            if (!frame.isCodecConfig) {
                outputs.offer(frame)
                stream.sendAudioFrame(frame.data)
            }
        }
    }

    private fun stopMirroring() {
        sessionJob?.cancel()
        // Session teardown closes sockets that may be mid-write on a dead TCP
        // peer; on the main thread that stalls input for minutes (observed as
        // a 60 s ANR). The UI switch to Idle is immediate either way.
        scope.launch(Dispatchers.IO) { cleanupSession() }
        MirrorController.publish(SessionState.Idle)
        stopSelf()
    }

    private fun cleanupSession() {
        MirrorController.publishMultiroom(null)
        useReceiverVolume(null)
        videoMetadataJob?.cancel()
        videoMetadataJob = null
        mediaJob?.cancel()
        mediaJob = null
        metricJob?.cancel()
        metricJob = null
        runCatching { encoder?.close() }
        // AudioRecord holds an exclusive capture session; leaking it makes the
        // next mirroring attempt fail to open audio at all.
        runCatching { audioEncoder?.close() }
        runCatching { session?.close() }
        runCatching { projection?.stop() }
        encoder = null
        audioEncoder = null
        session = null
        projection = null
        releaseWakeLock()
        // Undo the Wi-Fi process binding so normal (VPN-inclusive) routing
        // resumes when we are not casting.
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java)
                .bindProcessToNetwork(null)
        }
    }

    private fun useReceiverVolume(control: ReceiverVolumeControl?) {
        volumeEventsJob?.cancel()
        receiverVolume = control
        MirrorController.publishReceiverVolume(control?.levelDb?.toFloat())
        volumeEventsJob = control?.let {
            scope.launch {
                it.levels.collect { level ->
                    if (receiverVolume === it) MirrorController.publishReceiverVolume(level?.toFloat())
                }
            }
        }
    }

    private fun setReceiverVolume(db: Float) {
        val control = receiverVolume ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            receiverVolumeLock.withLock {
                if (receiverVolume !== control) return@withLock
                val accepted = runCatching { control.setLevel(db.toDouble()) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "Receiver volume update failed", it)
                    }
                    .getOrDefault(false)
                if (accepted && receiverVolume === control) {
                    MirrorController.publishReceiverVolume(control.levelDb?.toFloat())
                }
            }
        }
    }

    /**
     * Wi-Fi power saving parks the radio between beacons when the screen is off,
     * which shows up as multi-hundred-millisecond stalls in the video. The wake
     * lock is what keeps the session smooth.
     */
    private fun acquireWakeLock() {
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    /**
     * "1920 × 1080 @ 30 fps · 12.3 Mbps", or just the live rate for audio-only
     * states — the same line the status panel shows.
     */
    private fun metricsText(state: SessionState): String? = when (state) {
        is SessionState.Mirroring -> getString(
            R.string.mirroring_resolution,
            state.width,
            state.height,
            state.frameRate,
        ) + "  ·  " + rateText(state.kilobitsPerSecond)

        is SessionState.StreamingAudio -> state.kilobitsPerSecond.takeIf { it > 0 }?.let(::rateText)

        else -> null
    }

    /** kbps under 1 Mbps, Mbps above it, so the number stays short either way. */
    private fun rateText(kilobitsPerSecond: Long): String = if (kilobitsPerSecond < 1_000) {
        getString(R.string.mirroring_rate_kbps, kilobitsPerSecond)
    } else {
        getString(R.string.mirroring_rate_mbps, kilobitsPerSecond / 1000.0f)
    }

    private fun buildNotification(receiverName: String, metrics: String? = null): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MirrorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, KiteApplication.CHANNEL_ID_MIRRORING)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.notification_title, receiverName))
            .setContentText(metrics ?: getString(R.string.notification_text))
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    /** Throttled receivers need a clear instruction, not the raw protocol error. */
    private fun pairingFailureReason(e: Exception): String = when {
        e is AudioApprovalTimeoutException -> getString(R.string.error_airplay_approval_timeout)
        e is AudioReceiverDisconnectedException -> getString(R.string.error_receiver_disconnected)
        e is PairingException && e.tlvError == TlvError.BACKOFF -> getString(R.string.error_pairing_throttled)
        e is PairingException && e.repairRequired -> getString(R.string.error_repair_needed)
        else -> e.message ?: getString(R.string.error_cast_interrupted)
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * The name the user gave this device in system settings ("Henry's Phone"),
     * falling back to the model. Receivers surface it in their AirPlay prompts.
     */
    private fun deviceName(): String = Settings.Global.getString(contentResolver, "device_name")
        ?.trim()?.takeIf(String::isNotEmpty)
        ?: Build.MODEL?.trim()?.takeIf(String::isNotEmpty)
        ?: "Android"

    @Suppress("DEPRECATION")
    private fun currentDisplayMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()
        val window = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = window.currentWindowMetrics.bounds
            metrics.apply {
                widthPixels = bounds.width()
                heightPixels = bounds.height()
                densityDpi = resources.configuration.densityDpi
            }
        } else {
            window.defaultDisplay.getRealMetrics(metrics)
            metrics
        }
    }

    private fun Intent.qualityLongEdge(): Int = getIntExtra(EXTRA_MAX_LONG_EDGE, DEFAULT_MAX_LONG_EDGE)

    private fun Intent.qualityFrameRate(): Int = getIntExtra(EXTRA_FRAME_RATE, DEFAULT_FRAME_RATE)

    /** Zero means "let the size decide", matching [VideoFormat.forDisplay]'s null. */
    private fun Intent.bitRateOverride(): Int? = getIntExtra(EXTRA_BIT_RATE, 0).takeIf { it > 0 }

    override fun onDestroy() {
        cleanupSession()
        scope.cancel()
        MirrorController.onPublish = null
        MirrorController.onReceiverVolume = null
        MirrorController.onMediaCommand = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MirrorService"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_LOCK_TAG = "kite:mirroring"
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
        private const val DEFAULT_MAX_LONG_EDGE = 1920
        private const val DEFAULT_FRAME_RATE = 30

        const val ACTION_START = "com.henry.kite.START"
        const val ACTION_STOP = "com.henry.kite.STOP"

        private const val EXTRA_RECEIVER = "receiver"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"
        private const val EXTRA_MAX_LONG_EDGE = "maxLongEdge"
        private const val EXTRA_FRAME_RATE = "frameRate"
        private const val EXTRA_BIT_RATE = "bitRate"
        private const val EXTRA_AUDIO_ONLY = "audioOnly"
        private const val EXTRA_VIDEO_ONLY = "videoOnly"
        private const val EXTRA_IGNORE_RECEIVER_RESOLUTION_LIMIT = "ignoreReceiverResolutionLimit"

        /**
         * @param maxLongEdge [VideoFormat.LONG_EDGE_UNLIMITED] keeps the native size.
         * @param bitRate bits per second, or 0 to derive it from the frame size.
         * @param audioOnly cast just the sound (receiver-card long-press), even
         *   to a receiver that also supports mirroring.
         * @param videoOnly cast the screen with the audio feed skipped.
         */
        fun start(
            context: Context,
            receiver: AirPlayReceiver,
            resultCode: Int,
            resultData: Intent,
            maxLongEdge: Int,
            frameRate: Int = DEFAULT_FRAME_RATE,
            bitRate: Int = 0,
            audioOnly: Boolean = false,
            videoOnly: Boolean = false,
            ignoreReceiverResolutionLimit: Boolean = false,
        ) {
            val intent = Intent(context, MirrorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RECEIVER, SerializableReceiver.from(receiver))
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_MAX_LONG_EDGE, maxLongEdge)
                putExtra(EXTRA_FRAME_RATE, frameRate)
                putExtra(EXTRA_BIT_RATE, bitRate)
                putExtra(EXTRA_AUDIO_ONLY, audioOnly)
                putExtra(EXTRA_VIDEO_ONLY, videoOnly)
                putExtra(EXTRA_IGNORE_RECEIVER_RESOLUTION_LIMIT, ignoreReceiverResolutionLimit)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, MirrorService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}

private const val STATS_INTERVAL_MS = 1_000L

private fun audioRates(outputs: MultiroomAudio) = flow {
    var lastBytes = outputs.bytesSent
    emit(0L)
    while (true) {
        delay(STATS_INTERVAL_MS)
        val bytes = outputs.bytesSent
        emit((bytes - lastBytes) * 8 / STATS_INTERVAL_MS)
        lastBytes = bytes
    }
}
