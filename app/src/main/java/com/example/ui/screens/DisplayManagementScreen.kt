package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.DisplaySettingsEntity
import com.example.domain.model.CustomLayoutConfig
import com.example.domain.model.LayoutTemplateKey
import com.example.domain.model.SelectiveDisplayMode
import com.example.server.protocol.CustomLayoutConfigDto
import com.example.server.protocol.DisplayComponentConfigDto
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayLayoutDto
import com.example.ui.components.AssignLayoutToDisplayDialog
import com.example.ui.components.CreateDisplaySlotDialog
import com.example.ui.components.CustomLayoutBuilderDialog
import com.example.ui.components.DisconnectDisplayConfirmDialog
import com.example.ui.components.DisplayQrDialog
import com.example.ui.components.FullscreenTvDisplayDialog
import com.example.ui.components.PerDisplaySettingsDialog
import com.example.ui.components.RenameDisplayDialog
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisplayManagementScreen(
    displays: List<DisplayDeviceDto>,
    layouts: List<DisplayLayoutDto>,
    baseTvUrl: String?,
    activePort: Int,
    isServerRunning: Boolean,
    onNavigateBack: () -> Unit,
    onCreateDisplaySlot: (String, SelectiveDisplayMode, String?) -> Unit,
    onSwitchDisplayMode: (String, SelectiveDisplayMode, String?) -> Unit,
    onAssignLayoutToDisplay: (String, String) -> Unit,
    onUpdatePerDisplaySettings: (String, (DisplaySettingsEntity) -> DisplaySettingsEntity) -> Unit,
    onRenameDisplay: (String, String) -> Unit,
    onDisconnectDisplay: (String, Boolean) -> Unit,
    onTestDisplayEvent: (String, String) -> Unit,
    onSaveCustomLayout: (String?, String, LayoutTemplateKey, CustomLayoutConfig, String?) -> Unit,
    onDeleteCustomLayout: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val tvUrlCopied = stringResource(R.string.snackbar_tv_url_copied)

    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DisplayDeviceDto?>(null) }
    var settingsTarget by remember { mutableStateOf<DisplayDeviceDto?>(null) }
    var disconnectTarget by remember { mutableStateOf<DisplayDeviceDto?>(null) }
    var qrTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var previewDisplayId by remember { mutableStateOf<String?>(null) }
    var showLayoutBuilder by remember { mutableStateOf(false) }
    var builderInitialLayout by remember { mutableStateOf<DisplayLayoutDto?>(null) }
    var builderAssignDisplayId by remember { mutableStateOf<String?>(null) }
    var assignLayoutTarget by remember { mutableStateOf<DisplayLayoutDto?>(null) }

    val liveCount = remember(displays) { displays.count { it.isSocketLive } }
    val customLayoutsCount = remember(layouts) { layouts.count { !it.isBuiltIn } }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.displays_screen_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("displays_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back_to_previous)
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("new_tv_slot_button")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_new_tv_slot))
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
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxSize()
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item { Spacer(modifier = Modifier.height(4.dp)) }

                item {
                    MultiTvVsCastNoticeCard(
                        onOpenCastSettings = {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure {
                                onShowMessage(context.getString(R.string.snackbar_cast_unavailable))
                            }
                        }
                    )
                }

                item {
                    DisplaySummaryStrip(
                        liveCount = liveCount,
                        totalCount = displays.size,
                        customLayoutCount = customLayoutsCount
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.displays_section_devices),
                            style = MaterialTheme.typography.titleMedium
                        )
                        FilledTonalButton(
                            onClick = {
                                builderInitialLayout = null
                                builderAssignDisplayId = null
                                showLayoutBuilder = true
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("create_custom_layout_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DashboardCustomize,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_create_custom_layout))
                        }
                    }
                }

                if (displays.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.displays_empty_title),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = stringResource(R.string.displays_empty_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { showCreateDialog = true },
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text(stringResource(R.string.action_create_tv_slot))
                                }
                            }
                        }
                    }
                } else {
                    items(displays, key = { it.displayId }) { display ->
                        val displayUrl = baseTvUrl?.let { "$it?displayId=${display.displayId}" }
                        DisplayDeviceCard(
                            display = display,
                            displayUrl = displayUrl,
                            isServerRunning = isServerRunning,
                            onSelectMode = { nextMode ->
                                if (nextMode == SelectiveDisplayMode.CUSTOM && display.assignedLayoutId == null) {
                                    val firstLayoutId = layouts.firstOrNull()?.layoutId
                                    if (firstLayoutId != null) {
                                        onSwitchDisplayMode(display.displayId, nextMode, firstLayoutId)
                                    } else {
                                        builderInitialLayout = null
                                        builderAssignDisplayId = display.displayId
                                        showLayoutBuilder = true
                                    }
                                } else {
                                    onSwitchDisplayMode(display.displayId, nextMode, display.assignedLayoutId)
                                }
                            },
                            onCustomizeLayout = {
                                builderInitialLayout = display.activeLayout
                                builderAssignDisplayId = display.displayId
                                showLayoutBuilder = true
                            },
                            onCopyUrl = { url ->
                                clipboard.setText(AnnotatedString(url))
                                onShowMessage(tvUrlCopied)
                            },
                            onShowQr = { url -> qrTarget = display.deviceName to url },
                            onPreviewLocal = { previewDisplayId = display.displayId },
                            onTestAnimation = { onTestDisplayEvent(display.displayId, "ANIMATION") },
                            onOpenSettings = { settingsTarget = display },
                            onRename = { renameTarget = display },
                            onDisconnectOrRemove = { disconnectTarget = display }
                        )
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.displays_section_layouts),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                items(layouts, key = { it.layoutId }) { layout ->
                    DisplayLayoutCard(
                        layout = layout,
                        onEditOrClone = {
                            builderInitialLayout = layout
                            builderAssignDisplayId = null
                            showLayoutBuilder = true
                        },
                        onAssignToTv = { assignLayoutTarget = layout },
                        onDelete = { onDeleteCustomLayout(layout.layoutId) }
                    )
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showCreateDialog) {
        CreateDisplaySlotDialog(
            layouts = layouts,
            onDismiss = { showCreateDialog = false },
            onCreate = onCreateDisplaySlot
        )
    }

    renameTarget?.let { target ->
        RenameDisplayDialog(
            display = target,
            onDismiss = { renameTarget = null },
            onConfirm = { newName -> onRenameDisplay(target.displayId, newName) }
        )
    }

    settingsTarget?.let { target ->
        PerDisplaySettingsDialog(
            display = target,
            onDismiss = { settingsTarget = null },
            onSave = { transform -> onUpdatePerDisplaySettings(target.displayId, transform) }
        )
    }

    disconnectTarget?.let { target ->
        DisconnectDisplayConfirmDialog(
            display = target,
            onDismiss = { disconnectTarget = null },
            onDisconnectOnly = { onDisconnectDisplay(target.displayId, false) },
            onRemovePermanently = { onDisconnectDisplay(target.displayId, true) }
        )
    }

    qrTarget?.let { (name, url) ->
        DisplayQrDialog(
            displayName = name,
            url = url,
            onDismiss = { qrTarget = null }
        )
    }

    assignLayoutTarget?.let { layout ->
        AssignLayoutToDisplayDialog(
            layout = layout,
            displays = displays,
            onDismiss = { assignLayoutTarget = null },
            onAssign = { tvId -> onAssignLayoutToDisplay(tvId, layout.layoutId) }
        )
    }

    previewDisplayId?.let { tvId ->
        if (isServerRunning) {
            FullscreenTvDisplayDialog(
                tvLoopbackUrl = "http://127.0.0.1:$activePort/tv?displayId=$tvId",
                onDismiss = { previewDisplayId = null }
            )
        }
    }

    if (showLayoutBuilder) {
        CustomLayoutBuilderDialog(
            initialLayout = builderInitialLayout,
            displays = displays,
            preselectedDisplayId = builderAssignDisplayId,
            onDismiss = { showLayoutBuilder = false },
            onSaveLayout = onSaveCustomLayout
        )
    }
}

