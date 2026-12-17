package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.WinnerStatus
import com.example.engine.BingoFormatEngine
import com.example.engine.NearBingoAlert
import com.example.engine.PatternMaskSerializer
import com.example.ui.theme.JetBrainsMonoFontFamily

/**
 * Displays detected/confirmed/overridden winners and live near-bingo alerts
 * inside the Host Game Console.
 */
@Composable
fun WinnerReviewPanel(
    winners: List<WinnerRecordEntity>,
    nearBingoAlerts: List<NearBingoAlert>,
    format: BingoFormat,
    onInspectWinner: (WinnerRecordEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    if (winners.isEmpty() && nearBingoAlerts.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (winners.isNotEmpty()) {
            val pendingCount = winners.count { it.status == WinnerStatus.DETECTED.name }
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(
                    width = if (pendingCount > 0) 1.5.dp else 1.dp,
                    color = if (pendingCount > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth().testTag("winner_review_section")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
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
                                imageVector = Icons.Outlined.EmojiEvents,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.label_winners_section),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Text(
                            text = if (pendingCount > 0) "$pendingCount awaiting review" else "${winners.size} recorded",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (pendingCount > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    winners.forEach { winner ->
                        WinnerRowItem(
                            winner = winner,
                            format = format,
                            onClick = { onInspectWinner(winner) }
                        )
                    }
                }
            }
        }

        if (nearBingoAlerts.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("near_bingo_section")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${stringResource(R.string.label_near_bingo)} (${nearBingoAlerts.size})",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        nearBingoAlerts.take(12).forEach { alert ->
                            val neededLabel = BingoFormatEngine.generatorFor(format).formatCallLabel(alert.missingNumber)
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = "${alert.playerDisplayName} • #${alert.cardNumber} needs $neededLabel (${alert.patternName})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WinnerRowItem(
    winner: WinnerRecordEntity,
    format: BingoFormat,
    onClick: () -> Unit
) {
    val status = WinnerStatus.fromStored(winner.status)
    val badgeBg = when (status) {
        WinnerStatus.DETECTED -> MaterialTheme.colorScheme.tertiaryContainer
        WinnerStatus.CONFIRMED -> MaterialTheme.colorScheme.primaryContainer
        WinnerStatus.DISPUTED -> MaterialTheme.colorScheme.secondaryContainer
        WinnerStatus.DISQUALIFIED -> MaterialTheme.colorScheme.errorContainer
    }
    val badgeInk = when (status) {
        WinnerStatus.DETECTED -> MaterialTheme.colorScheme.onTertiaryContainer
        WinnerStatus.CONFIRMED -> MaterialTheme.colorScheme.onPrimaryContainer
        WinnerStatus.DISPUTED -> MaterialTheme.colorScheme.onSecondaryContainer
        WinnerStatus.DISQUALIFIED -> MaterialTheme.colorScheme.onErrorContainer
    }
    val callLabel = BingoFormatEngine.generatorFor(format).formatCallLabel(winner.winningNumber)

    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("winner_item_${winner.winnerId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${winner.playerDisplayName} • Card #${winner.cardNumber}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${winner.patternName} • Won on $callLabel (Call #${winner.winningCallOrder})",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!winner.overrideReason.isNullOrBlank()) {
                    Text(
                        text = "Note: ${winner.overrideReason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(color = badgeBg, shape = CircleShape) {
                Text(
                    text = status.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeInk,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

/**
 * Full winner inspection & audited admin override dialog.
 * Displays the winning card with winning pattern cells highlighted, plus Confirm / Dispute / Disqualify.
 */
@Composable
fun WinnerInspectionDialog(
    winner: WinnerRecordEntity,
    card: BingoCardEntity?,
    calledNumbers: Set<Int>,
    format: BingoFormat,
    onDismiss: () -> Unit,
    onConfirmWinner: (String) -> Unit,
    onOverrideWinner: (String, WinnerStatus, String) -> Unit
) {
    var pendingOverrideStatus by rememberSaveable(winner.winnerId) { mutableStateOf<WinnerStatus?>(null) }
    var overrideReason by rememberSaveable(winner.winnerId) { mutableStateOf(winner.overrideReason.orEmpty()) }
    val highlighted = remember(winner.matchedCellsJson) {
        PatternMaskSerializer.decodeMatchedCells(winner.matchedCellsJson)
    }
    val callLabel = BingoFormatEngine.generatorFor(format).formatCallLabel(winner.winningNumber)
    val currentStatus = WinnerStatus.fromStored(winner.status)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("${winner.playerDisplayName} • Card #${winner.cardNumber}")
                Text(
                    text = "${winner.patternName} • $callLabel (Call #${winner.winningCallOrder}) • ${currentStatus.name}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (card != null) {
                    BingoCardGridView(
                        card = card,
                        calledNumbers = calledNumbers,
                        highlightedCells = highlighted
                    )
                } else {
                    Text(
                        text = stringResource(R.string.label_card_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!winner.overrideReason.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Recorded reason: ${winner.overrideReason}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                HorizontalDivider()

                if (pendingOverrideStatus == null) {
                    Button(
                        onClick = { onConfirmWinner(winner.winnerId) },
                        enabled = currentStatus != WinnerStatus.CONFIRMED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("confirm_winner_button")
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_confirm_winner))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { pendingOverrideStatus = WinnerStatus.DISPUTED },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("dispute_winner_button")
                        ) {
                            Text(stringResource(R.string.action_dispute_winner))
                        }
                        OutlinedButton(
                            onClick = { pendingOverrideStatus = WinnerStatus.DISQUALIFIED },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("disqualify_winner_button")
                        ) {
                            Text(stringResource(R.string.action_disqualify_winner))
                        }
                    }
                } else {
                    val target = pendingOverrideStatus!!
                    Text(
                        text = "Record audit reason to mark as ${target.name}:",
                        style = MaterialTheme.typography.labelLarge
                    )
                    OutlinedTextField(
                        value = overrideReason,
                        onValueChange = { if (it.length <= 200) overrideReason = it },
                        label = { Text(stringResource(R.string.label_override_reason)) },
                        placeholder = { Text("e.g. Card voided before call / host verification") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("override_reason_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { pendingOverrideStatus = null },
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        Button(
                            onClick = {
                                onOverrideWinner(winner.winnerId, target, overrideReason)
                                pendingOverrideStatus = null
                            },
                            enabled = overrideReason.trim().length in 3..200,
                            colors = if (target == WinnerStatus.DISQUALIFIED) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("submit_winner_override_button")
                        ) {
                            Icon(Icons.Outlined.Gavel, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_submit_override))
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
