package com.henry.kite.service

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.henry.kite.KiteApplication
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.WifiNetworkResolver

/**
 * Starts a cast from an approved projection-consent result. Both the main
 * screen and the Quick Settings picker call this, so the two entry points
 * cannot drift in which settings or cast mode they use.
 *
 * The stored settings are read here rather than kept as a StateFlow: neither
 * caller collects that flow, so a cached `value` would stay at defaults and
 * silently ignore whatever the settings screen just changed.
 */
suspend fun startCast(
    context: Context,
    receiver: AirPlayReceiver,
    resultCode: Int,
    resultData: Intent,
    audioOnly: Boolean = false,
    videoOnly: Boolean = false,
) {
    val settings = (context.applicationContext as KiteApplication).settingsRepository.current()
    MirrorService.start(
        context = context,
        receiver = receiver,
        resultCode = resultCode,
        resultData = resultData,
        maxLongEdge = settings.quality.maxLongEdge,
        frameRate = settings.frameRate.fps,
        bitRate = settings.bitRateBps(),
        audioOnly = audioOnly,
        videoOnly = videoOnly,
        ignoreReceiverResolutionLimit = settings.ignoreReceiverResolutionLimit,
    )
}

internal fun Context.bindCastWifi(): Boolean = runCatching {
    val wifi = WifiNetworkResolver.find(applicationContext).network
    getSystemService(android.net.ConnectivityManager::class.java).bindProcessToNetwork(wifi)
    wifi != null
}.getOrDefault(false)

internal fun Intent.projectionResult(extra: String): Intent? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return getParcelableExtra(extra, Intent::class.java)
    }
    @Suppress("DEPRECATION")
    return getParcelableExtra(extra)
}

internal fun MediaProjection.observeCastStop(current: () -> MediaProjection?, stop: () -> Unit) {
    registerCallback(
        object : MediaProjection.Callback() {
            override fun onStop() {
                if (current() === this@observeCastStop) stop()
            }
        },
        Handler(Looper.getMainLooper()),
    )
}
