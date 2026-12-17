package com.example.engine

import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.CardStatus
import com.example.domain.model.PatternRuleType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class GridCell(val row: Int, val col: Int)

data class PatternEvaluation(
    val isCompleted: Boolean,
    val remainingCount: Int,
    val missingNumbers: List<Int>,
    val matchedCells: List<GridCell>
)

data class DetectedWinnerCandidate(
    val playerId: String,
    val playerDisplayName: String,
    val cardId: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val matchedCells: List<GridCell>
)

data class NearBingoAlert(
    val playerId: String,
    val playerDisplayName: String,
    val cardId: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val missingNumber: Int
)

data class GameDetectionSnapshot(
    val newlyDetectedWinners: List<DetectedWinnerCandidate>,
    val nearBingoAlerts: List<NearBingoAlert>
)

object PatternMaskSerializer {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode75Mask(mask: List<List<Int>>): String = json.encodeToString(mask)

    fun decode75Mask(raw: String): List<List<Int>>? =
        runCatching { json.decodeFromString<List<List<Int>>>(raw) }.getOrNull()

    fun encode90Rows(rows: List<Int>): String = json.encodeToString(rows.distinct().sorted())

    fun decode90Rows(raw: String): List<Int>? =
        runCatching { json.decodeFromString<List<Int>>(raw) }.getOrNull()

    fun encodeMatchedCells(cells: List<GridCell>): String =
        json.encodeToString(cells.map { listOf(it.row, it.col) })

    fun decodeMatchedCells(raw: String): Set<Pair<Int, Int>> =
        runCatching {
            json.decodeFromString<List<List<Int>>>(raw)
                .mapNotNull { pair -> if (pair.size == 2) pair[0] to pair[1] else null }
                .toSet()
        }.getOrDefault(emptySet())
}

/**
 * Built-in preset winning patterns for 75-ball and 90-ball formats.
 * Strictly separated by BingoFormat.
 */
object PatternPresets {
    const val PRESET_75_ANY_LINE = "preset_75_any_line"
    const val PRESET_75_HORIZONTAL = "preset_75_horizontal"
    const val PRESET_75_VERTICAL = "preset_75_vertical"
    const val PRESET_75_DIAGONAL = "preset_75_diagonal"
    const val PRESET_75_FOUR_CORNERS = "preset_75_four_corners"
    const val PRESET_75_LETTER_X = "preset_75_letter_x"
    const val PRESET_75_LETTER_T = "preset_75_letter_t"
    const val PRESET_75_FULL_HOUSE = "preset_75_full_house"

    const val PRESET_90_LINE_1 = "preset_90_line_1"
    const val PRESET_90_LINE_2 = "preset_90_line_2"
    const val PRESET_90_FULL_HOUSE = "preset_90_full_house"
    const val PRESET_90_FOUR_CORNERS = "preset_90_four_corners"

    fun defaultPresetIdFor(format: BingoFormat): String = when (format) {
        BingoFormat.BALL_75 -> PRESET_75_ANY_LINE
        BingoFormat.BALL_90 -> PRESET_90_LINE_1
    }

    fun allPresets(createdAt: Long = 0L): List<WinningPatternEntity> {
        val letterXMask = List(5) { r ->
            List(5) { c -> if (r == c || r + c == 4) 1 else 0 }
        }
        val letterTMask = List(5) { r ->
            List(5) { c -> if (r == 0 || c == 2) 1 else 0 }
        }

        return listOf(
            WinningPatternEntity(
                patternId = PRESET_75_ANY_LINE,
                name = "Standard Line",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.ANY_LINE.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt
            ),
            WinningPatternEntity(
                patternId = PRESET_75_HORIZONTAL,
                name = "Horizontal Line",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.ANY_HORIZONTAL_LINE.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 1
            ),
            WinningPatternEntity(
                patternId = PRESET_75_VERTICAL,
                name = "Vertical Line",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.ANY_VERTICAL_LINE.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 2
            ),
            WinningPatternEntity(
                patternId = PRESET_75_DIAGONAL,
                name = "Diagonal",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.ANY_DIAGONAL.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 3
            ),
            WinningPatternEntity(
                patternId = PRESET_75_FOUR_CORNERS,
                name = "Four Corners",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.FOUR_CORNERS.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 4
            ),
            WinningPatternEntity(
                patternId = PRESET_75_LETTER_X,
                name = "Letter X",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.CUSTOM_MASK.name,
                patternMask = PatternMaskSerializer.encode75Mask(letterXMask),
                isPreset = true,
                createdAt = createdAt + 5
            ),
            WinningPatternEntity(
                patternId = PRESET_75_LETTER_T,
                name = "Letter T",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.CUSTOM_MASK.name,
                patternMask = PatternMaskSerializer.encode75Mask(letterTMask),
                isPreset = true,
                createdAt = createdAt + 6
            ),
            WinningPatternEntity(
                patternId = PRESET_75_FULL_HOUSE,
                name = "Full House (Blackout)",
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.FULL_HOUSE.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 7
            ),
            WinningPatternEntity(
                patternId = PRESET_90_LINE_1,
                name = "1 Line",
                bingoFormat = BingoFormat.BALL_90.name,
                ruleType = PatternRuleType.LINE_1.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 8
            ),
            WinningPatternEntity(
                patternId = PRESET_90_LINE_2,
                name = "2 Lines",
                bingoFormat = BingoFormat.BALL_90.name,
                ruleType = PatternRuleType.LINE_2.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 9
            ),
            WinningPatternEntity(
                patternId = PRESET_90_FULL_HOUSE,
                name = "Full House",
                bingoFormat = BingoFormat.BALL_90.name,
                ruleType = PatternRuleType.FULL_HOUSE_90.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 10
            ),
            WinningPatternEntity(
                patternId = PRESET_90_FOUR_CORNERS,
                name = "Four Corners (90-Ball)",
                bingoFormat = BingoFormat.BALL_90.name,
                ruleType = PatternRuleType.FOUR_CORNERS_90.name,
                patternMask = "",
                isPreset = true,
                createdAt = createdAt + 11
            )
        )
    }
}

