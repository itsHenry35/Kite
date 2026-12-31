package com.henry.kite

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.SessionState
import com.henry.kite.service.MirrorService
import com.henry.kite.service.startCast
import com.henry.kite.ui.DiscoveryScreen
import com.henry.kite.ui.components.ChoiceOption
import com.henry.kite.ui.components.PasswordDialog
import com.henry.kite.ui.components.PinDialog
import com.henry.kite.ui.components.SingleChoiceDialog
import com.henry.kite.ui.theme.KiteTheme
import com.henry.kite.vm.MirrorViewModel
import com.henry.kite.vm.PendingCast
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MirrorViewModel by viewModels()

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val pending = viewModel.pendingCast
        viewModel.pendingCast = null
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null || pending == null) {
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            startCast(
                context = this@MainActivity,
                receiver = pending.receiver,
                resultCode = result.resultCode,
                resultData = data,
                audioOnly = pending.audioOnly,
                videoOnly = pending.videoOnly,
            )
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { /* Discovery and notifications degrade rather than fail; no action needed. */ }

    // One-shot wiring of the whole screen: permission launchers, discovery,
    // dialogs and the cast/pairing state machine all attach here.
    @Suppress("LongMethod")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRuntimePermissions()

        setContent {
            KiteTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
                val pinRequest by viewModel.pinRequest.collectAsStateWithLifecycle()
                val passwordRequest by viewModel.passwordRequest.collectAsStateWithLifecycle()

                // Settings → Saved receivers can forget a receiver while this
                // screen sits in the back stack; refresh the badges on return.
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshPairedReceivers()
                }

                var audioOnlyTarget by remember { mutableStateOf<AirPlayReceiver?>(null) }

                DiscoveryScreen(
                    uiState = uiState,
                    sessionState = sessionState,
                    onStartMirroring = ::requestProjection,
                    onReceiverOptions = { audioOnlyTarget = it },
                    onStopMirroring = {
                        MirrorService.stop(this)
                        viewModel.onSessionEnded()
                    },
                    onOpenSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    },
                )

                audioOnlyTarget?.let { receiver ->
                    val options = listOf(
                        ChoiceOption(
                            PendingCast(receiver, audioOnly = false, videoOnly = false),
                            stringResource(R.string.receiver_action_mirror),
                        ),
                        ChoiceOption(
                            PendingCast(receiver, audioOnly = false, videoOnly = true),
                            stringResource(R.string.receiver_action_video_only),
                        ),
                        ChoiceOption(
                            PendingCast(receiver, audioOnly = true, videoOnly = false),
                            stringResource(R.string.receiver_action_audio_only),
                        ),
                    )
                    SingleChoiceDialog(
                        title = receiver.name,
                        options = options,
                        selected = null,
                        onSelect = { requestProjection(it.receiver, it.audioOnly, it.videoOnly) },
                        onDismiss = { audioOnlyTarget = null },
                    )
                }

                pinRequest?.let { receiver ->
                    PinDialog(
                        receiverName = receiver.name,
                        onSubmit = viewModel::submitPin,
                        onDismiss = viewModel::cancelPin,
                    )
                }

                passwordRequest?.let { receiver ->
                    PasswordDialog(
                        receiverName = receiver.name,
                        onSubmit = viewModel::submitPassword,
                        onDismiss = viewModel::cancelPassword,
                    )
                }
            }
        }
    }

    /**
     * Asks for screen capture consent. Android requires a fresh grant every time;
     * the token cannot be cached across sessions.
     */
    private fun requestProjection(receiver: AirPlayReceiver, audioOnly: Boolean = false, videoOnly: Boolean = false) {
        if (viewModel.sessionState.value !is SessionState.Idle &&
            viewModel.sessionState.value !is SessionState.Failed
        ) {
            return // A session is already running.
        }
        viewModel.pendingCast = PendingCast(receiver, audioOnly, videoOnly)
        val manager = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun requestRuntimePermissions() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                // Without this, mDNS returns nothing on Android 13+.
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // BLE beacon discovery (mDNS-blocked networks).
                add(Manifest.permission.BLUETOOTH_SCAN)
            } else {
                // Pre-31 BLE scan results are gated on location.
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            // Playback capture rides on the projection grant but is still an
            // AudioRecord, so without this the audio stream stays silent.
            add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }
}
