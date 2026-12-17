package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.BingoFormat

/**
 * Dialog allowing the administrator to assign one or more preset/custom winning patterns
 * to the current game (strictly filtered to the game's 75-Ball or 90-Ball format).
 */
@Composable
fun GamePatternsDialog(
    format: BingoFormat,
    availablePatterns: List<WinningPatternEntity>,
    activePatternIds: Set<String>,
    onDismiss: () -> Unit,
    onSaveActivePatterns: (List<String>) -> Unit,
    onCreateCustomPatternClick: () -> Unit,
    onDeleteCustomPattern: (String) -> Unit
) {
    var selectedIds by remember(activePatternIds) { mutableStateOf(activePatternIds) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(R.string.dialog_patterns_title))
                Text(
                    text = "${format.label} • Select one or more patterns",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availablePatterns.forEach { pattern ->
                    val checked = pattern.patternId in selectedIds
                    Surface(
                        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(
                            1.dp,
                            if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedIds = if (checked) {
                                    selectedIds - pattern.patternId
                                } else {
                                    selectedIds + pattern.patternId
                                }
                            }
                            .testTag("pattern_row_${pattern.patternId}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isNowChecked ->
                                    selectedIds = if (isNowChecked) {
                                        selectedIds + pattern.patternId
                                    } else {
                                        selectedIds - pattern.patternId
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pattern.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (pattern.isPreset) stringResource(R.string.label_preset_pattern) else stringResource(R.string.label_custom_pattern),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!pattern.isPreset) {
                                IconButton(
                                    onClick = { onDeleteCustomPattern(pattern.patternId) },
                                    modifier = Modifier.testTag("delete_pattern_${pattern.patternId}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = stringResource(R.string.cd_delete_pattern),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                OutlinedButton(
                    onClick = onCreateCustomPatternClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("open_custom_pattern_editor_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_new_custom_pattern))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSaveActivePatterns(selectedIds.toList()) },
                enabled = selectedIds.isNotEmpty(),
                modifier = Modifier.testTag("save_game_patterns_button")
            ) {
                Text(stringResource(R.string.action_apply_patterns))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/**
 * Visual custom pattern editor:
 * - 75-Ball: interactive 5x5 B-I-N-G-O grid where tapping cells toggles required positions.
 * - 90-Ball: interactive 3-row ticket selector (Top, Middle, Bottom).
 */
@Composable
fun CustomPatternEditorDialog(
    format: BingoFormat,
    onDismiss: () -> Unit,
    onSave75Pattern: (name: String, mask5x5: List<List<Int>>) -> Unit,
    onSave90Pattern: (name: String, requiredRows: List<Int>) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }

    // 75-Ball 25-cell toggle state (index = r * 5 + c)
    val cells75 = remember {
        mutableStateListOf<Boolean>().apply {
            repeat(25) { idx -> add(idx == 12) } // Center FREE cell pre-selected
        }
    }

    // 90-Ball 3-row toggle state
    val rows90 = remember {
        mutableStateListOf(true, false, true)
    }

    val nonFree75Count = (0 until 25).count { it != 12 && cells75[it] }
    val selected90Rows = (0 until 3).filter { rows90[it] }
    val canSave = name.trim().length in 2..36 && when (format) {
        BingoFormat.BALL_75 -> nonFree75Count >= 2
        BingoFormat.BALL_90 -> selected90Rows.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("${stringResource(R.string.dialog_custom_pattern_title)} (${format.label})")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 36) name = it },
                    label = { Text(stringResource(R.string.label_pattern_name)) },
                    placeholder = {
                        Text(if (format == BingoFormat.BALL_75) "e.g. Postage Stamp" else "e.g. Top & Bottom")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("custom_pattern_name_input")
                )

                if (format == BingoFormat.BALL_75) {
                    Text(
                        text = stringResource(R.string.hint_pattern_editor_75, nonFree75Count),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val headers = listOf("B", "I", "N", "G", "O")
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            headers.forEach { h ->
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = h,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        for (r in 0 until 5) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (c in 0 until 5) {
                                    val idx = r * 5 + c
                                    val isCenter = r == 2 && c == 2
                                    val selected = cells75[idx]
                                    Surface(
                                        color = when {
                                            isCenter -> MaterialTheme.colorScheme.primaryContainer
                                            selected -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        shape = MaterialTheme.shapes.small,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected || isCenter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .semantics {
                                                contentDescription = if (isCenter) {
                                                    "Center free space"
                                                } else {
                                                    "Row ${r + 1} column ${c + 1}, ${if (selected) "selected" else "unselected"}"
                                                }
                                            }
                                            .clickable(enabled = !isCenter) {
                                                cells75[idx] = !cells75[idx]
                                            }
                                            .testTag("pattern_cell_${r}_${c}")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = if (isCenter) "FREE" else if (selected) "ON" else "",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                color = when {
                                                    isCenter -> MaterialTheme.colorScheme.onPrimaryContainer
                                                    selected -> MaterialTheme.colorScheme.onPrimary
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                for (i in 0 until 25) cells75[i] = (i == 12)
                            }
                        ) {
                            Text(stringResource(R.string.action_clear_grid))
                        }
                        TextButton(
                            onClick = {
                                for (r in 0 until 5) {
                                    for (c in 0 until 5) {
                                        cells75[r * 5 + c] = (r == 0 || r == 4 || c == 0 || c == 4 || (r == 2 && c == 2))
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(R.string.action_frame_preset))
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.hint_pattern_editor_90),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val rowLabels = listOf("Top Row", "Middle Row", "Bottom Row")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowLabels.forEachIndexed { idx, label ->
                            FilterChip(
                                selected = rows90[idx],
                                onClick = { rows90[idx] = !rows90[idx] },
                                label = { Text(label) },
                                modifier = Modifier.testTag("pattern_row90_$idx")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (format == BingoFormat.BALL_75) {
                        val mask = List(5) { r ->
                            List(5) { c -> if (cells75[r * 5 + c]) 1 else 0 }
                        }
                        onSave75Pattern(name, mask)
                    } else {
                        onSave90Pattern(name, selected90Rows)
                    }
                },
                enabled = canSave,
                modifier = Modifier.testTag("save_custom_pattern_button")
            ) {
                Text(stringResource(R.string.action_save_pattern))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
