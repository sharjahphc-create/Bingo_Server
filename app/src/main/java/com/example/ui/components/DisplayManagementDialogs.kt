package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.DisplaySettingsEntity
import com.example.domain.model.SelectiveDisplayMode
import com.example.network.QrCodeGenerator
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayLayoutDto
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateDisplaySlotDialog(
    layouts: List<DisplayLayoutDto>,
    onDismiss: () -> Unit,
    onCreate: (name: String, mode: SelectiveDisplayMode, layoutId: String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(SelectiveDisplayMode.BINGO_SHOWTIME) }
    var selectedLayoutId by remember { mutableStateOf(layouts.firstOrNull()?.layoutId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_new_tv_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 36) name = it },
                    label = { Text(stringResource(R.string.label_tv_name)) },
                    placeholder = { Text("Main Stage TV") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_tv_name_input")
                )

                Text(
                    text = stringResource(R.string.label_initial_mode),
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SelectiveDisplayMode.entries.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(mode.shortLabel) },
                            modifier = Modifier.testTag("new_tv_mode_${mode.name.lowercase()}")
                        )
                    }
                }

                if (selectedMode == SelectiveDisplayMode.CUSTOM && layouts.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.displays_section_layouts),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        layouts.forEach { layout ->
                            FilterChip(
                                selected = selectedLayoutId == layout.layoutId,
                                onClick = { selectedLayoutId = layout.layoutId },
                                label = { Text(layout.layoutName) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = name.trim().ifBlank { "TV Display" }
                    onCreate(
                        trimmed,
                        selectedMode,
                        if (selectedMode == SelectiveDisplayMode.CUSTOM) selectedLayoutId else null
                    )
                    onDismiss()
                },
                modifier = Modifier.testTag("confirm_create_tv_button")
            ) {
                Text(stringResource(R.string.action_create_tv_slot))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun RenameDisplayDialog(
    display: DisplayDeviceDto,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(display.displayId) { mutableStateOf(display.deviceName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_rename_tv_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 36) name = it },
                label = { Text(stringResource(R.string.label_tv_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_tv_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(name.trim())
                    onDismiss()
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_tv_button")
            ) {
                Text(stringResource(R.string.action_save_name))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun PerDisplaySettingsDialog(
    display: DisplayDeviceDto,
    onDismiss: () -> Unit,
    onSave: ((DisplaySettingsEntity) -> DisplaySettingsEntity) -> Unit
) {
    val cur = display.displaySettings
    var sfx by remember(display.displayId) { mutableStateOf(cur.soundEffectsEnabled) }
    var voice by remember(display.displayId) { mutableStateOf(cur.voiceAnnouncementsEnabled) }
    var music by remember(display.displayId) { mutableStateOf(cur.backgroundMusicEnabled) }
    var globe by remember(display.displayId) { mutableStateOf(cur.globeAnimationEnabled) }
    var confetti by remember(display.displayId) { mutableStateOf(cur.winnerConfettiEnabled) }
    var lowPerf by remember(display.displayId) { mutableStateOf(cur.lowPerformanceMode) }
    var recentCount by remember(display.displayId) { mutableIntStateOf(cur.recentNumbersCount.coerceIn(3, 20)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_per_tv_settings_title, display.deviceName)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_sfx),
                    checked = sfx,
                    onCheckedChange = { sfx = it },
                    tag = "per_tv_sfx_switch"
                )
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_voice),
                    checked = voice,
                    onCheckedChange = { voice = it },
                    tag = "per_tv_voice_switch"
                )
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_bgm),
                    checked = music,
                    onCheckedChange = { music = it },
                    tag = "per_tv_bgm_switch"
                )
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_globe_anim),
                    checked = globe,
                    onCheckedChange = { globe = it },
                    tag = "per_tv_globe_switch"
                )
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_confetti),
                    checked = confetti,
                    onCheckedChange = { confetti = it },
                    tag = "per_tv_confetti_switch"
                )
                PerTvSwitchRow(
                    label = stringResource(R.string.settings_tv_low_perf),
                    checked = lowPerf,
                    onCheckedChange = { lowPerf = it },
                    tag = "per_tv_low_perf_switch"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_recent_numbers_count, recentCount),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (recentCount > 3) recentCount-- },
                            enabled = recentCount > 3,
                            modifier = Modifier.testTag("per_tv_recent_decrease")
                        ) {
                            Icon(Icons.Outlined.Remove, contentDescription = "Decrease recent numbers")
                        }
                        IconButton(
                            onClick = { if (recentCount < 20) recentCount++ },
                            enabled = recentCount < 20,
                            modifier = Modifier.testTag("per_tv_recent_increase")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "Increase recent numbers")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave { entity ->
                        entity.copy(
                            soundEffectsEnabled = sfx,
                            voiceAnnouncementsEnabled = voice,
                            backgroundMusicEnabled = music,
                            globeAnimationEnabled = globe,
                            winnerConfettiEnabled = confetti,
                            lowPerformanceMode = lowPerf,
                            recentNumbersCount = recentCount,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                    onDismiss()
                },
                modifier = Modifier.testTag("save_per_tv_settings_button")
            ) {
                Text(stringResource(R.string.action_save_settings))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun PerTvSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
fun DisplayQrDialog(
    displayName: String,
    url: String,
    onDismiss: () -> Unit
) {
    val qrBitmap: Bitmap? = remember(url) {
        QrCodeGenerator.generate(url, sizePx = 640)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(displayName) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (qrBitmap != null) {
                    Surface(
                        color = Color.White,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.cd_display_qr),
                            modifier = Modifier
                                .padding(12.dp)
                                .size(220.dp)
                        )
                    }
                }
                Text(
                    text = url,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
fun AssignLayoutToDisplayDialog(
    layout: DisplayLayoutDto,
    displays: List<DisplayDeviceDto>,
    onDismiss: () -> Unit,
    onAssign: (displayId: String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_assign_layout_title, layout.layoutName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (displays.isEmpty()) {
                    Text(
                        text = stringResource(R.string.displays_empty_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    displays.forEach { tv ->
                        OutlinedButton(
                            onClick = {
                                onAssign(tv.displayId)
                                onDismiss()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text("${tv.deviceName} (${SelectiveDisplayMode.fromStored(tv.selectedMode).shortLabel})")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
fun DisconnectDisplayConfirmDialog(
    display: DisplayDeviceDto,
    onDismiss: () -> Unit,
    onDisconnectOnly: () -> Unit,
    onRemovePermanently: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_disconnect_tv_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${display.deviceName} — ${stringResource(R.string.dialog_disconnect_tv_body)}",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(2.dp))
                OutlinedButton(
                    onClick = {
                        onDisconnectOnly()
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("disconnect_tv_only_button")
                ) {
                    Text(stringResource(R.string.action_disconnect_tv))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRemovePermanently()
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("remove_tv_permanent_button")
            ) {
                Text(stringResource(R.string.action_remove_tv))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
