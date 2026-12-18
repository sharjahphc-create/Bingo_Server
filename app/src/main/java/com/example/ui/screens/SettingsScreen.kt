package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.backup.BackupPreviewSummary
import com.example.data.backup.BackupValidationResult
import com.example.data.backup.DatabaseBackupManager
import com.example.data.backup.DatabaseSummary
import com.example.data.backup.GameHistoryRecord
import com.example.data.local.entity.ServerSettingsEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.TvDisplaySettings
import com.example.engine.VoiceAnnouncementState
import com.example.ui.components.BackupAndHistoryCard
import com.example.ui.components.GameHistoryDialog
import com.example.ui.components.RestorePreviewDialog
import com.example.ui.components.TvDisplaySettingsCard
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    settings: ServerSettingsEntity,
    voiceState: VoiceAnnouncementState,
    databaseSummary: DatabaseSummary,
    gameHistory: List<GameHistoryRecord>,
    onSaveSettings: (String, String, BingoFormat, Int, String) -> Unit,
    onUpdatePin: (String, String, (String?) -> Unit) -> Unit,
    onRevokeAllSessions: () -> Unit,
    onSetVoiceEnabled: (Boolean) -> Unit,
    onSetVoiceRate: (Float) -> Unit,
    onSetVoiceAnnounceWinners: (Boolean) -> Unit,
    onTestVoice: () -> Unit,
    tvDisplaySettings: TvDisplaySettings = TvDisplaySettings(),
    onUpdateTvSettings: ((TvDisplaySettings) -> TvDisplaySettings) -> Unit = {},
    onTestTvAnimation: () -> Unit = {},
    onTestTvAnnouncement: () -> Unit = {},
    onOpenDisplayManager: () -> Unit = {},
    onRefreshBackupSummary: () -> Unit,
    onExportBackup: (suspend (String) -> Result<Unit>) -> Unit,
    onInspectBackupJson: (String, (BackupValidationResult) -> Unit) -> Unit,
    onConfirmRestoreBackup: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var serverName by rememberSaveable { mutableStateOf(settings.serverName) }
    var portText by rememberSaveable { mutableStateOf(settings.port.toString()) }
    var selectedFormat by rememberSaveable { mutableStateOf(BingoFormat.fromStored(settings.defaultBingoFormat)) }
    var maxCards by rememberSaveable { mutableIntStateOf(settings.defaultMaxCardsPerPlayer) }
    var tokenExpiryText by rememberSaveable { mutableStateOf(settings.tokenExpiryMinutes.toString()) }

    var showChangePinDialog by remember { mutableStateOf(false) }
    var showRevokeAllDialog by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var pendingRestoreJson by remember { mutableStateOf<String?>(null) }
    var pendingRestoreSummary by remember { mutableStateOf<BackupPreviewSummary?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            onExportBackup { jsonContent ->
                runCatching {
                    val outStream = context.contentResolver.openOutputStream(uri)
                        ?: error("Unable to open destination file.")
                    outStream.use { stream ->
                        stream.write(jsonContent.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    }
                }
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    runCatching {
                        val inStream = context.contentResolver.openInputStream(uri)
                            ?: error("Unable to open selected backup file.")
                        inStream.use { stream ->
                            val buffer = ByteArray(8192)
                            val out = ByteArrayOutputStream()
                            var total = 0
                            while (true) {
                                val count = stream.read(buffer)
                                if (count <= 0) break
                                total += count
                                if (total > DatabaseBackupManager.MAX_BACKUP_BYTES) {
                                    error("Backup file exceeds the 15 MB safety limit.")
                                }
                                out.write(buffer, 0, count)
                            }
                            out.toString(Charsets.UTF_8.name())
                        }
                    }
                }
                readResult.onSuccess { rawJson ->
                    onInspectBackupJson(rawJson) { validation ->
                        if (validation is BackupValidationResult.Valid) {
                            pendingRestoreJson = rawJson
                            pendingRestoreSummary = validation.summary
                        }
                    }
                }.onFailure { err ->
                    onShowMessage(err.message ?: "Unable to read backup file.")
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        onRefreshBackupSummary()
    }

    LaunchedEffect(settings.updatedAt) {
        serverName = settings.serverName
        portText = settings.port.toString()
        selectedFormat = BingoFormat.fromStored(settings.defaultBingoFormat)
        maxCards = settings.defaultMaxCardsPerPlayer
        tokenExpiryText = settings.tokenExpiryMinutes.toString()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_header_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            // Host & Lobby Defaults Section
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_network),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    OutlinedTextField(
                        value = serverName,
                        onValueChange = { if (it.length <= 40) serverName = it },
                        label = { Text(stringResource(R.string.settings_server_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_server_name_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { input ->
                                if (input.length <= 5 && input.all { it.isDigit() }) portText = input
                            },
                            label = { Text(stringResource(R.string.settings_server_port)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("settings_port_input")
                        )

                        OutlinedTextField(
                            value = tokenExpiryText,
                            onValueChange = { input ->
                                if (input.length <= 5 && input.all { it.isDigit() }) tokenExpiryText = input
                            },
                            label = { Text(stringResource(R.string.settings_token_expiry)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("settings_token_expiry_input")
                        )
                    }

                    Text(
                        text = stringResource(R.string.settings_port_restart_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Bingo Format Choice
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.settings_bingo_format),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(
                                selected = selectedFormat == BingoFormat.BALL_75,
                                onClick = { selectedFormat = BingoFormat.BALL_75 },
                                label = { Text(stringResource(R.string.format_75_ball)) },
                                modifier = Modifier.testTag("format_75_chip")
                            )
                            FilterChip(
                                selected = selectedFormat == BingoFormat.BALL_90,
                                onClick = { selectedFormat = BingoFormat.BALL_90 },
                                label = { Text(stringResource(R.string.format_90_ball)) },
                                modifier = Modifier.testTag("format_90_chip")
                            )
                        }
                    }

                    // Configurable Max Cards Per Player (Core Requirement 3.5)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_max_cards),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = "Multi-card allowance per player (1–20)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (maxCards > 1) maxCards -= 1 },
                                enabled = maxCards > 1,
                                modifier = Modifier.testTag("decrease_max_cards_button")
                            ) {
                                Icon(Icons.Outlined.Remove, contentDescription = "Decrease max cards")
                            }
                            Text(
                                text = maxCards.toString(),
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                            IconButton(
                                onClick = { if (maxCards < 20) maxCards += 1 },
                                enabled = maxCards < 20,
                                modifier = Modifier.testTag("increase_max_cards_button")
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "Increase max cards")
                            }
                        }
                    }

                    Button(
                        onClick = {
                            onSaveSettings(serverName, portText, selectedFormat, maxCards, tokenExpiryText)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_settings_button")
                    ) {
                        Text(stringResource(R.string.action_save_settings))
                    }
                }
            }

            // Phase 5: Offline Voice Announcements Section
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_voice),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_voice_enable),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = stringResource(R.string.settings_voice_enable_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = voiceState.enabled,
                            onCheckedChange = onSetVoiceEnabled,
                            modifier = Modifier.testTag("voice_enabled_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_voice_winners),
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = stringResource(R.string.settings_voice_winners_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = voiceState.announceWinners,
                            onCheckedChange = onSetVoiceAnnounceWinners,
                            enabled = voiceState.enabled,
                            modifier = Modifier.testTag("voice_winners_switch")
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.settings_voice_rate),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = voiceState.speechRate <= 0.9f,
                                onClick = { onSetVoiceRate(0.85f) },
                                label = { Text(stringResource(R.string.voice_rate_slow)) },
                                modifier = Modifier.testTag("voice_rate_slow_chip")
                            )
                            FilterChip(
                                selected = voiceState.speechRate in 0.91f..1.09f,
                                onClick = { onSetVoiceRate(1.0f) },
                                label = { Text(stringResource(R.string.voice_rate_normal)) },
                                modifier = Modifier.testTag("voice_rate_normal_chip")
                            )
                            FilterChip(
                                selected = voiceState.speechRate >= 1.1f,
                                onClick = { onSetVoiceRate(1.15f) },
                                label = { Text(stringResource(R.string.voice_rate_brisk)) },
                                modifier = Modifier.testTag("voice_rate_brisk_chip")
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onTestVoice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("test_voice_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(stringResource(R.string.action_test_voice))
                    }
                }
            }

            // Bingo Showtime: TV Display Settings & Preview Tests
            TvDisplaySettingsCard(
                tvSettings = tvDisplaySettings,
                onUpdateSettings = onUpdateTvSettings,
                onTestAnimation = onTestTvAnimation,
                onTestAnnouncement = onTestTvAnnouncement,
                onOpenDisplayManager = onOpenDisplayManager
            )

            // Security & Access Control Section
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_section_security),
                        style = MaterialTheme.typography.titleMedium
                    )

                    OutlinedButton(
                        onClick = { showChangePinDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_change_pin_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LockReset,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(stringResource(R.string.action_change_pin))
                    }

                    OutlinedButton(
                        onClick = { showRevokeAllDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("revoke_all_sessions_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Logout,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(stringResource(R.string.action_revoke_all_sessions))
                    }
                }
            }

            // Phase 6: Local Backup, Verified Restore & Game History Section (Zero-Permission SAF)
            BackupAndHistoryCard(
                summary = databaseSummary,
                onExportClick = {
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                    exportBackupLauncher.launch("bingo-server-backup-$stamp.json")
                },
                onRestoreClick = {
                    openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onViewHistoryClick = {
                    onRefreshBackupSummary()
                    showHistoryDialog = true
                }
            )

            // Honest Local Network HTTP Limitations Notice (Section 9)
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.security_notice_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            text = stringResource(R.string.security_notice_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showChangePinDialog) {
        ChangePinDialog(
            onDismiss = { showChangePinDialog = false },
            onConfirm = { currentPin, newPin, onError ->
                onUpdatePin(currentPin, newPin) { err ->
                    if (err == null) {
                        showChangePinDialog = false
                    } else {
                        onError(err)
                    }
                }
            }
        )
    }

    if (showRevokeAllDialog) {
        AlertDialog(
            onDismissRequest = { showRevokeAllDialog = false },
            title = { Text(stringResource(R.string.dialog_revoke_all_title)) },
            text = { Text(stringResource(R.string.dialog_revoke_all_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRevokeAllSessions()
                        showRevokeAllDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_revoke_all_button")
                ) {
                    Text(stringResource(R.string.action_revoke_all_sessions))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRevokeAllDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val restorePreview = pendingRestoreSummary
    val restoreJson = pendingRestoreJson
    if (restorePreview != null && restoreJson != null) {
        RestorePreviewDialog(
            summary = restorePreview,
            onDismiss = {
                pendingRestoreJson = null
                pendingRestoreSummary = null
            },
            onConfirmRestore = {
                onConfirmRestoreBackup(restoreJson)
                pendingRestoreJson = null
                pendingRestoreSummary = null
            }
        )
    }

    if (showHistoryDialog) {
        GameHistoryDialog(
            games = gameHistory,
            onDismiss = { showHistoryDialog = false }
        )
    }
}

@Composable
private fun ChangePinDialog(
    onDismiss: () -> Unit,
    onConfirm: (currentPin: String, newPin: String, onError: (String) -> Unit) -> Unit
) {
    var currentPin by rememberSaveable { mutableStateOf("") }
    var newPin by rememberSaveable { mutableStateOf("") }
    var confirmPin by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    val pinErrorLength = stringResource(R.string.pin_error_length)
    val pinErrorMismatch = stringResource(R.string.pin_error_mismatch)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_change_pin_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = currentPin,
                    onValueChange = { if (it.length <= 8 && it.all { c -> c.isDigit() }) currentPin = it },
                    label = { Text(stringResource(R.string.dialog_current_pin_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 8 && it.all { c -> c.isDigit() }) newPin = it },
                    label = { Text(stringResource(R.string.dialog_new_pin_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 8 && it.all { c -> c.isDigit() }) confirmPin = it },
                    label = { Text(stringResource(R.string.dialog_confirm_new_pin_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when {
                        newPin.length !in 4..8 -> error = pinErrorLength
                        newPin != confirmPin -> error = pinErrorMismatch
                        else -> onConfirm(currentPin, newPin) { err -> error = err }
                    }
                }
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

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    BingoServerTheme {
        SettingsScreen(
            settings = ServerSettingsEntity(),
            voiceState = VoiceAnnouncementState(),
            databaseSummary = DatabaseSummary(gameCount = 3, cardCount = 24, callCount = 112, winnerCount = 4),
            gameHistory = emptyList(),
            onSaveSettings = { _, _, _, _, _ -> },
            onUpdatePin = { _, _, _ -> },
            onRevokeAllSessions = {},
            onSetVoiceEnabled = {},
            onSetVoiceRate = {},
            onSetVoiceAnnounceWinners = {},
            onTestVoice = {},
            onRefreshBackupSummary = {},
            onExportBackup = {},
            onInspectBackupJson = { _, _ -> },
            onConfirmRestoreBackup = {},
            onShowMessage = {}
        )
    }
}
