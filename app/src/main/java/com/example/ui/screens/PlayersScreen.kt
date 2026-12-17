package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCard
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.CardStatus
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.WinnerStatus
import com.example.engine.LiveMonitoringSnapshot
import com.example.ui.components.BingoCardGridView
import com.example.ui.components.LiveMonitorPanel
import com.example.ui.theme.BingoServerTheme
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PlayersScreen(
    players: List<PlayerEntity>,
    cards: List<BingoCardEntity>,
    winners: List<WinnerRecordEntity>,
    monitoringSnapshot: LiveMonitoringSnapshot,
    calledNumbers: Set<Int>,
    format: BingoFormat,
    maxCardsPerPlayer: Int,
    gameCode: String?,
    onAutoAssignToPlayer: (String, Int) -> Unit,
    onManualAssignToPlayer: (String, Int?) -> Unit,
    onAutoAssignAll: (Int) -> Unit,
    onVoidCard: (String) -> Unit,
    onRevokePlayer: (String) -> Unit,
    onConfirmWinner: (String) -> Unit,
    onOverrideWinner: (String, WinnerStatus, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedMode by rememberSaveable { mutableIntStateOf(0) } // 0 = Live Monitor, 1 = Manage Cards
    var pendingRevokePlayer by remember { mutableStateOf<PlayerEntity?>(null) }
    var assignTargetPlayer by remember { mutableStateOf<PlayerEntity?>(null) }
    var inspectTargetPlayer by remember { mutableStateOf<PlayerEntity?>(null) }
    var showAssignAllDialog by remember { mutableStateOf(false) }

    val cardsByPlayer = remember(cards) {
        cards.filter { it.cardStatus != CardStatus.VOIDED.name }.groupBy { it.playerId }
    }
    val registeredCount = players.count { !it.isRevoked }
    val assignedCount = cards.count { it.cardStatus != CardStatus.VOIDED.name }
    val activeCardCount = cards.count { it.cardStatus == CardStatus.ACTIVE.name }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.players_header_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "$registeredCount players • $assignedCount assigned ($activeCardCount active)${if (!gameCode.isNullOrBlank()) " • $gameCode" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (registeredCount > 0) {
                    OutlinedButton(
                        onClick = { showAssignAllDialog = true },
                        modifier = Modifier.height(48.dp).testTag("assign_all_players_button")
                    ) {
                        Icon(Icons.Outlined.AddCard, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_assign_all))
                    }
                }
            }

            if (players.isNotEmpty()) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 10.dp)
                ) {
                    SegmentedButton(
                        selected = selectedMode == 0,
                        onClick = { selectedMode = 0 },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        modifier = Modifier.testTag("mode_live_monitor_tab")
                    ) {
                        Text(stringResource(R.string.tab_live_monitor))
                    }
                    SegmentedButton(
                        selected = selectedMode == 1,
                        onClick = { selectedMode = 1 },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        modifier = Modifier.testTag("mode_manage_cards_tab")
                    ) {
                        Text(stringResource(R.string.tab_manage_cards))
                    }
                }
            }

            if (players.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.widthIn(max = 360.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = CircleShape
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Groups,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp).size(32.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.players_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.players_empty_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (selectedMode == 0) {
                LiveMonitorPanel(
                    snapshot = monitoringSnapshot,
                    cards = cards,
                    winners = winners,
                    calledNumbers = calledNumbers,
                    format = format,
                    onConfirmWinner = onConfirmWinner,
                    onOverrideWinner = onOverrideWinner,
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("players_list"),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(players, key = { it.playerId }) { player ->
                        val ownedCards = cardsByPlayer[player.playerId].orEmpty()
                        PlayerRowItem(
                            player = player,
                            cardCount = ownedCards.size,
                            maxCardsPerPlayer = maxCardsPerPlayer,
                            onInspectCards = { inspectTargetPlayer = player },
                            onAssignCards = { assignTargetPlayer = player },
                            onRequestRevoke = { pendingRevokePlayer = player }
                        )
                    }
                }
            }
        }
    }

    val revokeTarget = pendingRevokePlayer
    if (revokeTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingRevokePlayer = null },
            title = { Text(stringResource(R.string.revoke_dialog_title)) },
            text = { Text("${revokeTarget.displayName}: ${stringResource(R.string.revoke_dialog_message)}") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRevokePlayer(revokeTarget.playerId)
                        pendingRevokePlayer = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_revoke_player_button")
                ) {
                    Text(stringResource(R.string.action_confirm_revoke))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevokePlayer = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val assignPlayer = assignTargetPlayer
    if (assignPlayer != null) {
        val currentOwned = cardsByPlayer[assignPlayer.playerId].orEmpty().size
        AssignCardsDialog(
            playerName = assignPlayer.displayName,
            ownedCount = currentOwned,
            maxCards = maxCardsPerPlayer,
            onDismiss = { assignTargetPlayer = null },
            onAutoAssign = { count ->
                onAutoAssignToPlayer(assignPlayer.playerId, count)
                assignTargetPlayer = null
            },
            onManualAssign = { specificNumber ->
                onManualAssignToPlayer(assignPlayer.playerId, specificNumber)
                assignTargetPlayer = null
            }
        )
    }

    val inspectPlayer = inspectTargetPlayer
    if (inspectPlayer != null) {
        val playerCards = cardsByPlayer[inspectPlayer.playerId].orEmpty()
        PlayerCardsInspectorDialog(
            playerName = inspectPlayer.displayName,
            cards = playerCards,
            calledNumbers = calledNumbers,
            onVoidCard = onVoidCard,
            onDismiss = { inspectTargetPlayer = null }
        )
    }

    if (showAssignAllDialog) {
        AssignAllDialog(
            maxCards = maxCardsPerPlayer,
            onDismiss = { showAssignAllDialog = false },
            onConfirm = { targetCount ->
                onAutoAssignAll(targetCount)
                showAssignAllDialog = false
            }
        )
    }
}

