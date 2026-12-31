package com.henry.kite.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.airplay.session.AirPlayMediaCommand
import com.henry.kite.airplay.session.AirPlayNowPlaying
import com.henry.kite.airplay.session.MediaAction
import com.henry.kite.service.MirrorController

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CastPlaybackControls(state: AirPlayNowPlaying) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val cover = remember(state.track.artwork) {
                state.track.artwork?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }
            cover?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(52.dp).clip(MaterialTheme.shapes.small),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.track.title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = listOf(
                    state.track.artist,
                    state.track.album,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                if (detail.isNotEmpty()) {
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (state.durationMs > 0 && MediaAction.SEEK in state.actions) {
            PlaybackPositionSlider(state)
        }
        Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            KiteIconButton(
                icon = Icons.Outlined.SkipPrevious,
                label = stringResource(R.string.cast_media_previous),
                enabled = MediaAction.PREVIOUS in state.actions,
                onClick = { command(MediaAction.PREVIOUS) },
            )
            val playing = state.playbackRate != 0.0
            val direct = if (playing) MediaAction.PAUSE else MediaAction.PLAY
            val action = direct.takeIf { it in state.actions } ?: MediaAction.TOGGLE
            val label = stringResource(if (playing) R.string.cast_media_pause else R.string.cast_media_play)
            KiteTooltip(label) {
                FilledTonalIconButton(
                    enabled = action in state.actions,
                    onClick = { command(action) },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = label,
                    )
                }
            }
            KiteIconButton(
                icon = Icons.Outlined.SkipNext,
                label = stringResource(R.string.cast_media_next),
                enabled = MediaAction.NEXT in state.actions,
                onClick = { command(MediaAction.NEXT) },
            )
        }
    }
}

@Composable
private fun PlaybackPositionSlider(state: AirPlayNowPlaying) {
    val fraction = (state.positionMs.toDouble() / state.durationMs).toFloat().coerceIn(0f, 1f)
    var drag by remember(state.track) { mutableFloatStateOf(Float.NaN) }
    KiteSlider(
        label = stringResource(R.string.cast_media_position),
        value = if (drag.isNaN()) fraction else drag,
        valueRange = 0f..1f,
        onValueChange = { drag = it },
        onValueChangeFinished = {
            if (!drag.isNaN()) {
                val seek = (drag.toDouble() * state.durationMs).toLong()
                MirrorController.onMediaCommand?.invoke(AirPlayMediaCommand(MediaAction.SEEK, seek))
                drag = Float.NaN
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun command(action: MediaAction) {
    MirrorController.onMediaCommand?.invoke(AirPlayMediaCommand(action))
}
