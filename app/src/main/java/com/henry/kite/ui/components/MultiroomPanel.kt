package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.SpeakerGroup
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henry.kite.R
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.service.AUDIO_OUTPUT_VOLUME_RANGE
import com.henry.kite.service.MUTED_OUTPUT_VOLUME
import com.henry.kite.service.MirrorController
import com.henry.kite.service.MultiroomAudio
import com.henry.kite.service.adjustOutputVolumes
import kotlinx.coroutines.launch

@Composable
internal fun MultiroomPanel(group: MultiroomAudio, available: List<AirPlayReceiver>, isMirroring: Boolean) {
    val destinations by group.destinations.collectAsStateWithLifecycle()
    val observedPrimaryLevel by MirrorController.receiverVolume.collectAsStateWithLifecycle()
    val videoReceiver = group.videoReceiver
    val primaryLevel = observedPrimaryLevel.takeIf { group.carriesScreenAudio }
    var showOutputs by remember(group) { mutableStateOf(false) }
    val connected = destinations.filter { it.status == MultiroomAudio.Status.CONNECTED }
    val audibleNames = buildList {
        if (videoReceiver != null && group.carriesScreenAudio && primaryLevel?.isMuted != true) {
            add(videoReceiver.name)
        }
        connected.filter { it.volume != MUTED_OUTPUT_VOLUME }.forEach { add(it.receiver.name) }
    }
    val levels = buildMap {
        if (videoReceiver != null) {
            primaryLevel?.db?.takeIf { it in AUDIO_OUTPUT_VOLUME_RANGE }?.let { put(videoReceiver.stableId, it) }
        }
        connected.forEach { destination ->
            destination.volume?.takeIf { it in AUDIO_OUTPUT_VOLUME_RANGE }?.let {
                put(destination.receiver.stableId, it)
            }
        }
    }
    val adjustableCount = connected.count { it.volume != null } + if (primaryLevel != null) 1 else 0
    var balance by remember(group, levels.keys) { mutableStateOf<Map<String, Float>?>(null) }

    AudioOutputsEntry(
        outputName = audibleNames.firstOrNull() ?: videoReceiver?.name ?: destinations.firstOrNull()?.receiver?.name,
        additionalOutputs = (audibleNames.size - 1).coerceAtLeast(0),
        onClick = { showOutputs = true },
    )

    if (showOutputs) {
        AudioOutputsSheet(
            group = group,
            available = available,
            destinations = destinations,
            primaryLevel = primaryLevel,
            isMirroring = isMirroring,
            groupLevel = (levels.values.maxOrNull() ?: AUDIO_OUTPUT_VOLUME_RANGE.start).takeIf {
                adjustableCount > 1
            },
            groupVolumeEnabled = levels.isNotEmpty(),
            onGroupVolumeChange = { master ->
                // Keep the original proportions when volume is turned all the way down.
                val reference = balance ?: levels.also { balance = it }
                val adjusted = adjustOutputVolumes(reference, master)
                videoReceiver?.let { adjusted[it.stableId] }?.let(MirrorController::setReceiverVolume)
                connected.forEach { destination ->
                    adjusted[destination.receiver.stableId]?.let { group.setLevel(destination.receiver, it) }
                }
            },
            onOutputVolumeChange = { receiver, db ->
                balance = null
                if (receiver.stableId == videoReceiver?.stableId) {
                    MirrorController.setReceiverVolume(db)
                } else {
                    group.setLevel(receiver, db)
                }
            },
            onDismiss = { showOutputs = false },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioOutputsEntry(outputName: String?, additionalOutputs: Int, onClick: () -> Unit) {
    val contentColor = LocalContentColor.current
    ListItem(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.small),
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = contentColor,
            leadingContentColor = contentColor,
            trailingContentColor = contentColor,
        ),
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        leadingContent = {
            Icon(Icons.Outlined.SpeakerGroup, contentDescription = null, modifier = Modifier.size(20.dp))
        },
        trailingContent = {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.audio_outputs), style = MaterialTheme.typography.labelLargeEmphasized)
            if (outputName != null) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = outputName,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (additionalOutputs > 0) {
                        Text(
                            stringResource(R.string.multiroom_more_outputs, additionalOutputs),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AudioOutputsSheet(
    group: MultiroomAudio,
    available: List<AirPlayReceiver>,
    destinations: List<MultiroomAudio.Destination>,
    primaryLevel: MirrorController.ReceiverLevel?,
    isMirroring: Boolean,
    groupLevel: Float?,
    groupVolumeEnabled: Boolean,
    onGroupVolumeChange: (Float) -> Unit,
    onOutputVolumeChange: (AirPlayReceiver, Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val destinationsById = destinations.associateBy { it.receiver.stableId }
    val receivers = (available.filter(group::canAdd) + destinations.map { it.receiver })
        .distinctBy { it.stableId }
        .sortedWith(compareBy<AirPlayReceiver> { it.name.lowercase() }.thenBy { it.stableId })
    val scope = rememberCoroutineScope()
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val nowPlaying by MirrorController.nowPlaying.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.audio_outputs),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            KiteIconButton(
                icon = Icons.Outlined.Close,
                label = stringResource(R.string.action_close),
                onClick = {
                    scope.launch {
                        sheet.hide()
                        if (!sheet.isVisible) onDismiss()
                    }
                },
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (groupLevel != null) {
                item(key = "group-volume") {
                    Column(Modifier.padding(horizontal = 4.dp)) {
                        val label = stringResource(R.string.multiroom_group_volume)
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        OutputVolumeSlider(label, groupLevel, onGroupVolumeChange, enabled = groupVolumeEnabled)
                    }
                }
            }
            group.videoReceiver?.let { screen ->
                item(key = "screen-output") {
                    PrimaryOutputRow(
                        receiver = screen,
                        level = primaryLevel,
                        videoOnly = !group.carriesScreenAudio,
                        isMirroring = isMirroring,
                        onSetLevel = { onOutputVolumeChange(screen, it) },
                    )
                }
            }
            items(receivers, key = { "output:${it.stableId}" }) { receiver ->
                val destination = destinationsById[receiver.stableId]
                DestinationRow(
                    receiver = receiver,
                    destination = destination,
                    onToggle = { selected -> if (selected) group.add(receiver) else group.remove(receiver) },
                    onMute = { group.toggleMute(receiver) },
                    onSetLevel = { onOutputVolumeChange(receiver, it) },
                )
            }
            if (receivers.isEmpty()) {
                item(key = "no-other-outputs") {
                    Text(
                        text = stringResource(R.string.multiroom_no_receivers),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
            }
            nowPlaying?.let { playback ->
                item(key = "now-playing") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider()
                        CastPlaybackControls(playback)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PrimaryOutputRow(
    receiver: AirPlayReceiver,
    level: MirrorController.ReceiverLevel?,
    videoOnly: Boolean,
    isMirroring: Boolean,
    onSetLevel: (Float) -> Unit,
) {
    val status = when {
        videoOnly -> R.string.multiroom_screen_only
        isMirroring -> R.string.state_mirroring
        else -> R.string.state_streaming_audio
    }
    Column {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            contentPadding = OutputRowPadding,
            leadingContent = {
                Icon(
                    imageVector = if (isMirroring) Icons.Outlined.Tv else Icons.Outlined.Speaker,
                    contentDescription = null,
                )
            },
            supportingContent = { Text(stringResource(status)) },
        ) { OutputTitle(receiver.name) }
        if (level != null) {
            OutputVolumeControls(receiver, level.db, level.isMuted, MirrorController::toggleReceiverMute, onSetLevel)
        }
    }
}

@Composable
private fun DestinationRow(
    receiver: AirPlayReceiver,
    destination: MultiroomAudio.Destination?,
    onToggle: (Boolean) -> Unit,
    onMute: () -> Unit,
    onSetLevel: (Float) -> Unit,
) {
    val status = destination?.status
    val connected = status == MultiroomAudio.Status.CONNECTED
    val checked = connected || status == MultiroomAudio.Status.CONNECTING
    val adjustable = destination?.canAdjustVolume == true
    val level = destination?.volume
    val statusLabel = when (status) {
        MultiroomAudio.Status.CONNECTING -> R.string.multiroom_connecting
        MultiroomAudio.Status.CONNECTED -> if (adjustable && level == null) R.string.receiver_volume_unknown else null
        MultiroomAudio.Status.FAILED -> R.string.multiroom_failed
        null -> null
    }
    Column {
        ListItem(
            checked = checked,
            onCheckedChange = onToggle,
            colors = ListItemDefaults.colors(
                containerColor = Color.Transparent,
                selectedContainerColor = Color.Transparent,
                selectedContentColor = MaterialTheme.colorScheme.onSurface,
                selectedSupportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
            contentPadding = OutputRowPadding,
            leadingContent = { Icon(Icons.Outlined.Speaker, contentDescription = null) },
            supportingContent = statusLabel?.let {
                { Text(stringResource(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
            trailingContent = { OutputStatusIcon(status) },
        ) { OutputTitle(receiver.name) }
        if (adjustable) {
            OutputVolumeControls(receiver, level, level == MUTED_OUTPUT_VOLUME, onMute, onSetLevel)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OutputTitle(title: String) {
    Text(title, style = MaterialTheme.typography.bodyLargeEmphasized)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OutputVolumeControls(
    receiver: AirPlayReceiver,
    level: Float?,
    muted: Boolean,
    onToggle: () -> Unit,
    onSetLevel: (Float) -> Unit,
) {
    Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        KiteTooltip(stringResource(if (muted) R.string.multiroom_unmute else R.string.multiroom_mute)) {
            IconToggleButton(
                checked = muted,
                onCheckedChange = { onToggle() },
                shapes = IconButtonDefaults.toggleableShapes(),
            ) {
                Icon(
                    imageVector = if (muted) {
                        Icons.AutoMirrored.Outlined.VolumeOff
                    } else {
                        Icons.AutoMirrored.Outlined.VolumeUp
                    },
                    contentDescription = stringResource(R.string.multiroom_mute),
                )
            }
        }
        OutputVolumeSlider(outputVolumeLabel(receiver), level, onSetLevel, Modifier.weight(1f))
    }
}

@Composable
private fun OutputStatusIcon(status: MultiroomAudio.Status?) {
    when (status) {
        MultiroomAudio.Status.CONNECTING -> CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
        )

        MultiroomAudio.Status.CONNECTED -> Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )

        MultiroomAudio.Status.FAILED -> Icon(
            Icons.Outlined.Replay,
            contentDescription = stringResource(R.string.action_retry),
        )

        null -> Icon(Icons.Outlined.AddCircleOutline, contentDescription = null)
    }
}

private val OutputRowPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)

@Composable
private fun OutputVolumeSlider(
    label: String,
    level: Float?,
    onSetLevel: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var selection by remember(level) { mutableStateOf<Float?>(null) }
    val position = level?.coerceIn(AUDIO_OUTPUT_VOLUME_RANGE)
    KiteSlider(
        label = label,
        value = selection ?: position,
        valueRange = AUDIO_OUTPUT_VOLUME_RANGE,
        onValueChange = { selection = it },
        onValueChangeFinished = {
            onSetLevel(selection ?: position ?: AUDIO_OUTPUT_VOLUME_RANGE.start)
            selection = null
        },
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
    )
}

@Composable
private fun outputVolumeLabel(receiver: AirPlayReceiver) =
    "${receiver.name} · ${stringResource(R.string.receiver_volume)}"
