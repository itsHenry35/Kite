package com.henry.kite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.henry.kite.R

/**
 * Picks one of several options.
 *
 * This is the pattern to reach for when the labels are too long for a segmented
 * button, which the Material 3 spec caps at a handful of short options and
 * forbids truncating: the row stays one line and the choices get full width.
 */
@Composable
fun <T> SingleChoiceDialog(
    title: String,
    options: List<ChoiceOption<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    KiteDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                    .then(if (selected != null) Modifier.selectableGroup() else Modifier),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                options.forEachIndexed { index, option ->
                    val choose = {
                        onSelect(option.value)
                        onDismiss()
                    }
                    val shapes = ListItemDefaults.segmentedShapes(index, options.size)
                    if (selected == null) {
                        SegmentedListItem(onClick = choose, shapes = shapes) { Text(option.label) }
                    } else {
                        val isSelected = option.value == selected
                        SegmentedListItem(
                            selected = isSelected,
                            onClick = choose,
                            shapes = shapes,
                            trailingContent = { RadioButton(selected = isSelected, onClick = null) },
                        ) { Text(option.label) }
                    }
                }
            }
        },
        confirmButton = {
            KiteTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
