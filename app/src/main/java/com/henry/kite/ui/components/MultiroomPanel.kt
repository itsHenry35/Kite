package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henry.kite.R
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.service.MirrorController
import com.henry.kite.service.MultiroomAudio

@Composable
internal fun MultiroomPanel(group: MultiroomAudio, available: List<AirPlayReceiver>) {
    val destinations by group.destinations.collectAsStateWithLifecycle()
    val primaryVolume by MirrorController.receiverVolume.collectAsStateWithLifecycle()
    var selecting by remember(group) { mutableStateOf(false) }
    var lastPrimaryLevel by remember(group) { mutableFloatStateOf(-20f) }
    LaunchedEffect(primaryVolume) {
        primaryVolume?.takeIf { it in -30f..0f }?.let { lastPrimaryLevel = it }
    }

    TextButton(onClick = { selecting = true }) { Text(stringResource(R.string.audio_outputs)) }

    if (selecting) {
        val selected = destinations.associateBy { it.receiver.stableId }
        val receivers = (available.filter(group::canAdd) + destinations.map { it.receiver })
            .distinctBy { it.stableId }
        AlertDialog(
            onDismissRequest = { selecting = false },
            title = { Text(stringResource(R.string.audio_outputs)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    primaryVolume?.let { volume ->
                        item {
                            OutputRow(group.primary.name, volume != MUTED_DB) { checked ->
                                MirrorController.setReceiverVolume(if (checked) lastPrimaryLevel else MUTED_DB)
                            }
                        }
                    }
                    if (receivers.isEmpty()) {
                        item { Text(stringResource(R.string.multiroom_no_receivers)) }
                    }
                    items(receivers, key = { it.stableId }) { receiver ->
                        DestinationRow(group, receiver, selected[receiver.stableId])
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { selecting = false },
                ) { Text(stringResource(R.string.action_ok)) }
            },
        )
    }
}

@Composable
private fun DestinationRow(group: MultiroomAudio, receiver: AirPlayReceiver, destination: MultiroomAudio.Destination?) {
    val status = when (destination?.status) {
        MultiroomAudio.Status.CONNECTING -> R.string.multiroom_connecting
        MultiroomAudio.Status.PLAYING -> R.string.multiroom_playing
        MultiroomAudio.Status.FAILED -> R.string.multiroom_failed
        null -> null
    }
    Column {
        OutputRow(receiver.name, destination != null && destination.status != MultiroomAudio.Status.FAILED, status) {
            group.remove(receiver)
            if (it) group.add(receiver)
        }
        destination?.volume?.let { volume ->
            var level by remember(volume) { mutableFloatStateOf(volume.coerceIn(-30f, 0f)) }
            Slider(
                value = level,
                valueRange = -30f..0f,
                onValueChange = { level = it },
                onValueChangeFinished = { group.setLevel(receiver, level) },
            )
        }
    }
}

@Composable
private fun OutputRow(name: String, checked: Boolean, status: Int? = null, toggle: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = status?.let { resource -> { Text(stringResource(resource)) } },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = toggle),
    )
}

private const val MUTED_DB = -144f
