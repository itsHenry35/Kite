package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.henry.kite.R
import com.henry.kite.update.UpdateState
import com.henry.kite.update.UpdateViewModel

@Composable
internal fun UpdateSettings(model: UpdateViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.resumeInstall(context) }

    SettingsRow(title = stringResource(R.string.update_check), onClick = model::check)
    val phase = state
    if (phase != UpdateState.Idle) {
        UpdateDialog(phase, model::dismiss, model::download) { model.install(context) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdateDialog(state: UpdateState, onDismiss: () -> Unit, onDownload: () -> Unit, onInstall: () -> Unit) {
    val title = when (state) {
        UpdateState.Checking -> R.string.update_checking
        is UpdateState.Available -> R.string.update_available
        is UpdateState.Downloading -> R.string.update_downloading
        is UpdateState.Ready -> R.string.update_ready
        else -> R.string.update_check
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                UpdateDetails(state)
            }
        },
        dismissButton = {
            when (state) {
                is UpdateState.Available, is UpdateState.Ready, is UpdateState.Downloading, UpdateState.Checking ->
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }

                else -> Unit
            }
        },
        confirmButton = {
            when (state) {
                is UpdateState.Available -> Button(onClick = onDownload, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.update_download))
                }

                is UpdateState.Ready -> Button(onClick = onInstall, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.update_install))
                }

                UpdateState.Current, is UpdateState.Failed -> TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_ok))
                }

                else -> Unit
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UpdateDetails(state: UpdateState) {
    when (state) {
        UpdateState.Idle -> Unit

        UpdateState.Checking -> LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())

        UpdateState.Current -> Text(stringResource(R.string.update_current))

        is UpdateState.Available -> Text(stringResource(R.string.update_version, state.release.version.toString()))

        is UpdateState.Downloading -> {
            LinearWavyProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_progress, state.progress))
        }

        is UpdateState.Ready -> if (state.waitingForPermission) {
            Text(stringResource(R.string.update_permission))
        } else {
            Text(stringResource(R.string.update_confirm_install))
        }

        is UpdateState.Failed -> Text(stringResource(state.message))
    }
}
