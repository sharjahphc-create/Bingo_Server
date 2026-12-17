package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.WinnerStatus
import com.example.engine.BingoFormatEngine
import com.example.engine.CardProgressTelemetry
import com.example.engine.LiveMonitoringSnapshot
import com.example.engine.PatternMaskSerializer
import com.example.engine.PlayerMonitoringSummary
import com.example.ui.theme.JetBrainsMonoFontFamily

enum class MonitorFilter {
    ALL,
    NEAR_BINGO,
    WINNERS,
    CONNECTED,
    DISCONNECTED
}

/**
 * Phase 5 Live Administrator Monitoring Dashboard.
 * Displays live game KPIs, filterable player telemetry, and expandable card-level breakdowns
 * for players owning multiple cards, plus 1-tap card inspection.
 */
@Composable
fun LiveMonitorPanel(
    snapshot: LiveMonitoringSnapshot,
    cards: List<BingoCardEntity>,
    winners: List<WinnerRecordEntity>,
    calledNumbers: Set<Int>,
    format: BingoFormat,
    onConfirmWinner: (String) -> Unit,
    onOverrideWinner: (String, WinnerStatus, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by rememberSaveable { mutableStateOf(MonitorFilter.ALL) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var expandedPlayerIds by remember { mutableStateOf(setOf<String>()) }
    var inspectedCardId by remember { mutableStateOf<String?>(null) }
    var inspectedWinnerId by remember { mutableStateOf<String?>(null) }

    val cardsById = remember(cards) { cards.associateBy { it.cardId } }
    val winnersByCardId = remember(winners) {
        winners.filter { it.status == WinnerStatus.CONFIRMED.name || it.status == WinnerStatus.DETECTED.name }
            .groupBy { it.cardId }
    }

    val filteredPlayers = remember(snapshot.playerSummaries, selectedFilter, searchQuery) {
        val query = searchQuery.trim().lowercase()
        snapshot.playerSummaries.filter { player ->
            val matchesFilter = when (selectedFilter) {
                MonitorFilter.ALL -> true
                MonitorFilter.NEAR_BINGO -> player.nearBingoCardCount > 0
                MonitorFilter.WINNERS -> player.winningCardCount > 0
                MonitorFilter.CONNECTED -> player.connectionStatus == ConnectionStatus.CONNECTED
                MonitorFilter.DISCONNECTED -> player.connectionStatus != ConnectionStatus.CONNECTED
            }
            val matchesSearch = if (query.isEmpty()) {
                true
            } else {
                player.displayName.lowercase().contains(query) ||
                    player.cards.any { "#${it.cardNumber}".contains(query) || it.cardNumber.toString() == query }
            }
            matchesFilter && matchesSearch
        }
    }

    val inspectedWinner = remember(inspectedWinnerId, winners) {
        winners.firstOrNull { it.winnerId == inspectedWinnerId }
    }

    val inspectedCard = remember(inspectedCardId, cardsById) {
        inspectedCardId?.let { cardsById[it] }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("live_monitor_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Monitoring KPI Strip
        item(key = "kpi_strip") {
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
                    MonitorKpiCell(
                        label = stringResource(R.string.metric_connected_players),
                        value = "${snapshot.connectedPlayers}/${snapshot.registeredPlayers}",
                        accent = if (snapshot.connectedPlayers > 0) MonitorAccent.PRIMARY else MonitorAccent.NEUTRAL,
                        modifier = Modifier.weight(1f)
                    )
                    MonitorKpiCell(
                        label = stringResource(R.string.metric_assigned_cards),
                        value = "${snapshot.assignedCards}",
                        accent = MonitorAccent.NEUTRAL,
                        modifier = Modifier.weight(1f)
                    )
                    MonitorKpiCell(
                        label = stringResource(R.string.monitor_metric_near_bingo),
                        value = "${snapshot.nearBingoCardCount}",
                        accent = if (snapshot.nearBingoCardCount > 0) MonitorAccent.AMBER else MonitorAccent.NEUTRAL,
                        modifier = Modifier.weight(1f)
                    )
                    MonitorKpiCell(
                        label = stringResource(R.string.monitor_metric_winners),
                        value = "${snapshot.confirmedWinnerCount}/${snapshot.confirmedWinnerCount + snapshot.pendingWinnerCount}",
                        accent = if (snapshot.pendingWinnerCount > 0) {
                            MonitorAccent.AMBER
                        } else if (snapshot.confirmedWinnerCount > 0) {
                            MonitorAccent.PRIMARY
                        } else {
                            MonitorAccent.NEUTRAL
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 2. Active Winner Review Panel (if any detected/confirmed winners exist)
        if (winners.isNotEmpty()) {
            item(key = "winner_review_panel") {
                WinnerReviewPanel(
                    winners = winners,
                    nearBingoAlerts = emptyList(),
                    format = format,
                    onInspectWinner = { inspectedWinnerId = it.winnerId }
                )
            }
        }

        // 3. Search & Filter Bar
        item(key = "filter_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { if (it.length <= 32) searchQuery = it },
                    placeholder = { Text(stringResource(R.string.monitor_search_placeholder)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("monitor_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonitorFilterChip(
                        selected = selectedFilter == MonitorFilter.ALL,
                        label = "${stringResource(R.string.monitor_filter_all)} (${snapshot.registeredPlayers})",
                        testTag = "monitor_filter_all",
                        onClick = { selectedFilter = MonitorFilter.ALL }
                    )
                    MonitorFilterChip(
                        selected = selectedFilter == MonitorFilter.NEAR_BINGO,
                        label = "${stringResource(R.string.monitor_filter_near_bingo)} (${snapshot.nearBingoCardCount})",
                        testTag = "monitor_filter_near_bingo",
                        onClick = { selectedFilter = MonitorFilter.NEAR_BINGO }
                    )
                    MonitorFilterChip(
                        selected = selectedFilter == MonitorFilter.WINNERS,
                        label = "${stringResource(R.string.monitor_filter_winners)} (${snapshot.winningCards})",
                        testTag = "monitor_filter_winners",
                        onClick = { selectedFilter = MonitorFilter.WINNERS }
                    )
                    MonitorFilterChip(
                        selected = selectedFilter == MonitorFilter.CONNECTED,
                        label = "${stringResource(R.string.monitor_filter_connected)} (${snapshot.connectedPlayers})",
                        testTag = "monitor_filter_connected",
                        onClick = { selectedFilter = MonitorFilter.CONNECTED }
                    )
                    MonitorFilterChip(
                        selected = selectedFilter == MonitorFilter.DISCONNECTED,
                        label = "${stringResource(R.string.monitor_filter_disconnected)} (${snapshot.disconnectedPlayers})",
                        testTag = "monitor_filter_disconnected",
                        onClick = { selectedFilter = MonitorFilter.DISCONNECTED }
                    )
                }
            }
        }

        // 4. Player Progress Breakdown Rows
        if (filteredPlayers.isEmpty()) {
            item(key = "empty_state") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.monitor_empty_filter),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(filteredPlayers, key = { it.playerId }) { player ->
                val autoExpand = player.nearBingoCardCount > 0 || player.winningCardCount > 0
                val isExpanded = if (player.playerId in expandedPlayerIds) {
                    !autoExpand
                } else {
                    autoExpand
                }
                PlayerMonitorCard(
                    summary = player,
                    format = format,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedPlayerIds = if (player.playerId in expandedPlayerIds) {
                            expandedPlayerIds - player.playerId
                        } else {
                            expandedPlayerIds + player.playerId
                        }
                    },
                    onInspectCard = { cardTelemetry ->
                        val activeWinner = winnersByCardId[cardTelemetry.cardId]?.firstOrNull()
                        if (activeWinner != null) {
                            inspectedWinnerId = activeWinner.winnerId
                        } else {
                            inspectedCardId = cardTelemetry.cardId
                        }
                    }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (inspectedWinner != null) {
        WinnerInspectionDialog(
            winner = inspectedWinner,
            card = cardsById[inspectedWinner.cardId],
            calledNumbers = calledNumbers,
            format = format,
            onDismiss = { inspectedWinnerId = null },
            onConfirmWinner = { winnerId ->
                onConfirmWinner(winnerId)
                inspectedWinnerId = null
            },
            onOverrideWinner = { winnerId, status, reason ->
                onOverrideWinner(winnerId, status, reason)
                inspectedWinnerId = null
            }
        )
    }

    if (inspectedCard != null) {
        val ownerName = snapshot.playerSummaries
            .firstOrNull { it.playerId == inspectedCard.playerId }
            ?.displayName
            ?: "Player"
        val winningCells = winnersByCardId[inspectedCard.cardId]?.firstOrNull()?.let {
            PatternMaskSerializer.decodeMatchedCells(it.matchedCellsJson)
        }.orEmpty()

        Dialog(onDismissRequest = { inspectedCardId = null }) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "$ownerName · Card #${inspectedCard.cardNumber}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    BingoCardGridView(
                        card = inspectedCard,
                        calledNumbers = calledNumbers,
                        highlightedCells = winningCells,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { inspectedCardId = null },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
    }
}

private enum class MonitorAccent { NEUTRAL, PRIMARY, AMBER }

@Composable
private fun MonitorKpiCell(
    label: String,
    value: String,
    accent: MonitorAccent,
    modifier: Modifier = Modifier
) {
    val valueColor = when (accent) {
        MonitorAccent.PRIMARY -> MaterialTheme.colorScheme.primary
        MonitorAccent.AMBER -> MaterialTheme.colorScheme.tertiary
        MonitorAccent.NEUTRAL -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFontFamily),
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MonitorFilterChip(
    selected: Boolean,
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun PlayerMonitorCard(
    summary: PlayerMonitoringSummary,
    format: BingoFormat,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onInspectCard: (CardProgressTelemetry) -> Unit
) {
    val isConnected = summary.connectionStatus == ConnectionStatus.CONNECTED
    val highlightBorder = when {
        summary.winningCardCount > 0 -> MaterialTheme.colorScheme.primary
        summary.nearBingoCardCount > 0 -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(if (summary.winningCardCount > 0 || summary.nearBingoCardCount > 0) 1.5.dp else 1.dp, highlightBorder),
        modifier = Modifier.fillMaxWidth().testTag("monitor_player_${summary.playerId}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (isConnected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline
                        )
                )

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = summary.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val statusDetail = when {
                        summary.winningCardCount > 0 ->
                            "${summary.winningCardCount} winning card(s) · ${summary.bestPatternName.orEmpty()}"
                        summary.nearBingoCardCount > 0 ->
                            "${summary.nearBingoCardCount} card(s) 1 away · ${summary.bestPatternName.orEmpty()}"
                        summary.bestRemainingToWin != null ->
                            "Closest: ${summary.bestRemainingToWin} away (${summary.bestPatternName.orEmpty()})"
                        summary.assignedCardCount == 0 -> "No cards assigned"
                        else -> "${summary.assignedCardCount} card(s) assigned"
                    }
                    Text(
                        text = "${summary.assignedCardCount} card(s) · $statusDetail",
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            summary.winningCardCount > 0 -> MaterialTheme.colorScheme.primary
                            summary.nearBingoCardCount > 0 -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "Collapse cards" else "Expand cards",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (summary.cards.isEmpty()) {
                        Text(
                            text = stringResource(R.string.label_no_cards_assigned),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        summary.cards.forEach { card ->
                            CardProgressRow(
                                telemetry = card,
                                format = format,
                                onInspect = { onInspectCard(card) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardProgressRow(
    telemetry: CardProgressTelemetry,
    format: BingoFormat,
    onInspect: () -> Unit
) {
    val progressFraction = if (telemetry.totalNumbers > 0) {
        (telemetry.markedCount.toFloat() / telemetry.totalNumbers.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val badgeText = when {
        telemetry.winStatus == WinnerStatus.CONFIRMED -> "Official Winner"
        telemetry.winStatus == WinnerStatus.DETECTED -> "Bingo! Verify"
        telemetry.isNearBingo -> {
            val need = telemetry.missingNumbers.firstOrNull()?.let {
                BingoFormatEngine.generatorFor(format).formatCallLabel(it)
            }
            if (need != null) "1 Away · Needs $need" else "1 Away"
        }
        telemetry.remainingToWin != null -> "${telemetry.remainingToWin} away"
        else -> "Active"
    }

    val badgeBg = when {
        telemetry.winStatus == WinnerStatus.CONFIRMED -> MaterialTheme.colorScheme.primaryContainer
        telemetry.winStatus == WinnerStatus.DETECTED || telemetry.isNearBingo -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val badgeFg = when {
        telemetry.winStatus == WinnerStatus.CONFIRMED -> MaterialTheme.colorScheme.onPrimaryContainer
        telemetry.winStatus == WinnerStatus.DETECTED || telemetry.isNearBingo -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Card #${telemetry.cardNumber}",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(color = badgeBg, shape = CircleShape) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = if (telemetry.isNearBingo || telemetry.winStatus == WinnerStatus.DETECTED) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                Text(
                    text = "${telemetry.markedCount}/${telemetry.totalNumbers} marked" +
                        (telemetry.closestPatternName?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TextButton(
                onClick = onInspect,
                modifier = Modifier.height(48.dp).testTag("inspect_monitor_card_${telemetry.cardNumber}")
            ) {
                Icon(Icons.Outlined.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.action_inspect_card))
            }
        }
    }
}
