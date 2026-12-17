package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.BingoCardEntity
import com.example.domain.model.BingoFormat
import com.example.engine.BingoCardSerializer
import com.example.ui.theme.JetBrainsMonoFontFamily

/**
 * Renders a 75-ball (5x5) or 90-ball (3x9) Bingo card accurately without mixing format rules.
 * Optional [highlightedCells] spotlights winning pattern coordinates during winner inspection.
 */
@Composable
fun BingoCardGridView(
    card: BingoCardEntity,
    calledNumbers: Set<Int>,
    modifier: Modifier = Modifier,
    highlightedCells: Set<Pair<Int, Int>> = emptySet()
) {
    val format = remember(card.bingoFormat) { BingoFormat.fromStored(card.bingoFormat) }
    val grid = remember(card.cardNumbers) {
        runCatching { BingoCardSerializer.decodeGrid(card.cardNumbers) }.getOrDefault(emptyList())
    }

    when (format) {
        BingoFormat.BALL_75 -> Bingo75Grid(
            grid = grid,
            calledNumbers = calledNumbers,
            highlightedCells = highlightedCells,
            modifier = modifier
        )
        BingoFormat.BALL_90 -> Bingo90Grid(
            grid = grid,
            calledNumbers = calledNumbers,
            highlightedCells = highlightedCells,
            modifier = modifier
        )
    }
}

@Composable
private fun Bingo75Grid(
    grid: List<List<Int>>,
    calledNumbers: Set<Int>,
    highlightedCells: Set<Pair<Int, Int>>,
    modifier: Modifier = Modifier
) {
    val headers = listOf("B", "I", "N", "G", "O")
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            headers.forEach { letter ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.shapes.small
                        )
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = letter,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        grid.forEachIndexed { rowIdx, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                row.forEachIndexed { colIdx, value ->
                    val isFree = rowIdx == 2 && colIdx == 2 && value == 0
                    val isMarked = isFree || (value in calledNumbers)
                    val isWinningCell = (rowIdx to colIdx) in highlightedCells
                    Surface(
                        color = when {
                            isWinningCell -> MaterialTheme.colorScheme.tertiaryContainer
                            isFree -> MaterialTheme.colorScheme.primaryContainer
                            isMarked -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.background
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(
                            width = if (isWinningCell) 2.dp else if (isMarked) 1.5.dp else 1.dp,
                            color = when {
                                isWinningCell -> MaterialTheme.colorScheme.tertiary
                                isMarked -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier.weight(1f).aspectRatio(1.1f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (isFree) "FREE" else value.toString(),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = if (isFree) MaterialTheme.typography.labelSmall.fontFamily else JetBrainsMonoFontFamily,
                                    fontWeight = if (isMarked || isWinningCell) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = if (isFree) 10.sp else 13.sp
                                ),
                                color = when {
                                    isWinningCell -> MaterialTheme.colorScheme.onTertiaryContainer
                                    isMarked -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bingo90Grid(
    grid: List<List<Int>>,
    calledNumbers: Set<Int>,
    highlightedCells: Set<Pair<Int, Int>>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        grid.forEachIndexed { rowIdx, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                row.forEachIndexed { colIdx, value ->
                    val isBlank = value == 0
                    val isMarked = !isBlank && value in calledNumbers
                    val isWinningCell = !isBlank && (rowIdx to colIdx) in highlightedCells
                    Surface(
                        color = when {
                            isBlank -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            isWinningCell -> MaterialTheme.colorScheme.tertiaryContainer
                            isMarked -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.background
                        },
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(
                            width = if (isWinningCell) 2.dp else if (isMarked) 1.5.dp else 1.dp,
                            color = when {
                                isWinningCell -> MaterialTheme.colorScheme.tertiary
                                isMarked -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (!isBlank) {
                                Text(
                                    text = value.toString(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = if (isMarked || isWinningCell) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 12.sp
                                    ),
                                    color = when {
                                        isWinningCell -> MaterialTheme.colorScheme.onTertiaryContainer
                                        isMarked -> MaterialTheme.colorScheme.onPrimaryContainer
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
