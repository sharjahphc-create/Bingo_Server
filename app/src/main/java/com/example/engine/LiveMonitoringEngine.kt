package com.example.engine

import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.BingoFormat
import com.example.domain.model.CardStatus
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.TvTrackerEntry
import com.example.domain.model.WinnerStatus

/**
 * Live card-level progress telemetry for the Phase 5 administrator monitoring dashboard.
 */
data class CardProgressTelemetry(
    val cardId: String,
    val cardNumber: Int,
    val playerId: String,
    val playerDisplayName: String,
    val bingoFormat: BingoFormat,
    val cardStatus: CardStatus,
    val markedCount: Int,
    val totalNumbers: Int,
    val closestPatternId: String?,
    val closestPatternName: String?,
    val remainingToWin: Int?,
    val missingNumbers: List<Int>,
    val isNearBingo: Boolean,
    val winStatus: WinnerStatus?,
    val winningPatternName: String?
)

/**
 * Per-player aggregated monitoring summary with full card-level breakdown for multi-card players.
 */
data class PlayerMonitoringSummary(
    val playerId: String,
    val displayName: String,
    val connectionStatus: ConnectionStatus,
    val isRevoked: Boolean,
    val lastSeenAt: Long,
    val assignedCardCount: Int,
    val activeCardCount: Int,
    val winningCardCount: Int,
    val nearBingoCardCount: Int,
    val bestRemainingToWin: Int?,
    val bestPatternName: String?,
    val cards: List<CardProgressTelemetry>
)

/**
 * Game-wide real-time monitoring snapshot computed strictly from authoritative Room entities.
 */
data class LiveMonitoringSnapshot(
    val registeredPlayers: Int = 0,
    val connectedPlayers: Int = 0,
    val disconnectedPlayers: Int = 0,
    val assignedCards: Int = 0,
    val activeCards: Int = 0,
    val winningCards: Int = 0,
    val nearBingoCardCount: Int = 0,
    val pendingWinnerCount: Int = 0,
    val confirmedWinnerCount: Int = 0,
    val disputedWinnerCount: Int = 0,
    val playerSummaries: List<PlayerMonitoringSummary> = emptyList(),
    val closestCardsLeaderboard: List<CardProgressTelemetry> = emptyList()
)

/**
 * Deterministic Phase 5 live progress engine.
 * Evaluates every active card across all active game patterns without mixing 75-ball and 90-ball rules.
 */
object LiveMonitoringEngine {

