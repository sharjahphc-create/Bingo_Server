package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.domain.model.BuiltInDisplayLayouts
import com.example.domain.model.CustomLayoutConfig
import com.example.domain.model.DisplayComponentConfig
import com.example.domain.model.DisplayComponentSize
import com.example.domain.model.DisplayComponentType
import com.example.domain.model.DisplayLayoutType
import com.example.domain.model.LayoutTemplateKey
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayLayoutDto

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomLayoutBuilderDialog(
    initialLayout: DisplayLayoutDto?,
    displays: List<DisplayDeviceDto>,
    preselectedDisplayId: String? = null,
    onDismiss: () -> Unit,
    onSaveLayout: (
        layoutId: String?,
        layoutName: String,
        templateKey: LayoutTemplateKey,
        config: CustomLayoutConfig,
        assignToDisplayId: String?
    ) -> Unit
) {
    val isEditingCustom = initialLayout != null && !initialLayout.isBuiltIn
    val initialSeed = remember(initialLayout) {
        initialLayout?.let { dto ->
            CustomLayoutConfig(
                layoutType = DisplayLayoutType.fromStored(dto.config.layoutType),
                columns = dto.config.columns,
                components = dto.config.components.mapNotNull { item ->
                    val type = DisplayComponentType.fromStored(item.componentType) ?: return@mapNotNull null
                    DisplayComponentConfig(
                        componentType = type,
                        enabled = item.enabled,
                        size = DisplayComponentSize.fromStored(item.size),
                        columnSpan = item.columnSpan,
                        order = item.order
                    )
                }
            )
        } ?: BuiltInDisplayLayouts.allTemplates.first().config
    }

    var layoutName by remember(initialLayout) {
        mutableStateOf(
            when {
                isEditingCustom -> initialLayout.layoutName
                initialLayout != null -> "${initialLayout.layoutName} Copy"
                else -> "Hall Custom Stage"
            }
        )
    }
    var selectedTemplate by remember(initialLayout) {
        mutableStateOf(
            if (initialLayout != null) LayoutTemplateKey.fromStored(initialLayout.templateKey)
            else LayoutTemplateKey.CUSTOM
        )
    }
    var layoutType by remember(initialLayout) { mutableStateOf(initialSeed.layoutType) }
    var columns by remember(initialLayout) { mutableIntStateOf(initialSeed.columns.coerceIn(1, 3)) }
    var componentItems by remember(initialLayout) {
        mutableStateOf(mergeWithAllComponents(initialSeed.components))
    }
    var assignToDisplayId by remember(preselectedDisplayId) { mutableStateOf(preselectedDisplayId) }

    val effectiveColumns = when (layoutType) {
        DisplayLayoutType.STACK -> 1
        DisplayLayoutType.SPLIT -> 2
        DisplayLayoutType.GRID -> columns.coerceIn(1, 3)
    }
    val enabledCount = componentItems.count { it.enabled }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(
                                if (isEditingCustom) R.string.dialog_layout_builder_title_edit
                                else R.string.dialog_layout_builder_title_new
                            )
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_layout_builder_button")
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                    actions = {
                        Button(
                            onClick = {
                                val normalized = CustomLayoutConfig(
                                    layoutType = layoutType,
                                    columns = effectiveColumns,
                                    components = componentItems.mapIndexed { idx, item -> item.normalized(idx) }
                                ).normalized()
                                onSaveLayout(
                                    if (isEditingCustom) initialLayout.layoutId else null,
                                    layoutName.trim(),
                                    selectedTemplate,
                                    normalized,
                                    assignToDisplayId
                                )
                                onDismiss()
                            },
                            enabled = layoutName.isNotBlank() && enabledCount > 0,
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .height(48.dp)
                                .testTag("save_custom_layout_button")
                        ) {
                            Text(stringResource(R.string.action_save_layout))
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    OutlinedTextField(
                        value = layoutName,
                        onValueChange = { if (it.length <= 40) layoutName = it },
                        label = { Text(stringResource(R.string.label_layout_name)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("layout_name_input")
                    )

                    // Starter Templates
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.label_starter_template),
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BuiltInDisplayLayouts.allTemplates.forEach { seed ->
                                FilterChip(
                                    selected = selectedTemplate == seed.templateKey,
                                    onClick = {
                                        selectedTemplate = seed.templateKey
                                        layoutType = seed.layoutType
                                        columns = seed.config.columns
                                        componentItems = mergeWithAllComponents(seed.config.components)
                                    },
                                    label = { Text(seed.layoutName) },
                                    modifier = Modifier.testTag("layout_template_${seed.templateKey.name.lowercase()}")
                                )
                            }
                        }
                    }

                    // Arrangement Style & Grid Columns
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.label_layout_style),
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                DisplayLayoutType.entries.forEach { style ->
                                    FilterChip(
                                        selected = layoutType == style,
                                        onClick = {
                                            layoutType = style
                                            if (style == DisplayLayoutType.SPLIT) columns = 2
                                            if (style == DisplayLayoutType.STACK) columns = 1
                                        },
                                        label = { Text(style.label) },
                                        modifier = Modifier.testTag("layout_style_${style.name.lowercase()}")
                                    )
                                }
                            }

                            if (layoutType == DisplayLayoutType.GRID) {
                                Text(
                                    text = stringResource(R.string.label_layout_columns),
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    (1..3).forEach { colCount ->
                                        FilterChip(
                                            selected = columns == colCount,
                                            onClick = { columns = colCount },
                                            label = { Text("$colCount Col${if (colCount > 1) "s" else ""}") },
                                            modifier = Modifier.testTag("layout_cols_$colCount")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Live Miniature Stage Wireframe Preview
                    StageWireframePreview(
                        effectiveColumns = effectiveColumns,
                        enabledComponents = componentItems.filter { it.enabled }
                    )

                    // Optional Immediate TV Assignment
                    if (displays.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.action_assign_to_tv),
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = assignToDisplayId == null,
                                    onClick = { assignToDisplayId = null },
                                    label = { Text("Save Only") }
                                )
                                displays.forEach { tv ->
                                    FilterChip(
                                        selected = assignToDisplayId == tv.displayId,
                                        onClick = { assignToDisplayId = tv.displayId },
                                        label = { Text(tv.deviceName) }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.label_layout_components),
                        style = MaterialTheme.typography.titleMedium
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        componentItems.forEachIndexed { index, item ->
                            ComponentConfigRow(
                                item = item,
                                index = index,
                                total = componentItems.size,
                                canDisable = !item.enabled || enabledCount > 1,
                                allowDoubleSpan = effectiveColumns >= 2,
                                onToggle = { checked ->
                                    if (!checked && enabledCount <= 1) return@ComponentConfigRow
                                    selectedTemplate = LayoutTemplateKey.CUSTOM
                                    componentItems = componentItems.mapIndexed { idx, cur ->
                                        if (idx == index) cur.copy(enabled = checked) else cur
                                    }
                                },
                                onMoveUp = {
                                    if (index > 0) {
                                        selectedTemplate = LayoutTemplateKey.CUSTOM
                                        val mutable = componentItems.toMutableList()
                                        val moved = mutable.removeAt(index)
                                        mutable.add(index - 1, moved)
                                        componentItems = mutable.mapIndexed { idx, cur -> cur.copy(order = idx) }
                                    }
                                },
                                onMoveDown = {
                                    if (index < componentItems.lastIndex) {
                                        selectedTemplate = LayoutTemplateKey.CUSTOM
                                        val mutable = componentItems.toMutableList()
                                        val moved = mutable.removeAt(index)
                                        mutable.add(index + 1, moved)
                                        componentItems = mutable.mapIndexed { idx, cur -> cur.copy(order = idx) }
                                    }
                                },
                                onSizeChange = { nextSize ->
                                    selectedTemplate = LayoutTemplateKey.CUSTOM
                                    componentItems = componentItems.mapIndexed { idx, cur ->
                                        if (idx == index) cur.copy(size = nextSize) else cur
                                    }
                                },
                                onSpanChange = { nextSpan ->
                                    selectedTemplate = LayoutTemplateKey.CUSTOM
                                    componentItems = componentItems.mapIndexed { idx, cur ->
                                        if (idx == index) cur.copy(columnSpan = nextSpan) else cur
                                    }
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun StageWireframePreview(
    effectiveColumns: Int,
    enabledComponents: List<DisplayComponentConfig>
) {
    val rows = remember(effectiveColumns, enabledComponents) {
        packIntoPreviewRows(enabledComponents, effectiveColumns)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.label_layout_wireframe),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    var usedCols = 0
                    rowItems.forEach { item ->
                        val span = item.columnSpan.coerceIn(1, effectiveColumns)
                        usedCols += span
                        val heightDp = when (item.size) {
                            DisplayComponentSize.COMPACT -> 40.dp
                            DisplayComponentSize.STANDARD -> 54.dp
                            DisplayComponentSize.FEATURED -> 70.dp
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .weight(span.toFloat())
                                .height(heightDp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = item.componentType.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.size.label} • ${span}col",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (usedCols < effectiveColumns) {
                        Spacer(modifier = Modifier.weight((effectiveColumns - usedCols).toFloat()))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComponentConfigRow(
    item: DisplayComponentConfig,
    index: Int,
    total: Int,
    canDisable: Boolean,
    allowDoubleSpan: Boolean,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onSizeChange: (DisplayComponentSize) -> Unit,
    onSpanChange: (Int) -> Unit
) {
    Surface(
        color = if (item.enabled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = 1.dp,
            color = if (item.enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.componentType.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onMoveUp,
                    enabled = index > 0,
                    modifier = Modifier.testTag("comp_up_${item.componentType.name.lowercase()}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowUpward,
                        contentDescription = stringResource(R.string.cd_move_component_up),
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = index < total - 1,
                    modifier = Modifier.testTag("comp_down_${item.componentType.name.lowercase()}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowDownward,
                        contentDescription = stringResource(R.string.cd_move_component_down),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Switch(
                    checked = item.enabled,
                    enabled = canDisable,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("comp_toggle_${item.componentType.name.lowercase()}")
                )
            }

            if (item.enabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    DisplayComponentSize.entries.forEach { sz ->
                        FilterChip(
                            selected = item.size == sz,
                            onClick = { onSizeChange(sz) },
                            label = { Text(sz.label) }
                        )
                    }
                    if (allowDoubleSpan) {
                        FilterChip(
                            selected = item.columnSpan >= 2,
                            onClick = { onSpanChange(if (item.columnSpan >= 2) 1 else 2) },
                            label = { Text(if (item.columnSpan >= 2) "Wide (2 Cols)" else "1 Col") }
                        )
                    }
                }
            }
        }
    }
}

private fun mergeWithAllComponents(existing: List<DisplayComponentConfig>): List<DisplayComponentConfig> {
    val byType = existing.associateBy { it.componentType }
    val orderedExisting = existing.sortedBy { it.order }
    val missing = DisplayComponentType.entries
        .filter { !byType.containsKey(it) }
        .map { type ->
            DisplayComponentConfig(
                componentType = type,
                enabled = false,
                size = DisplayComponentSize.STANDARD,
                columnSpan = 1,
                order = 99
            )
        }
    return (orderedExisting + missing).mapIndexed { idx, item -> item.normalized(idx) }
}

private fun packIntoPreviewRows(
    items: List<DisplayComponentConfig>,
    columns: Int
): List<List<DisplayComponentConfig>> {
    val rows = mutableListOf<MutableList<DisplayComponentConfig>>()
    var currentRow = mutableListOf<DisplayComponentConfig>()
    var currentSpan = 0
    items.forEach { item ->
        val span = item.columnSpan.coerceIn(1, columns)
        if (currentSpan + span > columns && currentRow.isNotEmpty()) {
            rows += currentRow
            currentRow = mutableListOf()
            currentSpan = 0
        }
        currentRow += item
        currentSpan += span
    }
    if (currentRow.isNotEmpty()) rows += currentRow
    return rows
}
