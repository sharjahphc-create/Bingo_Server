package com.example.engine

import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.CardStatus
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.WinnerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMonitoringEngineTest {

    private fun preset(id: String) = PatternPresets.allPresets().first { it.patternId == id }

    @Test
    fun multiCardProgressAndLeaderboard_ranksWinnersAndNearBingoFirst() {
        val corners = preset(PatternPresets.PRESET_75_FOUR_CORNERS)

        val gridWin = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 65)
        ) // corners: 1, 61, 5, 65
        val gridNear = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(6, 21, 36, 51, 66),
            listOf(7, 22, 0, 52, 67),
            listOf(8, 23, 37, 53, 68),
            listOf(5, 24, 38, 54, 70)
        ) // corners: 1, 61, 5, 70 -> 1 away (needs 70)
        val gridFar = listOf(
            listOf(9, 25, 39, 55, 71),
            listOf(10, 26, 40, 56, 72),
            listOf(11, 27, 0, 57, 73),
            listOf(12, 28, 41, 58, 74),
            listOf(13, 29, 42, 59, 75)
        ) // corners: 9, 71, 13, 75 -> 4 away

        val players = listOf(
            PlayerEntity("p1", "g1", "Amina", "amina", "CONNECTED", 10L, 20L, false),
            PlayerEntity("p2", "g1", "Carlos", "carlos", "DISCONNECTED", 11L, 21L, false),
            PlayerEntity("p3", "g1", "RevokedUser", "revokeduser", "DISCONNECTED", 12L, 22L, true)
        )

        val cards = listOf(
            BingoCardEntity("c1", "g1", "p1", 1, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridWin), "fp1", 10L, CardStatus.WINNER.name),
            BingoCardEntity("c2", "g1", "p1", 2, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridNear), "fp2", 11L, CardStatus.ACTIVE.name),
            BingoCardEntity("c3", "g1", "p1", 3, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridFar), "fp3", 12L, CardStatus.VOIDED.name),
            BingoCardEntity("c4", "g1", "p2", 4, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridFar), "fp4", 13L, CardStatus.ACTIVE.name),
            BingoCardEntity("c5", "g1", "p3", 5, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridNear), "fp5", 14L, CardStatus.ACTIVE.name)
        )

        val winners = listOf(
            WinnerRecordEntity(
                winnerId = "w1",
                gameId = "g1",
                playerId = "p1",
                playerDisplayName = "Amina",
                cardId = "c1",
                cardNumber = 1,
                patternId = corners.patternId,
                patternName = corners.name,
                winningNumber = 65,
                winningCallOrder = 4,
                matchedCellsJson = "[[0,0],[0,4],[4,0],[4,4]]",
                status = WinnerStatus.CONFIRMED.name,
                detectedAt = 100L,
                reviewedAt = 110L
            )
        )

        val snapshot = LiveMonitoringEngine.computeSnapshot(
            players = players,
            cards = cards,
            calledNumbers = setOf(1, 61, 5, 65),
            activePatterns = listOf(corners),
            winners = winners
        )

        // Revoked player & voided card excluded from active monitoring
        assertEquals(2, snapshot.registeredPlayers)
        assertEquals(1, snapshot.connectedPlayers)
        assertEquals(1, snapshot.disconnectedPlayers)
        assertEquals(3, snapshot.assignedCards) // c1, c2, c4
        assertEquals(2, snapshot.activeCards) // c2, c4
        assertEquals(1, snapshot.winningCards) // c1
        assertEquals(1, snapshot.nearBingoCardCount) // c2
        assertEquals(1, snapshot.confirmedWinnerCount)
        assertEquals(0, snapshot.pendingWinnerCount)

        // Amina ranked first because she has a winner (remaining = 0) and a near-bingo card (remaining = 1)
        assertEquals("Amina", snapshot.playerSummaries.first().displayName)
        val amina = snapshot.playerSummaries.first()
        assertEquals(ConnectionStatus.CONNECTED, amina.connectionStatus)
        assertEquals(2, amina.cards.size)
        assertEquals(0, amina.cards[0].remainingToWin)
        assertEquals(WinnerStatus.CONFIRMED, amina.cards[0].winStatus)
        assertEquals(4, amina.cards[0].markedCount)
        assertEquals(24, amina.cards[0].totalNumbers)

        assertEquals(1, amina.cards[1].remainingToWin)
        assertTrue(amina.cards[1].isNearBingo)
        assertEquals(listOf(70), amina.cards[1].missingNumbers)
        assertEquals(3, amina.cards[1].markedCount)

        // Leaderboard ordered by remainingToWin ASC: c1 (0), c2 (1), c4 (4)
        assertEquals(listOf(1, 2, 4), snapshot.closestCardsLeaderboard.map { it.cardNumber })
    }

    @Test
    fun ball90MonitoringAndVoicePhrases_respectFormatSeparation() {
        val line1 = preset(PatternPresets.PRESET_90_LINE_1)
        val wrong75 = preset(PatternPresets.PRESET_75_FOUR_CORNERS)

        val grid90 = listOf(
            listOf(2, 0, 21, 0, 44, 0, 63, 0, 81),
            listOf(0, 14, 0, 35, 0, 52, 0, 76, 85),
            listOf(8, 0, 27, 0, 49, 0, 68, 79, 0)
        )
        val player = PlayerEntity("p90", "g90", "Nadia", "nadia", "CONNECTED", 10L, 20L, false)
        val card = BingoCardEntity("c90", "g90", "p90", 9, BingoFormat.BALL_90.name, BingoCardSerializer.encodeGrid(grid90), "fp90", 10L, CardStatus.ACTIVE.name)

        val snap = LiveMonitoringEngine.computeSnapshot(
            players = listOf(player),
            cards = listOf(card),
            calledNumbers = setOf(2, 21, 44, 63),
            activePatterns = listOf(line1, wrong75),
            winners = emptyList()
        )

        val cardTelemetry = snap.playerSummaries.first().cards.first()
        assertEquals(4, cardTelemetry.markedCount)
        assertEquals(15, cardTelemetry.totalNumbers)
        assertEquals(1, cardTelemetry.remainingToWin)
        assertTrue(cardTelemetry.isNearBingo)
        assertEquals(listOf(81), cardTelemetry.missingNumbers)
        assertEquals("1 Line", cardTelemetry.closestPatternName)

        // Voice phrase formatting keeps 75-ball and 90-ball distinct
        assertEquals("B, 12", VoicePhraseFormatter.formatCalledNumber(BingoFormat.BALL_75, 12, "B-12"))
        assertEquals("Number 81", VoicePhraseFormatter.formatCalledNumber(BingoFormat.BALL_90, 81, "81"))
        val winRecord = WinnerRecordEntity(
            winnerId = "w90",
            gameId = "g90",
            playerId = "p90",
            playerDisplayName = "Nadia",
            cardId = "c90",
            cardNumber = 9,
            patternId = line1.patternId,
            patternName = line1.name,
            winningNumber = 81,
            winningCallOrder = 5,
            matchedCellsJson = "[]",
            status = WinnerStatus.CONFIRMED.name,
            detectedAt = 1L
        )
        assertTrue(VoicePhraseFormatter.formatWinnerDetected(winRecord).contains("Nadia"))
        assertTrue(VoicePhraseFormatter.formatWinnerConfirmed(winRecord).contains("Card 9"))
        assertFalse(VoicePhraseFormatter.testPhrase().isBlank())
    }

    @Test
    fun computeTvTrackerEntries_evaluatesPatternsIndependentlyAndExcludesWonPairs() {
        val corners = preset(PatternPresets.PRESET_75_FOUR_CORNERS)
        val topRow = preset(PatternPresets.PRESET_75_ANY_LINE)

        // Card #3: missing only 1 corner (O-71), even though few other cells are marked -> 1 away on Four Corners!
        val gridCard3 = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 71)
        )
        // Card #8: missing 2 on Four Corners (N/A, needs 66, 75), missing 1 on row 2 (needs I-21)
        val gridCard8 = listOf(
            listOf(9, 25, 39, 55, 66),
            listOf(6, 21, 36, 51, 67),
            listOf(7, 22, 0, 52, 68),
            listOf(8, 23, 37, 53, 69),
            listOf(10, 24, 38, 54, 75)
        )

        val players = listOf(
            PlayerEntity("p1", "g1", "John", "john", "CONNECTED", 10L, 20L, false),
            PlayerEntity("p2", "g1", "Maria", "maria", "CONNECTED", 11L, 21L, false)
        )
        val cards = listOf(
            BingoCardEntity("c3", "g1", "p1", 3, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridCard3), "fp3", 10L, CardStatus.ACTIVE.name),
            BingoCardEntity("c8", "g1", "p2", 8, BingoFormat.BALL_75.name, BingoCardSerializer.encodeGrid(gridCard8), "fp8", 11L, CardStatus.ACTIVE.name)
        )
        // Already confirmed winner for Card #8 + topRow -> excluded from tracker, but Card #8 + Four Corners still tracked
        val winners = listOf(
            WinnerRecordEntity(
                winnerId = "w-old",
                gameId = "g1",
                playerId = "p2",
                playerDisplayName = "Maria",
                cardId = "c8",
                cardNumber = 8,
                patternId = topRow.patternId,
                patternName = topRow.name,
                winningNumber = 67,
                winningCallOrder = 6,
                matchedCellsJson = "[]",
                status = WinnerStatus.CONFIRMED.name,
                detectedAt = 100L
            )
        )

        val entries = LiveMonitoringEngine.computeTvTrackerEntries(
            players = players,
            cards = cards,
            calledNumbers = setOf(1, 61, 5, 9, 10, 6, 36, 51, 67),
            activePatterns = listOf(corners, topRow),
            winners = winners,
            format = BingoFormat.BALL_75,
            maxRemainingThreshold = 3,
            maxEntries = 8
        )

        // John Card #3 is 1 away for Four Corners (needs O-71), Maria Card #8 is 2 away for Four Corners (needs O-66, O-75)
        assertTrue(entries.isNotEmpty())
        val first = entries.first()
        assertEquals("John", first.playerDisplayName)
        assertEquals(3, first.cardNumber)
        assertEquals(corners.patternId, first.patternId)
        assertEquals(1, first.remainingCount)
        assertTrue(first.isOneAway)
        assertEquals(listOf("O-71"), first.neededLabels)

        val mariaCorners = entries.first { it.playerDisplayName == "Maria" && it.patternId == corners.patternId }
        assertEquals(8, mariaCorners.cardNumber)
        assertEquals(2, mariaCorners.remainingCount)
        assertFalse(mariaCorners.isOneAway)
        assertEquals(listOf("O-66", "O-75"), mariaCorners.neededLabels)

        // Confirmed win pair (c8 + topRow) must NOT be listed again
        assertFalse(entries.any { it.cardNumber == 8 && it.patternId == topRow.patternId })
    }

    @Test
    fun computeTvTrackerEntries_ball90OmitsLetterPrefixes() {
        val line1 = preset(PatternPresets.PRESET_90_LINE_1)
        val grid90 = listOf(
            listOf(2, 0, 21, 0, 44, 0, 63, 0, 81),
            listOf(0, 14, 0, 35, 0, 52, 0, 76, 85),
            listOf(8, 0, 27, 0, 49, 0, 68, 79, 0)
        )
        val player = PlayerEntity("p90", "g90", "Sam", "sam", "CONNECTED", 1L, 1L, false)
        val card = BingoCardEntity("c90", "g90", "p90", 12, BingoFormat.BALL_90.name, BingoCardSerializer.encodeGrid(grid90), "fp", 1L, CardStatus.ACTIVE.name)

        val entries = LiveMonitoringEngine.computeTvTrackerEntries(
            players = listOf(player),
            cards = listOf(card),
            calledNumbers = setOf(2, 21, 44),
            activePatterns = listOf(line1),
            winners = emptyList(),
            format = BingoFormat.BALL_90,
            maxRemainingThreshold = 3,
            maxEntries = 5
        )

        assertEquals(1, entries.size)
        assertEquals(2, entries.first().remainingCount)
        assertEquals(listOf("63", "81"), entries.first().neededLabels)
    }
}
