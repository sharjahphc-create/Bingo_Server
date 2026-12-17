package com.example.server.protocol

import com.example.domain.model.ServerEventType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class HealthResponse(
    val status: String,
    val phase: String,
    val serverTime: Long,
    val uptimeMs: Long
)

@Serializable
data class ServerInfoResponse(
    val serverName: String,
    val phase: String,
    val protocolVersion: String,
    val port: Int,
    val activeGameId: String,
    val activeGameCode: String,
    val gameStatus: String,
    val bingoFormat: String,
    val maxCardsPerPlayer: Int,
    val registeredPlayers: Int,
    val connectedPlayers: Int,
    val totalAssignedCards: Int = 0,
    val calledCount: Int = 0
)

@Serializable
data class CalledNumberDto(
    val callId: String,
    val callOrder: Int,
    val number: Int,
    val callLabel: String,
    val calledBy: String,
    val calledAt: Long
)

@Serializable
data class CurrentGameResponse(
    val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val maxCardsPerPlayer: Int,
    val status: String,
    val registeredPlayers: Int,
    val connectedPlayers: Int,
    val createdAt: Long,
    val totalAssignedCards: Int = 0,
    val calledCount: Int = 0,
    val remainingCount: Int = 75,
    val lastCalledNumber: Int? = null,
    val lastCalledLabel: String? = null,
    val calledNumbers: List<CalledNumberDto> = emptyList()
)

@Serializable
data class BingoCardDto(
    val cardId: String,
    val cardNumber: Int,
    val bingoFormat: String,
    val grid: List<List<Int>>,
    val cardStatus: String,
    val assignedAt: Long
)

@Serializable
data class MyCardsResponse(
    val gameId: String,
    val gameCode: String,
    val playerId: String,
    val displayName: String,
    val maxCardsPerPlayer: Int,
    val assignedCount: Int,
    val cards: List<BingoCardDto>
)

@Serializable
data class GameTransitionResponse(
    val gameId: String,
    val gameCode: String,
    val status: String,
    val eventType: String,
    val updatedAt: Long
)

@Serializable
data class CallNumberRequest(
    val number: Int? = null,
    val idempotencyKey: String? = null
)

@Serializable
data class CallNumberResponse(
    val gameId: String,
    val call: CalledNumberDto,
    val totalCalled: Int,
    val remainingCount: Int,
    val idempotentReplay: Boolean
)

@Serializable
data class AdminAssignCardsRequest(
    val playerId: String,
    val count: Int = 1
)

@Serializable
data class AdminAssignCardsResponse(
    val gameId: String,
    val playerId: String,
    val newlyAssignedCount: Int,
    val totalAssignedCount: Int,
    val cardNumbers: List<Int>
)

@Serializable
data class PlayerSummaryDto(
    val playerId: String,
    val displayName: String,
    val connectionStatus: String,
    val joinedAt: Long,
    val lastSeenAt: Long,
    val assignedCardCount: Int = 0
)

@Serializable
data class PlayersListResponse(
    val gameId: String,
    val gameCode: String,
    val totalRegistered: Int,
    val totalConnected: Int,
    val players: List<PlayerSummaryDto>
)

@Serializable
data class JoinPlayerRequest(
    val displayName: String? = null,
    val gameCode: String? = null,
    val reconnectToken: String? = null
)

@Serializable
data class JoinPlayerResponse(
    val playerId: String,
    val displayName: String,
    val gameId: String,
    val gameCode: String,
    val bingoFormat: String,
    val maxCardsPerPlayer: Int,
    val sessionId: String,
    val sessionToken: String,
    val expiresAt: Long,
    val reconnected: Boolean
)

@Serializable
data class AdminAuthRequest(
    val pin: String
)

@Serializable
data class AdminAuthResponse(
    val sessionId: String,
    val sessionToken: String,
    val expiresAt: Long
)

@Serializable
data class RevokeSessionResponse(
    val sessionId: String,
    val revoked: Boolean
)