    fun computeSnapshot(
        players: List<PlayerEntity>,
        cards: List<BingoCardEntity>,
        calledNumbers: Set<Int>,
        activePatterns: List<WinningPatternEntity>,
        winners: List<WinnerRecordEntity>
    ): LiveMonitoringSnapshot {
        val activePlayers = players.filterNot { it.isRevoked }
        val activePlayersById = activePlayers.associateBy { it.playerId }

        val activeWinByCardId = winners
            .filter { it.status == WinnerStatus.CONFIRMED.name || it.status == WinnerStatus.DETECTED.name }
            .groupBy { it.cardId }
            .mapValues { (_, list) ->
                list.sortedWith(
                    compareBy<WinnerRecordEntity> { if (it.status == WinnerStatus.CONFIRMED.name) 0 else 1 }
                        .thenBy { it.detectedAt }
                ).first()
            }

        val wonKeys = winners
            .filter { it.status != WinnerStatus.DISQUALIFIED.name }
            .mapTo(HashSet()) { "${it.cardId}|${it.patternId}" }

        val nonVoidedCards = cards.filter { card ->
            card.cardStatus != CardStatus.VOIDED.name && card.playerId in activePlayersById
        }

        val allCardTelemetry = mutableListOf<CardProgressTelemetry>()
        val cardsByPlayerId = nonVoidedCards.groupBy { it.playerId }

        val playerSummaries = activePlayers.map { player ->
            val ownedCards = cardsByPlayerId[player.playerId].orEmpty()
            val cardTelemetries = ownedCards.map { card ->
                val telemetry = evaluateCardTelemetry(
                    card = card,
                    player = player,
                    calledNumbers = calledNumbers,
                    activePatterns = activePatterns,
                    activeWin = activeWinByCardId[card.cardId],
                    wonKeys = wonKeys
                )
                allCardTelemetry.add(telemetry)
                telemetry
            }.sortedWith(
                compareBy<CardProgressTelemetry>(
                    { it.remainingToWin ?: Int.MAX_VALUE },
                    { -it.markedCount },
                    { it.cardNumber }
                )
            )

            val bestCard = cardTelemetries.firstOrNull { it.remainingToWin != null }
            PlayerMonitoringSummary(
                playerId = player.playerId,
                displayName = player.displayName,
                connectionStatus = ConnectionStatus.fromStored(player.connectionStatus),
                isRevoked = player.isRevoked,
                lastSeenAt = player.lastSeenAt,
                assignedCardCount = cardTelemetries.size,
                activeCardCount = cardTelemetries.count { it.cardStatus == CardStatus.ACTIVE },
                winningCardCount = cardTelemetries.count { it.winStatus != null },
                nearBingoCardCount = cardTelemetries.count { it.isNearBingo },
                bestRemainingToWin = bestCard?.remainingToWin,
                bestPatternName = bestCard?.winningPatternName ?: bestCard?.closestPatternName,
                cards = cardTelemetries
            )
        }.sortedWith(
            compareBy<PlayerMonitoringSummary>(
                { it.bestRemainingToWin ?: Int.MAX_VALUE },
                { if (it.connectionStatus == ConnectionStatus.CONNECTED) 0 else 1 },
                { it.displayName.lowercase() }
            )
        )

        val leaderboard = allCardTelemetry
            .filter { it.remainingToWin != null }
            .sortedWith(
                compareBy<CardProgressTelemetry>(
                    { it.remainingToWin ?: Int.MAX_VALUE },
                    { -it.markedCount },
                    { it.cardNumber }
                )
            )

        val connected = activePlayers.count { it.connectionStatus == ConnectionStatus.CONNECTED.name }

        return LiveMonitoringSnapshot(
            registeredPlayers = activePlayers.size,
            connectedPlayers = connected,
            disconnectedPlayers = (activePlayers.size - connected).coerceAtLeast(0),
            assignedCards = nonVoidedCards.size,
            activeCards = nonVoidedCards.count { it.cardStatus == CardStatus.ACTIVE.name },
            winningCards = allCardTelemetry.count { it.winStatus != null },
            nearBingoCardCount = allCardTelemetry.count { it.isNearBingo },
            pendingWinnerCount = winners.count { it.status == WinnerStatus.DETECTED.name },
            confirmedWinnerCount = winners.count { it.status == WinnerStatus.CONFIRMED.name },
            disputedWinnerCount = winners.count { it.status == WinnerStatus.DISPUTED.name },
            playerSummaries = playerSummaries,
            closestCardsLeaderboard = leaderboard
        )
    }

    /**
     * Computes public, privacy-safe "Numbers Needed to Win" entries for the TV live tracker.
     * Evaluates every active (non-voided) card independently against every active winning pattern
     * in the current format without leaking internal player IDs, card IDs, or private grids.
     */
    fun computeTvTrackerEntries(
        players: List<PlayerEntity>,
        cards: List<BingoCardEntity>,
        calledNumbers: Set<Int>,
        activePatterns: List<WinningPatternEntity>,
        winners: List<WinnerRecordEntity>,
        format: BingoFormat,
        maxRemainingThreshold: Int = 3,
        maxEntries: Int = 8
    ): List<TvTrackerEntry> {
        if (activePatterns.isEmpty() || cards.isEmpty()) return emptyList()
        val threshold = maxRemainingThreshold.coerceIn(1, 5)
        val cap = maxEntries.coerceIn(1, 20)

        val activePlayersById = players.filterNot { it.isRevoked }.associateBy { it.playerId }
        val wonKeys = winners
            .filter { it.status != WinnerStatus.DISQUALIFIED.name }
            .mapTo(HashSet()) { "${it.cardId}|${it.patternId}" }

        val generator = BingoFormatEngine.generatorFor(format)
        val entries = mutableListOf<TvTrackerEntry>()

        for (card in cards) {
            if (card.cardStatus == CardStatus.VOIDED.name) continue
            val player = activePlayersById[card.playerId] ?: continue
            if (BingoFormat.fromStored(card.bingoFormat) != format) continue
            val grid = runCatching { BingoCardSerializer.decodeGrid(card.cardNumbers) }.getOrNull().orEmpty()
            if (grid.isEmpty()) continue

            for (pattern in activePatterns) {
                if (pattern.bingoFormat != format.name) continue
                if ("${card.cardId}|${pattern.patternId}" in wonKeys) continue

                val evaluation = WinnerDetectionEngine.evaluateCard(format, grid, calledNumbers, pattern)
                if (evaluation.remainingCount in 1..threshold && evaluation.missingNumbers.isNotEmpty()) {
                    val labels = evaluation.missingNumbers.take(threshold).map { num ->
                        generator.formatCallLabel(num)
                    }
                    entries.add(
                        TvTrackerEntry(
                            playerDisplayName = player.displayName,
                            cardNumber = card.cardNumber,
                            patternId = pattern.patternId,
                            patternName = pattern.name,
                            remainingCount = evaluation.remainingCount,
                            neededLabels = labels,
                            isOneAway = evaluation.remainingCount == 1 && evaluation.missingNumbers.size == 1
                        )
                    )
                }
            }
        }

        return entries.sortedWith(
            compareBy<TvTrackerEntry>(
                { it.remainingCount },
                { it.cardNumber },
                { it.playerDisplayName.lowercase() },
                { it.patternName.lowercase() }
            )
        ).take(cap)
    }

