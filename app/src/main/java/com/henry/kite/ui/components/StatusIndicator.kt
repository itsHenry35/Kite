package com.henry.kite.ui.components

import com.henry.kite.airplay.session.SessionState

internal enum class StatusIndicator { CONNECTING, ACTIVE, FAILED }

internal fun SessionState.statusIndicator(): StatusIndicator = when (this) {
    is SessionState.Mirroring, is SessionState.StreamingAudio -> StatusIndicator.ACTIVE
    is SessionState.Failed -> StatusIndicator.FAILED
    else -> StatusIndicator.CONNECTING
}
