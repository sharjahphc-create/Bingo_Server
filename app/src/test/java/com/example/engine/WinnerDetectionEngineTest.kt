package com.example.engine

import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.CardStatus
import com.example.domain.model.PatternRuleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WinnerDetectionEngineTest {

    private val sample75Grid = listOf(
        listOf(1, 16, 31, 46, 61),
        listOf(2, 17, 32, 47, 62),
        listOf(3, 18, 0, 48, 63),
        listOf(4, 19, 34, 49, 64),
        listOf(5, 20, 35, 50, 65)
    )

    private val sample90Grid = listOf(
        listOf(1, 12, 0, 31, 0, 52, 0, 71, 0),
        listOf(0, 15, 23, 0, 44, 0, 62, 0, 81),
        listOf(7, 0, 29, 0, 49, 0, 68, 0, 89)
    )

    private fun preset(id: String): WinningPatternEntity =
        PatternPresets.allPresets().first { it.patternId == id }

    @Test
    fun ball75_evaluatesLineFourCornersFullHouseCustomMaskAndNearBingo() {
        val anyLine = preset(PatternPresets.PRESET_75_ANY_LINE)
        val fourCorners = preset(PatternPresets.PRESET_75_FOUR_CORNERS)
        val fullHouse = preset(PatternPresets.PRESET_75_FULL_HOUSE)
        val wrongFormatPattern = preset(PatternPresets.PRESET_90_LINE_1)

        // Diagonal with center FREE: needs 1, 17, 49, 65. With 3 called -> 1 away (near bingo)
        val nearEval = WinnerDetectionEngine.evaluateCard(
            cardFormat = BingoFormat.BALL_75,
            grid = sample75Grid,
            calledNumbers = setOf(1, 17, 49),
            pattern = anyLine
        )
        assertFalse(nearEval.isCompleted)
        assertEquals(1, nearEval.remainingCount)
        assertEquals(listOf(65), nearEval.missingNumbers)

        // Call 65 -> diagonal complete (center FREE counted automatically)
        val winEval = WinnerDetectionEngine.evaluateCard(
            cardFormat = BingoFormat.BALL_75,
            grid = sample75Grid,
            calledNumbers = setOf(1, 17, 49, 65),
            pattern = anyLine
        )
        assertTrue(winEval.isCompleted)
        assertEquals(0, winEval.remainingCount)
        assertEquals(5, winEval.matchedCells.size)

        // Four Corners
        val cornersWin = WinnerDetectionEngine.evaluateCard(
            cardFormat = BingoFormat.BALL_75,
            grid = sample75Grid,
            calledNumbers = setOf(1, 61, 5, 65),
            pattern = fourCorners
        )
        assertTrue(cornersWin.isCompleted)
        assertEquals(4, cornersWin.matchedCells.size)

        // Custom 5x5 Postage Stamp (top-left 2x2)
        val stampMask = List(5) { r -> List(5) { c -> if (r <= 1 && c <= 1) 1 else 0 } }
        val stampPattern = WinningPatternEntity(
            patternId = "custom_stamp",
            name = "Postage Stamp",
            bingoFormat = BingoFormat.BALL_75.name,
            ruleType = PatternRuleType.CUSTOM_MASK.name,
            patternMask = PatternMaskSerializer.encode75Mask(stampMask),
            isPreset = false,
            createdAt = 10L
        )
        assertFalse(
            WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_75, sample75Grid, setOf(1, 16, 2), stampPattern).isCompleted
        )
        assertTrue(
            WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_75, sample75Grid, setOf(1, 16, 2, 17), stampPattern).isCompleted
        )

        // Full House requires all 24 non-FREE numbers
        val all24 = sample75Grid.flatten().filter { it > 0 }.toSet()
        assertFalse(
            WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_75, sample75Grid, all24 - 65, fullHouse).isCompleted
        )
        assertTrue(
            WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_75, sample75Grid, all24, fullHouse).isCompleted
        )

        // Cross-format isolation: 90-ball pattern never matches 75-ball card
        val crossFormat = WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_75, sample75Grid, all24, wrongFormatPattern)
        assertFalse(crossFormat.isCompleted)
        assertEquals(Int.MAX_VALUE, crossFormat.remainingCount)
    }

    @Test
    fun ball90_evaluates1Line2LinesFullHouseFourCornersCustomRowsAndNearBingo() {
        val line1 = preset(PatternPresets.PRESET_90_LINE_1)
        val line2 = preset(PatternPresets.PRESET_90_LINE_2)
        val fullHouse90 = preset(PatternPresets.PRESET_90_FULL_HOUSE)
        val fourCorners90 = preset(PatternPresets.PRESET_90_FOUR_CORNERS)
        val wrongFormatPattern = preset(PatternPresets.PRESET_75_ANY_LINE)

        val row0 = setOf(1, 12, 31, 52, 71)
        val row1 = setOf(15, 23, 44, 62, 81)
        val row2 = setOf(7, 29, 49, 68, 89)

        // 4 of 5 in row0 -> near bingo
        val near1 = WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 - 71, line1)
        assertFalse(near1.isCompleted)
        assertEquals(1, near1.remainingCount)
        assertEquals(listOf(71), near1.missingNumbers)

        // Complete row0 -> 1 Line wins, 2 Lines does not
        assertTrue(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0, line1).isCompleted)
        assertFalse(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0, line2).isCompleted)

        // Complete row0 + row2 -> 2 Lines wins, Full House does not
        assertTrue(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row2, line2).isCompleted)
        assertFalse(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row2, fullHouse90).isCompleted)

        // Complete all 3 rows -> Full House wins
        assertTrue(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row1 + row2, fullHouse90).isCompleted)

        // 90-Ball Four Corners: first & last of row0 (1, 71) + first & last of row2 (7, 89)
        assertTrue(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, setOf(1, 71, 7, 89), fourCorners90).isCompleted)

        // Custom rows [0, 2]
        val topAndBottom = WinningPatternEntity(
            patternId = "custom_90_tb",
            name = "Top & Bottom",
            bingoFormat = BingoFormat.BALL_90.name,
            ruleType = PatternRuleType.CUSTOM_ROWS_90.name,
            patternMask = PatternMaskSerializer.encode90Rows(listOf(0, 2)),
            isPreset = false,
            createdAt = 10L
        )
        assertFalse(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row1, topAndBottom).isCompleted)
        assertTrue(WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row2, topAndBottom).isCompleted)

        // Cross-format isolation: 75-ball pattern rejected on 90-ball ticket
        val cross = WinnerDetectionEngine.evaluateCard(BingoFormat.BALL_90, sample90Grid, row0 + row1 + row2, wrongFormatPattern)
        assertFalse(cross.isCompleted)
    }

    @Test
    fun multiWinnerAndMultiCardPerPlayer_evaluatedIndependently() {
        val corners = preset(PatternPresets.PRESET_75_FOUR_CORNERS)
        val gridA = sample75Grid // corners: 1, 61, 5, 65
        val gridB = listOf(
            listOf(1, 19, 33, 48, 61),
            listOf(6, 21, 36, 51, 66),
            listOf(7, 22, 0, 52, 67),
            listOf(8, 23, 37, 53, 68),
            listOf(5, 24, 38, 54, 65)
        ) // different card with same corners 1, 61, 5, 65

        val player1 = PlayerEntity("p1", "g1", "Maya", "maya", "CONNECTED", 0L, 0L, false)
        val player2 = PlayerEntity("p2", "g1", "Leo", "leo", "CONNECTED", 0L, 0L, false)

        val cards = listOf(
            BingoCardEntity("c1", "g1", "p1", 1, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridA), "fp1", 0L, CardStatus.ACTIVE.name),
            BingoCardEntity("c2", "g1", "p1", 2, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridB), "fp2", 0L, CardStatus.ACTIVE.name),
            BingoCardEntity("c3", "g1", "p2", 3, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridA), "fp3", 0L, CardStatus.ACTIVE.name),
            BingoCardEntity("c4", "g1", "p2", 4, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridA), "fp4", 0L, CardStatus.VOIDED.name)
        )

        // On 3 corners called -> 3 active cards are near-bingo (voided card c4 ignored)
        val nearSnap = WinnerDetectionEngine.evaluateGame(
            cards = cards,
            playersById = mapOf("p1" to player1, "p2" to player2),
            calledNumbers = setOf(1, 61, 5),
            activePatterns = listOf(corners),
            existingWinners = emptyList()
        )
        assertTrue(nearSnap.newlyDetectedWinners.isEmpty())
        assertEquals(listOf(1, 2, 3), nearSnap.nearBingoAlerts.map { it.cardNumber })

        // On 4th corner (65) -> BOTH of Maya's cards (#1, #2) AND Leo's card (#3) win simultaneously!
        val winSnap = WinnerDetectionEngine.evaluateGame(
            cards = cards,
            playersById = mapOf("p1" to player1, "p2" to player2),
            calledNumbers = setOf(1, 61, 5, 65),
            activePatterns = listOf(corners),
            existingWinners = emptyList()
        )
        assertEquals(listOf(1, 2, 3), winSnap.newlyDetectedWinners.map { it.cardNumber })
        assertEquals(listOf("Maya", "Maya", "Leo"), winSnap.newlyDetectedWinners.map { it.playerDisplayName })

        // Existing winner records prevent duplicate re-detection on subsequent calls
        val recorded = winSnap.newlyDetectedWinners.map {
            WinnerRecordEntity(
                winnerId = "w_${it.cardId}",
                gameId = "g1",
                playerId = it.playerId,
                playerDisplayName = it.playerDisplayName,
                cardId = it.cardId,
                cardNumber = it.cardNumber,
                patternId = it.patternId,
                patternName = it.patternName,
                winningNumber = 65,
                winningCallOrder = 4,
                matchedCellsJson = "[]",
                status = "DETECTED",
                detectedAt = 100L
            )
        }
        val replaySnap = WinnerDetectionEngine.evaluateGame(
            cards = cards,
            playersById = mapOf("p1" to player1, "p2" to player2),
            calledNumbers = setOf(1, 61, 5, 65, 10),
            activePatterns = listOf(corners),
            existingWinners = recorded
        )
        assertTrue(replaySnap.newlyDetectedWinners.isEmpty())
    }
}
