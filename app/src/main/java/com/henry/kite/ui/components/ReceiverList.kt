package com.henry.kite.ui.components

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.service.castsAudioOnly

/**
 * The receiver rows, rendered identically wherever a receiver list appears: the
 * main screen and the Quick Settings picker both call this inside their own
 * LazyColumn, so the two entry points cannot drift apart in behaviour or looks.
 *
 * @param pairedIds stableIds with stored credentials; drives the "paired" badge.
 * @param enabled false while a session is mid-flight — every row turns inert.
 * @param onSelect tap action.
 * @param onOptions cast mode picker for mirroring receivers with an audio service.
 * @param showAvatar false in the Quick Settings picker, where the rows stay
 *   compact without the leading avatar.
 */
fun LazyListScope.receiverItems(
    receivers: List<AirPlayReceiver>,
    pairedIds: Set<String>,
    enabled: Boolean,
    onSelect: (AirPlayReceiver) -> Unit,
    onOptions: ((AirPlayReceiver) -> Unit)? = null,
    showAvatar: Boolean = true,
    activeReceiver: AirPlayReceiver? = null,
) {
    items(
        items = receivers,
        // Two receivers can advertise the same `deviceid` (both 爱思投屏 and
        // UxPlay fake AppleTV3,2 with the same MAC), so key on the network
        // endpoint, which is unique.
        key = { "${it.address.hostAddress}:${it.port}" },
    ) { receiver ->
        val options = onOptions?.takeIf { enabled && receiver.hasAudioOnlyService && receiver.supportsMirroring }
        ReceiverCard(
            receiver = receiver,
            isPaired = receiver.stableId in pairedIds,
            enabled = enabled && (receiver.supportsMirroring || receiver.castsAudioOnly),
            onClick = { onSelect(receiver) },
            onOptions = options?.let { open -> { open(receiver) } },
            showAvatar = showAvatar,
            isActive = receiver == activeReceiver,
        )
    }
}