@Serializable
data class ApiErrorResponse(
    val errorCode: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Structured real-time WebSocket event envelope mandated by Section 8 of HANDOVER.md.
 */
@Serializable
data class ServerEventEnvelope(
    val eventId: String,
    val eventType: ServerEventType,
    val gameId: String,
    val timestamp: Long,
    val payload: JsonObject
)

@Serializable
data class ClientWsCommand(
    val type: String,
    val clientTime: Long? = null
)

// --- Phase 4: Winning Patterns & Winner Override DTOs ---

@Serializable
data class WinningPatternDto(
    val patternId: String,
    val name: String,
    val bingoFormat: String,
    val ruleType: String,
    val patternMask: String,
    val isPreset: Boolean
)

@Serializable
data class GamePatternsResponse(
    val gameId: String,
    val bingoFormat: String,
    val activePatternIds: List<String>,
    val activePatterns: List<WinningPatternDto>,
    val availablePatterns: List<WinningPatternDto>
)

@Serializable
data class CreateCustomPatternRequest(
    val name: String,
    val bingoFormat: String,
    val mask5x5: List<List<Int>>? = null,
    val requiredRows90: List<Int>? = null
)

@Serializable
data class AssignGamePatternsRequest(
    val patternIds: List<String>
)

@Serializable
data class WinnerRecordDto(
    val winnerId: String,
    val gameId: String,
    val playerId: String,
    val playerDisplayName: String,
    val cardId: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val winningNumber: Int,
    val winningCallOrder: Int,
    val matchedCells: List<List<Int>>,
    val status: String,
    val detectedAt: Long,
    val reviewedAt: Long? = null,
    val overrideReason: String? = null
)

@Serializable
data class WinnersListResponse(
    val gameId: String,
    val gameCode: String,
    val winners: List<WinnerRecordDto>
)

@Serializable
data class WinnerOverrideRequest(
    val status: String, // DISPUTED | DISQUALIFIED
    val reason: String
)

// --- Phase 5: Live Admin Monitoring & TV Display DTOs ---

@Serializable
data class CardProgressDto(
    val cardId: String,
    val cardNumber: Int,
    val playerId: String,
    val playerDisplayName: String,
    val bingoFormat: String,
    val cardStatus: String,
    val markedCount: Int,
    val totalNumbers: Int,
    val closestPatternName: String? = null,
    val remainingToWin: Int? = null,
    val missingNumbers: List<Int> = emptyList(),
    val isNearBingo: Boolean = false,
    val winStatus: String? = null,
    val winningPatternName: String? = null
)

@Serializable
data class PlayerMonitoringDto(
    val playerId: String,
    val displayName: String,
    val connectionStatus: String,
    val lastSeenAt: Long,
    val assignedCardCount: Int,
    val activeCardCount: Int,
    val winningCardCount: Int,
    val nearBingoCardCount: Int,
    val bestRemainingToWin: Int? = null,
    val bestPatternName: String? = null,
    val cards: List<CardProgressDto> = emptyList()
)

@Serializable
data class LiveMonitoringResponse(
    val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val gameStatus: String,
    val calledCount: Int,
    val remainingCount: Int,
    val registeredPlayers: Int,
    val connectedPlayers: Int,
    val disconnectedPlayers: Int,
    val assignedCards: Int,
    val activeCards: Int,
    val winningCards: Int,
    val nearBingoCardCount: Int,
    val pendingWinnerCount: Int,
    val confirmedWinnerCount: Int,
    val disputedWinnerCount: Int,
    val activePatterns: List<WinningPatternDto>,
    val players: List<PlayerMonitoringDto>
)

@Serializable
data class TvDisplaySettingsDto(
    val mode: String = "SHOWTIME",
    val animationDurationMs: Int = 4500,
    val globeAnimationEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val voiceAnnouncementsEnabled: Boolean = true,
    val volumeLevel: Float = 0.85f,
    val nearWinAnimationsEnabled: Boolean = true,
    val nearWinBannerDurationMs: Int = 5000,
    val winnerConfettiEnabled: Boolean = true,
    val winnerCelebrationDurationMs: Int = 8000,
    val showRecentNumbers: Boolean = true,
    val showNumbersNeededToWin: Boolean = true,
    val maxNearWinEntriesShown: Int = 8,
    val maxRemainingThreshold: Int = 3,
    val backgroundMusicEnabled: Boolean = false,
    val lowPerformanceMode: Boolean = false
)

@Serializable
data class TvTrackerEntryDto(
    val playerDisplayName: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val remainingCount: Int,
    val neededLabels: List<String>,
    val isOneAway: Boolean
)

@Serializable
data class UpdateTvDisplaySettingsRequest(
    val mode: String? = null,
    val animationDurationMs: Int? = null,
    val globeAnimationEnabled: Boolean? = null,
    val soundEffectsEnabled: Boolean? = null,
    val voiceAnnouncementsEnabled: Boolean? = null,
    val volumeLevel: Float? = null,
    val nearWinAnimationsEnabled: Boolean? = null,
    val nearWinBannerDurationMs: Int? = null,
    val winnerConfettiEnabled: Boolean? = null,
    val winnerCelebrationDurationMs: Int? = null,
    val showRecentNumbers: Boolean? = null,
    val showNumbersNeededToWin: Boolean? = null,
    val maxNearWinEntriesShown: Int? = null,
    val maxRemainingThreshold: Int? = null,
    val backgroundMusicEnabled: Boolean? = null,
    val lowPerformanceMode: Boolean? = null
)

@Serializable
data class TvDisplayStateResponse(
    val serverName: String,
    val phase: String,
    val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val gameStatus: String,
    val registeredPlayers: Int,
    val connectedPlayers: Int,
    val totalAssignedCards: Int,
    val calledCount: Int,
    val remainingCount: Int,
    val lastCalledNumber: Int? = null,
    val lastCalledLabel: String? = null,
    val nearBingoCount: Int = 0,
    val activePatterns: List<WinningPatternDto> = emptyList(),
    val winners: List<WinnerRecordDto> = emptyList(),
    val calledNumbers: List<CalledNumberDto> = emptyList(),
    val displaySettings: TvDisplaySettingsDto = TvDisplaySettingsDto(),
    val trackerEntries: List<TvTrackerEntryDto> = emptyList()
)

// --- Phase 6: Reliability, Backup Summary & Game History DTOs ---

@Serializable
data class DatabaseSummaryResponse(
    val schemaVersion: Int,
    val phase: String,
    val uptimeMs: Long,
    val gameCount: Int,
    val playerCount: Int,
    val cardCount: Int,
    val callCount: Int,
    val customPatternCount: Int,
    val winnerCount: Int,
    val auditLogCount: Int
)

@Serializable
data class GameHistoryWinnerDto(
    val winnerId: String,
    val playerDisplayName: String,
    val cardNumber: Int,
    val patternName: String,
    val status: String,
    val winningNumber: Int,
    val detectedAt: Long
)

@Serializable
data class GameHistoryItemDto(
    val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val status: String,
    val maxCardsPerPlayer: Int,
    val playerCount: Int,
    val cardCount: Int,
    val calledCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val winners: List<GameHistoryWinnerDto>
)

@Serializable
data class GameHistoryResponse(
    val totalGames: Int,
    val games: List<GameHistoryItemDto>
)
