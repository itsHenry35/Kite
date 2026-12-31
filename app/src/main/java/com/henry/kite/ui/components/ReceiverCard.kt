package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.discovery.PairingPath
import com.henry.kite.service.castsAudioOnly

/** One receiver, with Material's selected and pressed shapes. */
@Composable
fun ReceiverCard(
    receiver: AirPlayReceiver,
    isPaired: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOptions: (() -> Unit)? = null,
    /** false drops the leading icon for the compact Quick Settings picker. */
    showAvatar: Boolean = true,
    isActive: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val surface = colors.surfaceContainerHigh
    val shape = RoundedCornerShape(20.dp)
    ListItem(
        onClick = onClick,
        onLongClick = onOptions,
        onLongClickLabel = onOptions?.let { stringResource(R.string.receiver_cast_options) },
        modifier = modifier.fillMaxWidth().semantics { if (isActive) selected = true },
        enabled = enabled,
        shapes = ListItemDefaults.shapes(shape = shape),
        colors = ListItemDefaults.colors(
            containerColor = surface,
            disabledContainerColor = surface,
            disabledContentColor = colors.onSurface,
            disabledSupportingContentColor = colors.onSurfaceVariant,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        leadingContent = if (showAvatar) {
            { ReceiverIcon(receiver, isPaired) }
        } else {
            null
        },
        supportingContent = {
            Text(
                text = receiver.subtitle(),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = { ReceiverBadges(isPaired, isActive, enabled, onOptions) },
    ) {
        Text(
            text = receiver.name,
            style = MaterialTheme.typography.titleMediumEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReceiverIcon(receiver: AirPlayReceiver, isPaired: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isPaired) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (isPaired) colors.onPrimaryContainer else colors.onSurfaceVariant,
        modifier = Modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(imageVector = receiverIcon(receiver), contentDescription = null)
        }
    }
}

@Composable
private fun ReceiverBadges(isPaired: Boolean, isActive: Boolean, enabled: Boolean, onOptions: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isPaired) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = stringResource(R.string.receiver_paired),
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (onOptions != null) {
            KiteIconButton(Icons.Outlined.MoreVert, stringResource(R.string.receiver_cast_options), onOptions)
        } else {
            Icon(
                imageVector = if (isActive) Icons.Outlined.CastConnected else Icons.Outlined.Cast,
                contentDescription = if (isActive) stringResource(R.string.multiroom_connected) else null,
                tint = when {
                    isActive -> colors.primary
                    enabled -> colors.onSurfaceVariant
                    else -> colors.outlineVariant
                },
            )
        }
    }
}

/** Best-fit glyph from the advertised model: Macs read as laptops, everything
 *  else that mirrors reads as the generic receiver screen. */
private fun receiverIcon(receiver: AirPlayReceiver): ImageVector = when {
    receiver.castsAudioOnly -> Icons.Outlined.Speaker
    receiver.model?.startsWith("Mac") == true -> Icons.Outlined.LaptopMac
    else -> Icons.Outlined.Tv
}

/** Model plus whatever caveat matters most for this receiver. */
@Composable
private fun AirPlayReceiver.subtitle(): String = when {
    castsAudioOnly -> stringResource(R.string.receiver_audio_only)
    !supportsMirroring -> stringResource(R.string.receiver_no_mirroring)
    pairingPath == PairingPath.LEGACY -> stringResource(R.string.receiver_legacy_pairing)
    else -> displayModel
}