@Composable
private fun MultiTvVsCastNoticeCard(onOpenCastSettings: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cast,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.displays_cast_info_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Text(
                text = stringResource(R.string.displays_cast_info_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            TextButton(
                onClick = onOpenCastSettings,
                modifier = Modifier.height(48.dp)
            ) {
                Text(stringResource(R.string.action_cast_screen))
            }
        }
    }
}

@Composable
private fun DisplaySummaryStrip(
    liveCount: Int,
    totalCount: Int,
    customLayoutCount: Int
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            SummaryCounter(stringResource(R.string.displays_metric_live), liveCount.toString(), liveCount > 0)
            SummaryCounter(stringResource(R.string.displays_metric_slots), totalCount.toString(), false)
            SummaryCounter(stringResource(R.string.displays_metric_layouts), customLayoutCount.toString(), false)
        }
    }
}

@Composable
private fun SummaryCounter(label: String, value: String, highlight: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFontFamily),
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayDeviceCard(
    display: DisplayDeviceDto,
    displayUrl: String?,
    isServerRunning: Boolean,
    onSelectMode: (SelectiveDisplayMode) -> Unit,
    onCustomizeLayout: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onShowQr: (String) -> Unit,
    onPreviewLocal: () -> Unit,
    onTestAnimation: () -> Unit,
    onOpenSettings: () -> Unit,
    onRename: () -> Unit,
    onDisconnectOrRemove: () -> Unit
) {
    val activeMode = remember(display.selectedMode) { SelectiveDisplayMode.fromStored(display.selectedMode) }
    val timeLabel = remember(display.lastHeartbeatAt) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(display.lastHeartbeatAt))
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (display.isSocketLive) 1.5.dp else 1.dp,
            color = if (display.isSocketLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("display_card_${display.displayId}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = display.deviceName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${display.clientIp ?: "LAN"} • Sync $timeLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = if (display.isSocketLive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = CircleShape
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (display.isSocketLive) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                        )
                        Text(
                            text = stringResource(
                                if (display.isSocketLive) R.string.display_status_live
                                else R.string.display_status_offline
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Direct Selective Display Mode Switcher
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SelectiveDisplayMode.entries.forEach { mode ->
                    FilterChip(
                        selected = activeMode == mode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.shortLabel) },
                        modifier = Modifier.testTag("display_mode_${display.displayId}_${mode.name.lowercase()}")
                    )
                }
            }

            if (activeMode == SelectiveDisplayMode.CUSTOM) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            R.string.display_layout_label,
                            display.assignedLayoutName ?: "Default Grid"
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = onCustomizeLayout,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text(stringResource(R.string.action_create_custom_layout))
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (displayUrl != null) {
                    IconButton(onClick = { onCopyUrl(displayUrl) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.cd_copy_display_url))
                    }
                    IconButton(onClick = { onShowQr(displayUrl) }) {
                        Icon(Icons.Outlined.QrCode2, contentDescription = stringResource(R.string.cd_display_qr))
                    }
                }
                IconButton(
                    onClick = onPreviewLocal,
                    enabled = isServerRunning,
                    modifier = Modifier.testTag("preview_tv_${display.displayId}")
                ) {
                    Icon(Icons.Outlined.Tv, contentDescription = stringResource(R.string.action_preview_tv))
                }
                IconButton(onClick = onTestAnimation) {
                    Icon(Icons.Outlined.PlayCircle, contentDescription = stringResource(R.string.action_test_tv_short))
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_per_tv_settings))
                }
                IconButton(onClick = onRename) {
                    Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.action_rename_tv))
                }
                IconButton(onClick = onDisconnectOrRemove) {
                    Icon(
                        imageVector = Icons.Outlined.LinkOff,
                        contentDescription = stringResource(R.string.action_disconnect_tv),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun DisplayLayoutCard(
    layout: DisplayLayoutDto,
    onEditOrClone: () -> Unit,
    onAssignToTv: () -> Unit,
    onDelete: () -> Unit
) {
    val enabledCount = layout.config.components.count { it.enabled }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(layout.layoutName, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${layout.layoutType} (${layout.config.columns} col) • $enabledCount components • " +
                            stringResource(
                                if (layout.isBuiltIn) R.string.label_built_in_template
                                else R.string.label_user_custom_layout
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!layout.isBuiltIn) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_layout),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onEditOrClone,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Text(
                        stringResource(
                            if (layout.isBuiltIn) R.string.action_clone_template
                            else R.string.action_edit_layout
                        )
                    )
                }
                FilledTonalButton(
                    onClick = onAssignToTv,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Text(stringResource(R.string.action_assign_to_tv))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DisplayManagementScreenPreview() {
    BingoServerTheme {
        DisplayManagementScreen(
            displays = listOf(
                DisplayDeviceDto(
                    displayId = "tv_1",
                    deviceName = "Main Hall Stage TV",
                    deviceType = "ANDROID_TV",
                    connectionType = "WEBSOCKET",
                    connectionStatus = "CONNECTED",
                    selectedMode = SelectiveDisplayMode.BINGO_SHOWTIME.name,
                    clientIp = "192.168.1.54",
                    createdAt = 0L,
                    lastConnectedAt = 0L,
                    lastHeartbeatAt = System.currentTimeMillis(),
                    isSocketLive = true
                )
            ),
            layouts = listOf(
                DisplayLayoutDto(
                    layoutId = "template_entertainment",
                    layoutName = "Entertainment",
                    templateKey = "ENTERTAINMENT",
                    layoutType = "GRID",
                    isBuiltIn = true,
                    config = CustomLayoutConfigDto(
                        layoutType = "GRID",
                        columns = 2,
                        components = listOf(DisplayComponentConfigDto("SHOWTIME_GLOBE", true, "FEATURED", 1, 0))
                    ),
                    createdAt = 0L,
                    updatedAt = 0L
                )
            ),
            baseTvUrl = "http://192.168.1.42:8080/tv",
            activePort = 8080,
            isServerRunning = true,
            onNavigateBack = {},
            onCreateDisplaySlot = { _, _, _ -> },
            onSwitchDisplayMode = { _, _, _ -> },
            onAssignLayoutToDisplay = { _, _ -> },
            onUpdatePerDisplaySettings = { _, _ -> },
            onRenameDisplay = { _, _ -> },
            onDisconnectDisplay = { _, _ -> },
            onTestDisplayEvent = { _, _ -> },
            onSaveCustomLayout = { _, _, _, _, _ -> },
            onDeleteCustomLayout = {},
            onShowMessage = {}
        )
    }
}
