package com.henry.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.henry.kite.R
import com.henry.kite.ui.components.KiteDialog
import com.henry.kite.ui.components.KiteIconButton
import com.henry.kite.ui.components.KiteTextButton

/**
 * Settings → Saved receivers: every receiver with stored pairing material, with
 * a per-entry forget action behind a confirmation. The rows reuse the receiver
 * card's visual language — rounded surface, tonal avatar — so the screen reads
 * as part of the same app.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SavedReceiversScreen(receivers: List<SavedReceiver>, onForget: (SavedReceiver) -> Unit, onBack: () -> Unit) {
    var pendingForget by remember { mutableStateOf<SavedReceiver?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_saved_receivers),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    KiteIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), onBack)
                },
                scrollBehavior = scrollBehavior.takeIf { receivers.isNotEmpty() },
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Box(
            Modifier.fillMaxSize()
                .padding(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
                .consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (receivers.isEmpty()) {
                EmptyState(topPadding = padding.calculateTopPadding())
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxSize(),
                ) {
                    items(receivers, key = { it.stableId }) { receiver ->
                        SavedReceiverCard(receiver = receiver, onDelete = { pendingForget = receiver })
                    }
                }
            }
        }
    }

    pendingForget?.let { receiver ->
        val displayName = receiver.name ?: stringResource(R.string.saved_receivers_unknown)
        KiteDialog(
            onDismissRequest = { pendingForget = null },
            title = { Text(stringResource(R.string.saved_receivers_forget_title, displayName)) },
            text = { Text(stringResource(R.string.saved_receivers_forget_body)) },
            confirmButton = {
                KiteTextButton(
                    onClick = {
                        pendingForget = null
                        onForget(receiver)
                    },
                ) {
                    Text(stringResource(R.string.action_forget), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                KiteTextButton(onClick = { pendingForget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** One stored pairing, drawn like the receiver cards on the main screen. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SavedReceiverCard(receiver: SavedReceiver, onDelete: () -> Unit) {
    ListItem(
        modifier = Modifier.fillMaxWidth(),
        shapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.large),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = iconFor(receiver.name),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
        supportingContent = {
            Text(receiver.stableId, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = {
            KiteIconButton(Icons.Outlined.Delete, stringResource(R.string.action_forget), onDelete)
        },
    ) {
        Text(
            text = receiver.name ?: stringResource(R.string.saved_receivers_unknown),
            style = MaterialTheme.typography.titleMediumEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The same name-based hint the receiver cards use, minus the model field. */
private fun iconFor(name: String?): ImageVector = if (name?.contains("Mac", ignoreCase = true) == true) {
    Icons.Outlined.LaptopMac
} else {
    Icons.Outlined.Tv
}

@Composable
private fun EmptyState(topPadding: androidx.compose.ui.unit.Dp) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding + 64.dp, start = 24.dp, end = 24.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Cast,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.height(48.dp),
        )
        Text(
            text = stringResource(R.string.saved_receivers_empty),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}
