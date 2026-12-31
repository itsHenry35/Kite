package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * A titled group of connected Material list items.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLargeEmphasized,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 12.dp).semantics { heading() },
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            content = content,
        )
    }
}

/**
 * A settings row can display a current value and open a picker or another screen.
 */
@Composable
fun SettingsRow(
    title: String,
    summary: String? = null,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
    shapes: ListItemShapes = ListItemDefaults.segmentedShapes(0, 1),
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val summaryBelowTitle = maxWidth < 320.dp * LocalDensity.current.fontScale
        val support = if (supporting != null || (summary != null && summaryBelowTitle)) {
            @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (summaryBelowTitle && summary != null) SettingsRowValue(summary)
                    if (supporting != null) Text(supporting)
                }
            }
        } else {
            null
        }
        val valueWidth = maxWidth / 3
        val value = summary?.takeUnless { summaryBelowTitle }?.let { valueText ->
            @Composable { SettingsRowValue(valueText, Modifier.widthIn(max = valueWidth), TextAlign.End) }
        }
        val colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        if (onClick != null) {
            SegmentedListItem(
                onClick = onClick,
                shapes = shapes,
                colors = colors,
                supportingContent = support,
                trailingContent = value,
                verticalAlignment = Alignment.CenterVertically,
            ) { SettingsRowTitle(title) }
        } else {
            SegmentedListItem(
                shapes = shapes,
                colors = colors,
                supportingContent = support,
                trailingContent = value,
                verticalAlignment = Alignment.CenterVertically,
            ) { SettingsRowTitle(title) }
        }
    }
}

@Composable
private fun SettingsRowValue(value: String, modifier: Modifier = Modifier, alignment: TextAlign = TextAlign.Start) {
    Text(
        text = value,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = alignment,
        modifier = modifier,
    )
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    supporting: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    shapes: ListItemShapes = ListItemDefaults.segmentedShapes(0, 1),
) {
    val colors = MaterialTheme.colorScheme
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = Modifier.semantics { role = Role.Switch },
        // The trailing Switch owns the on/off state. Keep the enclosing row in its group shape.
        shapes = shapes.copy(selectedShape = shapes.shape),
        colors = ListItemDefaults.segmentedColors(
            containerColor = colors.surfaceContainer,
            selectedContainerColor = colors.surfaceContainer,
            selectedContentColor = colors.onSurface,
            selectedSupportingContentColor = colors.onSurfaceVariant,
        ),
        supportingContent = { Text(supporting) },
        trailingContent = { Switch(checked, onCheckedChange = null) },
        verticalAlignment = Alignment.CenterVertically,
    ) { SettingsRowTitle(title) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsRowTitle(title: String) {
    Text(title, style = MaterialTheme.typography.bodyLargeEmphasized)
}
