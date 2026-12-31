package com.henry.kite.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.airplay.session.SessionState

@Composable
fun StatusPanel(state: SessionState, modifier: Modifier = Modifier, audioOutputs: @Composable () -> Unit = {}) {
    val isError = state is SessionState.Failed
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isError) colors.errorContainer else colors.secondaryContainer,
        contentColor = if (isError) colors.onErrorContainer else colors.onSecondaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusLeading(state.statusIndicator())
                Spacer(Modifier.size(16.dp))
                StatusText(state, Modifier.weight(1f))
            }
            if (!isError) audioOutputs()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusLeading(indicator: StatusIndicator) {
    when (indicator) {
        StatusIndicator.ACTIVE -> Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(12.dp).background(LocalContentColor.current, CircleShape))
        }

        StatusIndicator.FAILED -> Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
        )

        StatusIndicator.CONNECTING -> LoadingIndicator(
            color = LocalContentColor.current,
            modifier = Modifier.size(24.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusText(state: SessionState, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val title = when (state) {
            is SessionState.Idle -> ""
            is SessionState.Connecting -> stringResource(R.string.state_connecting)
            is SessionState.AwaitingPin -> stringResource(R.string.state_pairing)
            is SessionState.AwaitingPassword -> stringResource(R.string.state_password_required)
            is SessionState.Pairing -> stringResource(R.string.state_pairing)
            is SessionState.SettingUp -> stringResource(R.string.state_setting_up)
            is SessionState.Mirroring -> stringResource(R.string.state_mirroring)
            is SessionState.StreamingAudio -> stringResource(R.string.state_streaming_audio)
            is SessionState.Failed -> stringResource(R.string.error_title)
        }
        Text(
            text = title,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleSmallEmphasized,
        )

        val detail = when (state) {
            is SessionState.Connecting -> state.receiver.name

            is SessionState.AwaitingPin -> state.receiver.name

            is SessionState.AwaitingPassword -> state.receiver.name

            is SessionState.Pairing -> state.receiver.name

            is SessionState.SettingUp -> state.receiver.name

            is SessionState.Mirroring -> stringResource(
                R.string.mirroring_resolution,
                state.width,
                state.height,
                state.frameRate,
            ) + "  ·  " + formatRate(state.kilobitsPerSecond)

            is SessionState.StreamingAudio -> if (state.kilobitsPerSecond > 0) {
                formatRate(state.kilobitsPerSecond)
            } else {
                ""
            }

            is SessionState.Failed -> if (state.requiresRepairing) {
                stringResource(R.string.error_repair_needed)
            } else {
                state.reason
            }

            SessionState.Idle -> ""
        }
        if (detail.isNotEmpty()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** kbps under 1 Mbps, Mbps above it, so the number stays short either way. */
@Composable
private fun formatRate(kilobitsPerSecond: Long): String = if (kilobitsPerSecond < 1_000) {
    stringResource(R.string.mirroring_rate_kbps, kilobitsPerSecond)
} else {
    stringResource(R.string.mirroring_rate_mbps, kilobitsPerSecond / 1000.0f)
}
