package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VolumeOff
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.GameStatus
import com.example.domain.model.WinnerStatus
import com.example.ui.MainUiState
import com.example.ui.components.CustomPatternEditorDialog
import com.example.ui.components.GamePatternsDialog
import com.example.ui.components.WinnerInspectionDialog
import com.example.ui.components.WinnerReviewPanel
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun GameConsoleScreen(
    uiState: MainUiState,
    onCreateGame: (String, BingoFormat, Int) -> Unit,
    onStartOrResumeGame: () -> Unit,
    onPauseGame: () -> Unit,
    onFinishGame: () -> Unit,
    onCallNextRandom: () -> Unit,
    onCallSpecificNumber: (Int) -> Unit,
    onToggleAutoCaller: () -> Unit,
    onSelectAutoInterval: (Int) -> Unit,
    onUpdateGamePatterns: (List<String>) -> Unit,
    onCreateCustom75Pattern: (String, List<List<Int>>) -> Unit,
    onCreateCustom90Pattern: (String, List<Int>) -> Unit,
    onDeleteCustomPattern: (String) -> Unit,
    onConfirmWinner: (String) -> Unit,
    onOverrideWinner: (String, WinnerStatus, String) -> Unit,
    onToggleVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val game = uiState.currentGame
    val status = GameStatus.fromStored(game?.status ?: GameStatus.WAITING.name)
    val format = uiState.currentFormat
    val calledList = uiState.calledNumbers
    val calledSet = remember(calledList) { calledList.mapTo(HashSet()) { it.number } }
    val lastCall = calledList.lastOrNull()

    var showCreateDialog by remember { mutableStateOf(false) }
    var showManualCallDialog by remember { mutableStateOf(false) }
    var showPatternsDialog by remember { mutableStateOf(false) }
    var showCustomPatternEditor by remember { mutableStateOf(false) }
    var inspectedWinnerId by remember { mutableStateOf<String?>(null) }

    val inspectedWinner: WinnerRecordEntity? = remember(inspectedWinnerId, uiState.winners) {
        uiState.winners.firstOrNull { it.winnerId == inspectedWinnerId }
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
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Game Header, Active Patterns & Lifecycle Controls
            GameLifecycleCard(
                game = game,
                status = status,
                format = format,
                activePatterns = uiState.activePatterns,
                onNewGame = { showCreateDialog = true },
                onManagePatterns = { showPatternsDialog = true },
                onStartOrResume = onStartOrResumeGame,
                onPause = onPauseGame,
                onFinish = onFinishGame
            )

            // 1b. Detected Winners & Near-Bingo Watch (shown immediately when active)
            WinnerReviewPanel(
                winners = uiState.winners,
                nearBingoAlerts = uiState.nearBingoAlerts,
                format = format,
                onInspectWinner = { inspectedWinnerId = it.winnerId }
            )

            // 2. Game Metrics Strip (Players / Assigned / Active / Remaining)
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
                    GameStatCell(stringResource(R.string.metric_registered_players), uiState.registeredPlayerCount.toString(), Modifier.weight(1f))
                    GameStatCell(stringResource(R.string.metric_assigned_cards), uiState.assignedCardCount.toString(), Modifier.weight(1f))
                    GameStatCell(stringResource(R.string.metric_active_cards), uiState.activeCardCount.toString(), Modifier.weight(1f))
                    GameStatCell(stringResource(R.string.metric_remaining_balls), uiState.remainingNumberCount.toString(), Modifier.weight(1f))
                }
            }

            // 3. Number Caller Deck (Hero Last Called + Manual & Random Draw)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.label_last_called),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = lastCall?.callLabel ?: stringResource(R.string.label_no_calls_yet),
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = if (lastCall != null) JetBrainsMonoFontFamily else MaterialTheme.typography.headlineSmall.fontFamily,
                                    fontSize = if (lastCall != null) 42.sp else 22.sp
                                ),
                                color = if (lastCall != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("last_called_number_text")
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = onToggleVoice,
                                modifier = Modifier.testTag("toggle_voice_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.voiceState.enabled) {
                                        Icons.Outlined.VolumeUp
                                    } else {
                                        Icons.Outlined.VolumeOff
                                    },
                                    contentDescription = stringResource(R.string.cd_toggle_voice),
                                    tint = if (uiState.voiceState.enabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        text = "${calledList.size} / ${format.maxNumber}",
                                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = format.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onCallNextRandom,
                            enabled = status == GameStatus.ACTIVE && uiState.remainingNumberCount > 0,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("call_next_number_button")
                        ) {
                            Icon(Icons.Outlined.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_call_next))
                        }

                        OutlinedButton(
                            onClick = { showManualCallDialog = true },
                            enabled = status == GameStatus.ACTIVE && uiState.remainingNumberCount > 0,
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("manual_call_button")
                        ) {
                            Icon(Icons.Outlined.Dialpad, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_manual_call))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Auto-Caller Strip
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Timer,
                                    contentDescription = null,
                                    tint = if (uiState.autoCallerState.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(R.string.label_auto_caller),
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }

                            OutlinedButton(
                                onClick = onToggleAutoCaller,
                                enabled = status == GameStatus.ACTIVE && uiState.remainingNumberCount > 0,
                                colors = if (uiState.autoCallerState.isRunning) {
                                    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                } else {
                                    ButtonDefaults.outlinedButtonColors()
                                },
                                modifier = Modifier.height(48.dp).testTag("toggle_auto_caller_button")
                            ) {
                                Text(
                                    text = if (uiState.autoCallerState.isRunning) {
                                        stringResource(R.string.action_auto_call_stop)
                                    } else {
                                        stringResource(R.string.action_auto_call_start)
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(3, 5, 8, 12, 15).forEach { seconds ->
                                FilterChip(
                                    selected = uiState.autoCallerState.intervalSeconds == seconds,
                                    onClick = { onSelectAutoInterval(seconds) },
                                    label = { Text("${seconds}s") }
                                )
                            }
                        }
                    }
                }
            }

            // 4. Recent Called Numbers Strip
            if (calledList.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.label_recent_calls),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        calledList.asReversed().take(20).forEachIndexed { index, call ->
                            Surface(
                                color = if (index == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Text(
                                    text = call.callLabel,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = if (index == 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 5. Full Master Caller Board (75-ball B-I-N-G-O or 90-ball 1-90)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${stringResource(R.string.label_master_board)} (${format.label})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    MasterCallerBoard(
                        format = format,
                        calledNumbers = calledSet,
                        lastCalled = lastCall?.number
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showCreateDialog) {
        CreateGameDialog(
            defaultFormat = format,
            defaultMaxCards = uiState.settings.defaultMaxCardsPerPlayer,
            onDismiss = { showCreateDialog = false },
            onConfirm = { title, selectedFormat, maxCards ->
                onCreateGame(title, selectedFormat, maxCards)
                showCreateDialog = false
            }
        )
    }

    if (showManualCallDialog) {
        ManualCallDialog(
            format = format,
            onDismiss = { showManualCallDialog = false },
            onCall = { number ->
                onCallSpecificNumber(number)
                showManualCallDialog = false
            }
        )
    }

    if (showPatternsDialog) {
        GamePatternsDialog(
            format = format,
            availablePatterns = uiState.availablePatterns,
            activePatternIds = uiState.activePatterns.mapTo(HashSet()) { it.patternId },
            onDismiss = { showPatternsDialog = false },
            onSaveActivePatterns = { ids ->
                onUpdateGamePatterns(ids)
                showPatternsDialog = false
            },
            onCreateCustomPatternClick = {
                showPatternsDialog = false
                showCustomPatternEditor = true
            },
            onDeleteCustomPattern = onDeleteCustomPattern
        )
    }

    if (showCustomPatternEditor) {
        CustomPatternEditorDialog(
            format = format,
            onDismiss = { showCustomPatternEditor = false },
            onSave75Pattern = { name, mask ->
                onCreateCustom75Pattern(name, mask)
                showCustomPatternEditor = false
                showPatternsDialog = true
            },
            onSave90Pattern = { name, rows ->
                onCreateCustom90Pattern(name, rows)
                showCustomPatternEditor = false
                showPatternsDialog = true
            }
        )
    }

    if (inspectedWinner != null) {
        val winnerCard = uiState.cards.firstOrNull { it.cardId == inspectedWinner.cardId }
        WinnerInspectionDialog(
            winner = inspectedWinner,
            card = winnerCard,
            calledNumbers = calledSet,
            format = format,
            onDismiss = { inspectedWinnerId = null },
            onConfirmWinner = onConfirmWinner,
            onOverrideWinner = onOverrideWinner
        )
    }
}

@Composable
private fun GameLifecycleCard(
    game: GameEntity?,
    status: GameStatus,
    format: BingoFormat,
    activePatterns: List<WinningPatternEntity>,
    onNewGame: () -> Unit,
    onManagePatterns: () -> Unit,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onFinish: () -> Unit
) {
    val badgeBg = when (status) {
        GameStatus.ACTIVE -> MaterialTheme.colorScheme.primaryContainer
        GameStatus.PAUSED -> MaterialTheme.colorScheme.tertiaryContainer
        GameStatus.WAITING -> MaterialTheme.colorScheme.secondaryContainer
        GameStatus.FINISHED -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeInk = when (status) {
        GameStatus.ACTIVE -> MaterialTheme.colorScheme.onPrimaryContainer
        GameStatus.PAUSED -> MaterialTheme.colorScheme.onTertiaryContainer
        GameStatus.WAITING -> MaterialTheme.colorScheme.onSecondaryContainer
        GameStatus.FINISHED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = game?.title ?: stringResource(R.string.game_console_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${format.label} • Code ${game?.gameCode ?: "------"} • Max ${game?.maxCardsPerPlayer ?: 4} cards/player",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(color = badgeBg, shape = CircleShape, modifier = Modifier.testTag("game_status_badge")) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(badgeInk))
                        Text(
                            text = status.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeInk
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (status) {
                    GameStatus.WAITING, GameStatus.PAUSED -> {
                        Button(
                            onClick = onStartOrResume,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("start_game_button")
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                if (status == GameStatus.WAITING) {
                                    stringResource(R.string.action_start_game)
                                } else {
                                    stringResource(R.string.action_resume_game)
                                }
                            )
                        }
                    }
                    GameStatus.ACTIVE -> {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier.weight(1f).height(48.dp).testTag("pause_game_button")
                        ) {
                            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_pause_game))
                        }
                    }
                    GameStatus.FINISHED -> {}
                }

                if (status == GameStatus.ACTIVE || status == GameStatus.PAUSED) {
                    OutlinedButton(
                        onClick = onFinish,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.height(48.dp).testTag("finish_game_button")
                    ) {
                        Icon(Icons.Outlined.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_finish_game))
                    }
                }

                OutlinedButton(
                    onClick = onNewGame,
                    modifier = Modifier.height(48.dp).testTag("new_game_button")
                ) {
                    Text(stringResource(R.string.action_new_game))
                }
            }

            // Active Winning Patterns Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (activePatterns.isEmpty()) {
                        Text(
                            text = "Default winning pattern active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        activePatterns.forEach { pattern ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = pattern.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onManagePatterns,
                    modifier = Modifier.height(48.dp).testTag("manage_patterns_button")
                ) {
                    Icon(Icons.Outlined.Category, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_manage_patterns))
                }
            }
        }
    }
}

