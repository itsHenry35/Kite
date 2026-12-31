package com.henry.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henry.kite.R
import com.henry.kite.airplay.discovery.AirPlayReceiver
import com.henry.kite.airplay.session.SessionState
import com.henry.kite.airplay.session.activeReceiver
import com.henry.kite.service.MirrorController
import com.henry.kite.ui.components.KiteIconButton
import com.henry.kite.ui.components.MultiroomPanel
import com.henry.kite.ui.components.StatusPanel
import com.henry.kite.ui.components.receiverItems
import com.henry.kite.vm.DiscoveryUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DiscoveryScreen(
    uiState: DiscoveryUiState,
    sessionState: SessionState,
    onStartMirroring: (AirPlayReceiver) -> Unit,
    onReceiverOptions: (AirPlayReceiver) -> Unit,
    onStopMirroring: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val multiroom by MirrorController.multiroom.collectAsStateWithLifecycle()

    // Any non-idle, non-failed state means a session is mid-flight.
    val isBusy = sessionState !is SessionState.Idle && sessionState !is SessionState.Failed

    // The receiver of a running session sorts to the top: returning to the app
    // mid-cast, the thing the user is connected to is the first thing they see.
    val sessionReceiver = sessionState.activeReceiver
    val activeReceiver = remember(uiState.receivers, sessionReceiver) {
        sessionReceiver?.let { current ->
            uiState.receivers.firstOrNull {
                it.address == current.address && (it.port == current.port || it.raopPort == current.port)
            } ?: uiState.receivers.singleOrNull { it.stableId == current.stableId }
        }
    }
    val orderedReceivers = remember(uiState.receivers, activeReceiver) {
        if (activeReceiver == null) {
            uiState.receivers
        } else {
            uiState.receivers.sortedByDescending { it == activeReceiver }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.discovery_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    KiteIconButton(Icons.Outlined.Settings, stringResource(R.string.settings_open), onOpenSettings)
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            if (isBusy) StopCastBar(onStopMirroring)
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Box(
            Modifier.fillMaxSize()
                .padding(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
                .consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            ) {
                if (sessionState !is SessionState.Idle) {
                    item(key = "session") {
                        StatusPanel(
                            state = sessionState,
                            modifier = Modifier.padding(bottom = 12.dp),
                        ) {
                            multiroom?.let { group ->
                                MultiroomPanel(
                                    group = group,
                                    available = orderedReceivers,
                                    isMirroring = sessionState is SessionState.Mirroring,
                                )
                            }
                        }
                    }
                }

                item(key = "receiver-description") {
                    Text(
                        text = stringResource(R.string.discovery_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                    )
                }

                receiverItems(
                    receivers = orderedReceivers,
                    pairedIds = uiState.pairedIds,
                    enabled = !isBusy,
                    onSelect = onStartMirroring,
                    onOptions = onReceiverOptions,
                    activeReceiver = activeReceiver,
                )

                if (uiState.receivers.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            isSearching = uiState.isSearching,
                            error = uiState.discoveryError,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(isSearching: Boolean, error: String?) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp, start = 24.dp, end = 24.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.WifiFind,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.height(48.dp),
        )
        Text(
            text = when {
                error != null -> error
                isSearching -> stringResource(R.string.discovery_searching)
                else -> stringResource(R.string.discovery_empty_title)
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (error == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!isSearching || error != null) {
            Text(
                text = stringResource(R.string.discovery_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StopCastBar(onStopMirroring: () -> Unit) {
    val buttonHeight = ButtonDefaults.MediumContainerHeight
    Surface(color = MaterialTheme.colorScheme.surface) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                )
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Button(
                onClick = onStopMirroring,
                shapes = ButtonDefaults.shapesFor(buttonHeight),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                contentPadding = ButtonDefaults.contentPaddingFor(buttonHeight, hasStartIcon = true),
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = buttonHeight),
            ) {
                Icon(
                    imageVector = Icons.Outlined.StopCircle,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(buttonHeight)),
                )
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(buttonHeight)))
                Text(
                    text = stringResource(R.string.action_stop),
                    style = ButtonDefaults.textStyleFor(buttonHeight),
                )
            }
        }
    }
}
