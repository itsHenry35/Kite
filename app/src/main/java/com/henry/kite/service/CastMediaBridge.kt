package com.henry.kite.service

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import com.henry.kite.KiteApplication
import com.henry.kite.airplay.session.AirPlayMediaCommand
import com.henry.kite.airplay.session.AirPlayNowPlaying
import com.henry.kite.airplay.session.AirPlayTrack
import com.henry.kite.airplay.session.MediaAction
import com.henry.kite.airplay.session.ReceiverNowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

internal fun Context.hasCastMediaAccess(): Boolean = getSystemService(NotificationManager::class.java)
    .isNotificationListenerAccessGranted(ComponentName(this, CastMediaListener::class.java))

/** Reads the active player only while Kite is casting, using Android's media-session API. */
internal class CastMediaBridge(private val app: KiteApplication) {
    private val manager = app.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(app, CastMediaListener::class.java)

    @Volatile private var player: MediaController? = null

    @Volatile private var shareArtwork = false
    private data class TrackKey(
        val session: MediaSession.Token,
        val mediaId: String?,
        val title: String,
        val artist: String,
        val album: String,
        val artworkUri: Uri?,
        val shareArtwork: Boolean,
    )
    private var cachedKey: TrackKey? = null
    private var cachedTrack: AirPlayTrack? = null
    private var lastRemote: AirPlayMediaCommand? = null
    private var lastReceiver: String? = null
    private var lastRemoteAt = 0L