@Composable
private fun MasterCallerBoard(
    format: BingoFormat,
    calledNumbers: Set<Int>,
    lastCalled: Int?
) {
    val rows = remember(format) {
        when (format) {
            BingoFormat.BALL_75 -> listOf(
                "B" to (1..15).toList(),
                "I" to (16..30).toList(),
                "N" to (31..45).toList(),
                "G" to (46..60).toList(),
                "O" to (61..75).toList()
            )
            BingoFormat.BALL_90 -> (0 until 9).map { band ->
                val start = band * 10 + 1
                val end = (band + 1) * 10
                "${start}" to (start..end).toList()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (prefix, numbers) ->
            val chunkSize = if (format == BingoFormat.BALL_75) 15 else 10
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (format == BingoFormat.BALL_75) {
                    Box(
                        modifier = Modifier
                            .width(22.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = prefix,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                numbers.take(chunkSize).forEach { num ->
                    val isCalled = num in calledNumbers
                    val isLast = num == lastCalled
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(
                                color = when {
                                    isLast -> MaterialTheme.colorScheme.primary
                                    isCalled -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                },
                                shape = MaterialTheme.shapes.small
                            )
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = num.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = if (format == BingoFormat.BALL_75) 10.sp else 11.sp,
                                fontWeight = if (isCalled) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = when {
                                isLast -> MaterialTheme.colorScheme.onPrimary
                                isCalled -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GameStatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CreateGameDialog(
    defaultFormat: BingoFormat,
    defaultMaxCards: Int,
    onDismiss: () -> Unit,
    onConfirm: (String, BingoFormat, Int) -> Unit
) {
    var title by rememberSaveable { mutableStateOf("Friday Night Bingo") }
    var format by rememberSaveable { mutableStateOf(defaultFormat) }
    var maxCards by rememberSaveable { mutableIntStateOf(defaultMaxCards.coerceIn(1, 20)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_create_game_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 48) title = it },
                    label = { Text(stringResource(R.string.label_game_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_game_title_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = format == BingoFormat.BALL_75,
                        onClick = { format = BingoFormat.BALL_75 },
                        label = { Text(stringResource(R.string.format_75_ball)) }
                    )
                    FilterChip(
                        selected = format == BingoFormat.BALL_90,
                        onClick = { format = BingoFormat.BALL_90 },
                        label = { Text(stringResource(R.string.format_90_ball)) }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.metric_card_limit), style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (maxCards > 1) maxCards-- }, enabled = maxCards > 1) {
                            Icon(Icons.Outlined.Remove, contentDescription = "Decrease limit")
                        }
                        Text(
                            text = maxCards.toString(),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                        )
                        IconButton(onClick = { if (maxCards < 20) maxCards++ }, enabled = maxCards < 20) {
                            Icon(Icons.Outlined.Add, contentDescription = "Increase limit")
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.create_game_same_code_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(title, format, maxCards) },
                enabled = title.trim().length >= 2,
                modifier = Modifier.testTag("confirm_create_game_button")
            ) {
                Text(stringResource(R.string.action_create_game))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
private fun ManualCallDialog(
    format: BingoFormat,
    onDismiss: () -> Unit,
    onCall: (Int) -> Unit
) {
    var input by rememberSaveable { mutableStateOf("") }
    val parsed = input.toIntOrNull()
    val valid = parsed != null && parsed in 1..format.maxNumber

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_manual_call_title)) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { if (it.length <= 2 && it.all { c -> c.isDigit() }) input = it },
                label = { Text("${stringResource(R.string.label_number_input)} (1–${format.maxNumber})") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("manual_call_number_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { parsed?.let(onCall) },
                enabled = valid,
                modifier = Modifier.testTag("confirm_manual_call_button")
            ) {
                Text(stringResource(R.string.action_call_number))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Preview(showBackground = true)
@Composable
private fun GameConsolePreview() {
    BingoServerTheme {
        GameConsoleScreen(
            uiState = MainUiState(
                isInitialized = true,
                currentGame = GameEntity("g1", "K7M4P9", "Friday Night Bingo", "BALL_75", 4, "ACTIVE", 0L, 0L),
                calledNumbers = listOf(
                    CalledNumberEntity("c1", "g1", 1, 12, "B-12", null, "MANUAL", 0L),
                    CalledNumberEntity("c2", "g1", 2, 41, "N-41", null, "MANUAL", 0L)
                )
            ),
            onCreateGame = { _, _, _ -> },
            onStartOrResumeGame = {},
            onPauseGame = {},
            onFinishGame = {},
            onCallNextRandom = {},
            onCallSpecificNumber = {},
            onToggleAutoCaller = {},
            onSelectAutoInterval = {},
            onUpdateGamePatterns = {},
            onCreateCustom75Pattern = { _, _ -> },
            onCreateCustom90Pattern = { _, _ -> },
            onDeleteCustomPattern = {},
            onConfirmWinner = {},
            onOverrideWinner = { _, _, _ -> },
            onToggleVoice = {}
        )
    }
}