/**
 * Dedicated 75-Ball winning pattern evaluator (5x5 grid with FREE center at (2, 2)).
 */
object Bingo75PatternEvaluator {

    private val horizontalLines: List<List<GridCell>> =
        (0 until 5).map { r -> (0 until 5).map { c -> GridCell(r, c) } }

    private val verticalLines: List<List<GridCell>> =
        (0 until 5).map { c -> (0 until 5).map { r -> GridCell(r, c) } }

    private val diagonalLines: List<List<GridCell>> = listOf(
        (0 until 5).map { i -> GridCell(i, i) },
        (0 until 5).map { i -> GridCell(i, 4 - i) }
    )

    private val fourCorners: List<GridCell> = listOf(
        GridCell(0, 0), GridCell(0, 4), GridCell(4, 0), GridCell(4, 4)
    )

    private val fullHouse: List<GridCell> =
        (0 until 5).flatMap { r -> (0 until 5).map { c -> GridCell(r, c) } }

    fun evaluate(
        grid: List<List<Int>>,
        calledNumbers: Set<Int>,
        pattern: WinningPatternEntity
    ): PatternEvaluation {
        if (grid.size != 5 || grid.any { it.size != 5 }) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }
        val rule = PatternRuleType.fromStored(pattern.ruleType, BingoFormat.BALL_75)
        if (rule.format != BingoFormat.BALL_75) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }

        val candidates: List<List<GridCell>> = when (rule) {
            PatternRuleType.ANY_HORIZONTAL_LINE -> horizontalLines
            PatternRuleType.ANY_VERTICAL_LINE -> verticalLines
            PatternRuleType.ANY_DIAGONAL -> diagonalLines
            PatternRuleType.ANY_LINE -> horizontalLines + verticalLines + diagonalLines
            PatternRuleType.FOUR_CORNERS -> listOf(fourCorners)
            PatternRuleType.FULL_HOUSE -> listOf(fullHouse)
            PatternRuleType.CUSTOM_MASK -> {
                val mask = PatternMaskSerializer.decode75Mask(pattern.patternMask)
                if (mask == null || mask.size != 5 || mask.any { it.size != 5 }) {
                    return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
                }
                val required = mutableListOf<GridCell>()
                for (r in 0 until 5) {
                    for (c in 0 until 5) {
                        if (mask[r][c] == 1) required.add(GridCell(r, c))
                    }
                }
                if (required.isEmpty()) {
                    return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
                }
                listOf(required)
            }
            else -> return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }

        var best: PatternEvaluation? = null
        for (cells in candidates) {
            val missing = mutableListOf<Int>()
            for (cell in cells) {
                val value = grid[cell.row][cell.col]
                val isFree = cell.row == 2 && cell.col == 2 && value == 0
                if (!isFree && value !in calledNumbers) {
                    missing.add(value)
                }
            }
            val candidateEval = PatternEvaluation(
                isCompleted = missing.isEmpty(),
                remainingCount = missing.size,
                missingNumbers = missing,
                matchedCells = cells
            )
            if (best == null || candidateEval.remainingCount < best.remainingCount) {
                best = candidateEval
            }
            if (candidateEval.isCompleted) {
                return candidateEval
            }
        }
        return best ?: PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
    }
}

/**
 * Dedicated 90-Ball winning pattern evaluator (3x9 ticket, 5 numbered cells per row).
 */
object Bingo90PatternEvaluator {