    suspend fun observe() = coroutineScope {
        launch {
            app.settingsRepository.settings.collect { shareArtwork = it.shareCastArtwork }
        }
        try {
            withContext(Dispatchers.IO) {
                while (isActive) {
                    val sessions = if (app.hasCastMediaAccess()) {
                        runCatching { manager.getActiveSessions(listener) }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                    player = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                        ?: sessions.firstOrNull { it.sessionToken == player?.sessionToken } ?: sessions.firstOrNull()
                    MirrorController.publishNowPlaying(player?.let { runCatching { snapshot(it) }.getOrNull() })
                    delay(1_000)
                }
            }
        } finally {
            player = null
            cachedTrack = null
            cachedKey = null
            MirrorController.publishNowPlaying(null)
        }
    }

    suspend fun publishTo(receiver: ReceiverNowPlaying) {
        MirrorController.nowPlaying.collect { state -> receiver.publish(state, state?.track?.artwork != null) }
    }

    private fun snapshot(controller: MediaController): AirPlayNowPlaying? {
        val metadata = controller.metadata ?: return null
        val playback = controller.playbackState ?: return null
        val key = trackKey(controller.sessionToken, metadata) ?: return null
        if (cachedKey != key) {
            cachedKey = key
            cachedTrack = AirPlayTrack(
                key.title,
                key.artist,
                key.album,
                if (key.shareArtwork) artwork(metadata) else null,
            )
        }
        val track = cachedTrack ?: return null
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0)
        val rate = if (playback.state == PlaybackState.STATE_PLAYING) playback.playbackSpeed.toDouble() else 0.0
        val position = playback.position + ((SystemClock.elapsedRealtime() - playback.lastPositionUpdateTime) * rate)
            .takeIf { playback.lastPositionUpdateTime > 0L }?.toLong().orZero()
        return AirPlayNowPlaying(
            track,
            duration,
            position.coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE),
            rate,
            supportedMediaActions(playback.actions),
        )
    }

    private fun trackKey(session: MediaSession.Token, metadata: MediaMetadata): TrackKey? {
        val title = (metadata.getString(MediaMetadata.METADATA_KEY_TITLE) ?: metadata.description.title?.toString())
            ?.take(256)?.takeIf { it.isNotBlank() } ?: return null
        return TrackKey(
            session = session,
            mediaId = metadata.description.mediaId,
            title = title,
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty().take(256),
            album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty().take(256),
            artworkUri = artworkUri(metadata),
            shareArtwork = shareArtwork,
        )
    }

    private fun artwork(metadata: MediaMetadata): ByteArray? = runCatching {
        val image = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.description.iconBitmap
            ?: loadArtwork(artworkUri(metadata))
            ?: return null
        val side = maxOf(image.width, image.height)
        val scaled = if (side > ARTWORK_SIZE) {
            val scale = ARTWORK_SIZE.toFloat() / side
            Bitmap.createScaledBitmap(
                image,
                (image.width * scale).roundToInt().coerceAtLeast(1),
                (image.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            image
        }
        ByteArrayOutputStream().use { bytes ->
            if (scaled.compress(Bitmap.CompressFormat.JPEG, 85, bytes)) bytes.toByteArray() else null
        }
    }.getOrNull()

    private fun artworkUri(metadata: MediaMetadata): Uri? = metadata.description.iconUri
        ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.let(Uri::parse)
        ?: metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)?.let(Uri::parse)

    private fun loadArtwork(uri: Uri?): Bitmap? {
        if (uri?.scheme != "content") return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = Integer.highestOneBit((largest / ARTWORK_SIZE).coerceAtLeast(1))
        }
        return app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    @Synchronized
    fun command(source: String, command: AirPlayMediaCommand) {
        val controller = player?.takeIf { app.hasCastMediaAccess() } ?: return
        val state = controller.playbackState ?: return
        if (command.action !in supportedMediaActions(state.actions)) return
        val now = SystemClock.elapsedRealtime()
        if (command == lastRemote && source != lastReceiver && now - lastRemoteAt < DUPLICATE_WINDOW_MS) return
        lastRemote = command
        lastReceiver = source
        lastRemoteAt = now
        runCatching { dispatch(controller, state, command) }
    }

    private fun dispatch(controller: MediaController, state: PlaybackState, command: AirPlayMediaCommand) {
        val controls = controller.transportControls
        when (command.action) {
            MediaAction.PLAY -> controls.play()

            MediaAction.PAUSE -> controls.pause()

            MediaAction.TOGGLE -> toggle(controller, state)

            MediaAction.STOP -> controls.stop()

            MediaAction.NEXT -> controls.skipToNext()

            MediaAction.PREVIOUS -> controls.skipToPrevious()

            MediaAction.SEEK -> controls.seekTo(boundedPosition(controller, command.positionMs))

            MediaAction.SKIP_FORWARD -> controls.seekTo(
                boundedPosition(controller, state.position + command.positionMs),
            )

            MediaAction.SKIP_BACK -> controls.seekTo(
                boundedPosition(controller, state.position - command.positionMs),
            )
        }
    }

    private fun toggle(controller: MediaController, state: PlaybackState) {
        if (state.actions and PlaybackState.ACTION_PLAY_PAUSE != 0L) {
            controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            controller.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        } else if (state.state == PlaybackState.STATE_PLAYING) {
            controller.transportControls.pause()
        } else {
            controller.transportControls.play()
        }
    }

    private fun boundedPosition(controller: MediaController, position: Long): Long {
        val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        return position.coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }

    private fun Long?.orZero() = this ?: 0L

    private companion object {
        const val ARTWORK_SIZE = 480
        const val DUPLICATE_WINDOW_MS = 400L
    }
}

private fun supportedMediaActions(flags: Long): Set<MediaAction> = buildSet {
    if (flags and PlaybackState.ACTION_PLAY != 0L) add(MediaAction.PLAY)
    if (flags and PlaybackState.ACTION_PAUSE != 0L) add(MediaAction.PAUSE)
    if (flags and PlaybackState.ACTION_PLAY_PAUSE != 0L ||
        (contains(MediaAction.PLAY) && contains(MediaAction.PAUSE))
    ) {
        add(MediaAction.TOGGLE)
    }
    if (flags and PlaybackState.ACTION_STOP != 0L) add(MediaAction.STOP)
    if (flags and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) add(MediaAction.NEXT)
    if (flags and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) add(MediaAction.PREVIOUS)
    if (flags and PlaybackState.ACTION_SEEK_TO != 0L) {
        add(MediaAction.SEEK)
        add(MediaAction.SKIP_FORWARD)
        add(MediaAction.SKIP_BACK)
    }
}