@Composable
private fun PlayerRowItem(
    player: PlayerEntity,
    cardCount: Int,
    maxCardsPerPlayer: Int,
    onInspectCards: () -> Unit,
    onAssignCards: () -> Unit,
    onRequestRevoke: () -> Unit
) {
    val isConnected = !player.isRevoked && player.connectionStatus == ConnectionStatus.CONNECTED.name
    val statusLabel = when {
        player.isRevoked -> stringResource(R.string.status_revoked)
        isConnected -> stringResource(R.string.status_connected)
        else -> stringResource(R.string.status_disconnected)
    }
    val pillBg = when {
        player.isRevoked -> MaterialTheme.colorScheme.errorContainer
        isConnected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val pillInk = when {
        player.isRevoked -> MaterialTheme.colorScheme.onErrorContainer
        isConnected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onTertiaryContainer
    }

    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val seenText = remember(player.lastSeenAt) { timeFormatter.format(Date(player.lastSeenAt)) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = player.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(color = pillBg, shape = CircleShape) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = pillInk,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = CircleShape) {
                        Text(
                            text = "$cardCount/$maxCardsPerPlayer cards",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = seenText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!player.isRevoked) {
                IconButton(
                    onClick = onInspectCards,
                    modifier = Modifier.testTag("inspect_cards_${player.playerId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GridView,
                        contentDescription = stringResource(R.string.cd_inspect_cards),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onAssignCards,
                    enabled = cardCount < maxCardsPerPlayer,
                    modifier = Modifier.testTag("assign_cards_${player.playerId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddCard,
                        contentDescription = stringResource(R.string.cd_assign_cards),
                        tint = if (cardCount < maxCardsPerPlayer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                }
                IconButton(
                    onClick = onRequestRevoke,
                    modifier = Modifier.testTag("revoke_player_${player.playerId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Block,
                        contentDescription = stringResource(R.string.cd_revoke_player),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun AssignCardsDialog(
    playerName: String,
    ownedCount: Int,
    maxCards: Int,
    onDismiss: () -> Unit,
    onAutoAssign: (Int) -> Unit,
    onManualAssign: (Int?) -> Unit
) {
    val remaining = (maxCards - ownedCount).coerceAtLeast(0)
    var autoCount by rememberSaveable { mutableIntStateOf(remaining.coerceAtMost(1).coerceAtLeast(1)) }
    var manualNumberText by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(R.string.dialog_assign_cards_title)} — $playerName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "Currently holds $ownedCount / $maxCards card(s). Remaining allowance: $remaining.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.label_auto_assign_count), style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (autoCount > 1) autoCount-- }, enabled = autoCount > 1) {
                            Icon(Icons.Outlined.Remove, contentDescription = "Decrease count")
                        }
                        Text(
                            text = autoCount.toString(),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                        )
                        IconButton(onClick = { if (autoCount < remaining) autoCount++ }, enabled = autoCount < remaining) {
                            Icon(Icons.Outlined.Add, contentDescription = "Increase count")
                        }
                    }
                }

                Button(
                    onClick = { onAutoAssign(autoCount) },
                    enabled = remaining > 0,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("confirm_auto_assign_button")
                ) {
                    Text("${stringResource(R.string.action_auto_assign)} ($autoCount)")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                OutlinedTextField(
                    value = manualNumberText,
                    onValueChange = { if (it.length <= 5 && it.all { c -> c.isDigit() }) manualNumberText = it },
                    label = { Text(stringResource(R.string.label_manual_card_number)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    onClick = { onManualAssign(manualNumberText.toIntOrNull()) },
                    enabled = remaining > 0,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("confirm_manual_assign_button")
                ) {
                    Text(stringResource(R.string.action_manual_assign))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

@Composable
private fun AssignAllDialog(
    maxCards: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var target by rememberSaveable { mutableIntStateOf(maxCards.coerceAtMost(2)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_assign_all_title)) },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.label_cards_per_player), style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (target > 1) target-- }, enabled = target > 1) {
                        Icon(Icons.Outlined.Remove, contentDescription = "Decrease target")
                    }
                    Text(
                        text = target.toString(),
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                    )
                    IconButton(onClick = { if (target < maxCards) target++ }, enabled = target < maxCards) {
                        Icon(Icons.Outlined.Add, contentDescription = "Increase target")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(target) },
                modifier = Modifier.testTag("confirm_assign_all_button")
            ) {
                Text(stringResource(R.string.action_auto_assign))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
private fun PlayerCardsInspectorDialog(
    playerName: String,
    cards: List<BingoCardEntity>,
    calledNumbers: Set<Int>,
    onVoidCard: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "$playerName — ${stringResource(R.string.dialog_player_cards_title)} (${cards.size})",
                    style = MaterialTheme.typography.titleLarge
                )

                if (cards.isEmpty()) {
                    Text(
                        text = stringResource(R.string.label_no_cards_assigned),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        cards.forEach { card ->
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                shape = MaterialTheme.shapes.medium,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Card #${card.cardNumber}",
                                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                        )
                                        TextButton(
                                            onClick = { onVoidCard(card.cardId) },
                                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                                        ) {
                                            Text(stringResource(R.string.action_void_card))
                                        }
                                    }
                                    BingoCardGridView(card = card, calledNumbers = calledNumbers)
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlayersScreenPreview() {
    BingoServerTheme {
        PlayersScreen(
            players = listOf(
                PlayerEntity("1", "g1", "Jordan", "jordan", "CONNECTED", 1700000000000L, 1700000005000L),
                PlayerEntity("2", "g1", "Samira", "samira", "DISCONNECTED", 1700000001000L, 1700000009000L)
            ),
            cards = emptyList(),
            winners = emptyList(),
            monitoringSnapshot = LiveMonitoringSnapshot(),
            calledNumbers = emptySet(),
            format = BingoFormat.BALL_75,
            maxCardsPerPlayer = 4,
            gameCode = "K7M4P9",
            onAutoAssignToPlayer = { _, _ -> },
            onManualAssignToPlayer = { _, _ -> },
            onAutoAssignAll = {},
            onVoidCard = {},
            onRevokePlayer = {},
            onConfirmWinner = {},
            onOverrideWinner = { _, _, _ -> }
        )
    }
}