    private fun evaluateCardTelemetry(
        card: BingoCardEntity,
        player: PlayerEntity,
        calledNumbers: Set<Int>,
        activePatterns: List<WinningPatternEntity>,
        activeWin: WinnerRecordEntity?,
        wonKeys: Set<String>
    ): CardProgressTelemetry {
        val format = BingoFormat.fromStored(card.bingoFormat)
        val grid = runCatching { BingoCardSerializer.decodeGrid(card.cardNumbers) }.getOrNull().orEmpty()

        var marked = 0
        var total = 0
        for (row in grid) {
            for (value in row) {
                if (value > 0) {
                    total += 1
                    if (value in calledNumbers) marked += 1
                }
            }
        }
        if (total == 0) {
            total = if (format == BingoFormat.BALL_75) 24 else 15
        }

        val winStatus = activeWin?.let { WinnerStatus.fromStored(it.status) }
        if (winStatus != null) {
            return CardProgressTelemetry(
                cardId = card.cardId,
                cardNumber = card.cardNumber,
                playerId = player.playerId,
                playerDisplayName = player.displayName,
                bingoFormat = format,
                cardStatus = CardStatus.fromStored(card.cardStatus),
                markedCount = marked,
                totalNumbers = total,
                closestPatternId = activeWin.patternId,
                closestPatternName = activeWin.patternName,
                remainingToWin = 0,
                missingNumbers = emptyList(),
                isNearBingo = false,
                winStatus = winStatus,
                winningPatternName = activeWin.patternName
            )
        }

        var bestPattern: WinningPatternEntity? = null
        var bestEval: PatternEvaluation? = null

        for (pattern in activePatterns) {
            if (pattern.bingoFormat != format.name) continue
            if ("${card.cardId}|${pattern.patternId}" in wonKeys) continue

            val evaluation = WinnerDetectionEngine.evaluateCard(format, grid, calledNumbers, pattern)
            if (evaluation.remainingCount == Int.MAX_VALUE) continue

            if (bestEval == null || evaluation.remainingCount < bestEval.remainingCount) {
                bestEval = evaluation
                bestPattern = pattern
            }
        }

        val remaining = bestEval?.remainingCount
        val missing = bestEval?.missingNumbers.orEmpty().take(5)

        return CardProgressTelemetry(
            cardId = card.cardId,
            cardNumber = card.cardNumber,
            playerId = player.playerId,
            playerDisplayName = player.displayName,
            bingoFormat = format,
            cardStatus = CardStatus.fromStored(card.cardStatus),
            markedCount = marked,
            totalNumbers = total,
            closestPatternId = bestPattern?.patternId,
            closestPatternName = bestPattern?.name,
            remainingToWin = remaining,
            missingNumbers = missing,
            isNearBingo = remaining == 1 && missing.size == 1,
            winStatus = null,
            winningPatternName = null
        )
    }
}