    fun evaluate(
        grid: List<List<Int>>,
        calledNumbers: Set<Int>,
        pattern: WinningPatternEntity
    ): PatternEvaluation {
        if (grid.size != 3 || grid.any { it.size != 9 }) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }
        val rule = PatternRuleType.fromStored(pattern.ruleType, BingoFormat.BALL_90)
        if (rule.format != BingoFormat.BALL_90) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }

        val rowCells: List<List<GridCell>> = (0 until 3).map { r ->
            (0 until 9).mapNotNull { c ->
                if (grid[r][c] > 0) GridCell(r, c) else null
            }
        }
        if (rowCells.any { it.isEmpty() }) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }

        val candidates: List<List<GridCell>> = when (rule) {
            PatternRuleType.LINE_1 -> listOf(rowCells[0], rowCells[1], rowCells[2])
            PatternRuleType.LINE_2 -> listOf(
                rowCells[0] + rowCells[1],
                rowCells[0] + rowCells[2],
                rowCells[1] + rowCells[2]
            )
            PatternRuleType.FULL_HOUSE_90 -> listOf(rowCells[0] + rowCells[1] + rowCells[2])
            PatternRuleType.FOUR_CORNERS_90 -> {
                val corners = listOf(
                    rowCells[0].first(),
                    rowCells[0].last(),
                    rowCells[2].first(),
                    rowCells[2].last()
                ).distinct()
                listOf(corners)
            }
            PatternRuleType.CUSTOM_ROWS_90 -> {
                val requiredRows = PatternMaskSerializer.decode90Rows(pattern.patternMask)
                    ?.filter { it in 0..2 }
                    ?.distinct()
                    .orEmpty()
                if (requiredRows.isEmpty()) {
                    return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
                }
                listOf(requiredRows.flatMap { rowCells[it] })
            }
            else -> return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }

        var best: PatternEvaluation? = null
        for (cells in candidates) {
            val missing = mutableListOf<Int>()
            for (cell in cells) {
                val value = grid[cell.row][cell.col]
                if (value !in calledNumbers) {
                    missing.add(value)
                }
            }
            val candidateEval = PatternEvaluation(
                isCompleted = missing.isEmpty(),
                remainingCount = missing.size,
                missingNumbers = missing,
                matchedCells = cells
            )
            if (best == null || candidateEval.remainingCount < best.remainingCount) {
                best = candidateEval
            }
            if (candidateEval.isCompleted) {
                return candidateEval
            }
        }
        return best ?: PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
    }
}

/**
 * Server-authoritative winner & near-bingo detection engine.
 * Evaluates every active card independently against every active winning pattern for the game.
 */
object WinnerDetectionEngine {

    fun evaluateCard(
        cardFormat: BingoFormat,
        grid: List<List<Int>>,
        calledNumbers: Set<Int>,
        pattern: WinningPatternEntity
    ): PatternEvaluation {
        if (pattern.bingoFormat != cardFormat.name) {
            return PatternEvaluation(false, Int.MAX_VALUE, emptyList(), emptyList())
        }
        return when (cardFormat) {
            BingoFormat.BALL_75 -> Bingo75PatternEvaluator.evaluate(grid, calledNumbers, pattern)
            BingoFormat.BALL_90 -> Bingo90PatternEvaluator.evaluate(grid, calledNumbers, pattern)
        }
    }

    fun evaluateGame(
        cards: List<BingoCardEntity>,
        playersById: Map<String, PlayerEntity>,
        calledNumbers: Set<Int>,
        activePatterns: List<WinningPatternEntity>,
        existingWinners: List<WinnerRecordEntity>
    ): GameDetectionSnapshot {
        if (activePatterns.isEmpty() || cards.isEmpty()) {
            return GameDetectionSnapshot(emptyList(), emptyList())
        }

        val alreadyWonKeys = existingWinners.mapTo(HashSet()) { "${it.cardId}|${it.patternId}" }
        val newWinners = mutableListOf<DetectedWinnerCandidate>()
        val nearBingo = mutableListOf<NearBingoAlert>()

        for (card in cards) {
            if (card.cardStatus == CardStatus.VOIDED.name) continue
            val player = playersById[card.playerId] ?: continue
            if (player.isRevoked) continue

            val cardFormat = BingoFormat.fromStored(card.bingoFormat)
            val grid = runCatching { BingoCardSerializer.decodeGrid(card.cardNumbers) }.getOrNull() ?: continue

            for (pattern in activePatterns) {
                if (pattern.bingoFormat != cardFormat.name) continue
                val key = "${card.cardId}|${pattern.patternId}"
                if (key in alreadyWonKeys) continue

                val evaluation = evaluateCard(cardFormat, grid, calledNumbers, pattern)
                if (evaluation.isCompleted) {
                    newWinners.add(
                        DetectedWinnerCandidate(
                            playerId = player.playerId,
                            playerDisplayName = player.displayName,
                            cardId = card.cardId,
                            cardNumber = card.cardNumber,
                            patternId = pattern.patternId,
                            patternName = pattern.name,
                            matchedCells = evaluation.matchedCells
                        )
                    )
                } else if (evaluation.remainingCount == 1 && evaluation.missingNumbers.size == 1) {
                    nearBingo.add(
                        NearBingoAlert(
                            playerId = player.playerId,
                            playerDisplayName = player.displayName,
                            cardId = card.cardId,
                            cardNumber = card.cardNumber,
                            patternId = pattern.patternId,
                            patternName = pattern.name,
                            missingNumber = evaluation.missingNumbers.first()
                        )
                    )
                }
            }
        }

        return GameDetectionSnapshot(
            newlyDetectedWinners = newWinners.sortedWith(compareBy({ it.cardNumber }, { it.patternName })),
            nearBingoAlerts = nearBingo.sortedWith(compareBy({ it.cardNumber }, { it.patternName }))
        )
    }
}
