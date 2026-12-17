package com.example.server

import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.NumberCallOutcome
import com.example.domain.model.ServerEventType
import com.example.domain.model.SessionRole
import com.example.domain.model.TvDisplaySettings
import com.example.domain.model.TvTrackerEntry
import com.example.engine.PatternMaskSerializer
import com.example.server.protocol.TvDisplaySettingsDto
import com.example.server.protocol.TvTrackerEntryDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Shared event broadcaster ensuring NUMBER_CALLED, BINGO_DETECTED, PLAYER_NEAR_BINGO,
 * PLAYER_PROGRESS_UPDATED, WINNER_DECLARED, WINNER_DISPUTED, TV_SETTINGS_UPDATED,
 * TV_TEST_EVENT, and game rollover sync envelopes follow one canonical structure.
 */
object BingoEventBroadcaster {

    fun TvDisplaySettings.toDto(): TvDisplaySettingsDto = TvDisplaySettingsDto(
        mode = mode.name,
        animationDurationMs = animationDurationMs,
        globeAnimationEnabled = globeAnimationEnabled,
        soundEffectsEnabled = soundEffectsEnabled,
        voiceAnnouncementsEnabled = voiceAnnouncementsEnabled,
        volumeLevel = volumeLevel,
        nearWinAnimationsEnabled = nearWinAnimationsEnabled,
        nearWinBannerDurationMs = nearWinBannerDurationMs,
        winnerConfettiEnabled = winnerConfettiEnabled,
        winnerCelebrationDurationMs = winnerCelebrationDurationMs,
        showRecentNumbers = showRecentNumbers,
        showNumbersNeededToWin = showNumbersNeededToWin,
        maxNearWinEntriesShown = maxNearWinEntriesShown,
        maxRemainingThreshold = maxRemainingThreshold,
        backgroundMusicEnabled = backgroundMusicEnabled,
        lowPerformanceMode = lowPerformanceMode
    )

    fun TvDisplaySettings.toJsonObject(): JsonObject = buildJsonObject {
        put("mode", mode.name)
        put("animationDurationMs", animationDurationMs)
        put("globeAnimationEnabled", globeAnimationEnabled)
        put("soundEffectsEnabled", soundEffectsEnabled)
        put("voiceAnnouncementsEnabled", voiceAnnouncementsEnabled)
        put("volumeLevel", volumeLevel)
        put("nearWinAnimationsEnabled", nearWinAnimationsEnabled)
        put("nearWinBannerDurationMs", nearWinBannerDurationMs)
        put("winnerConfettiEnabled", winnerConfettiEnabled)
        put("winnerCelebrationDurationMs", winnerCelebrationDurationMs)
        put("showRecentNumbers", showRecentNumbers)
        put("showNumbersNeededToWin", showNumbersNeededToWin)
        put("maxNearWinEntriesShown", maxNearWinEntriesShown)
        put("maxRemainingThreshold", maxRemainingThreshold)
        put("backgroundMusicEnabled", backgroundMusicEnabled)
        put("lowPerformanceMode", lowPerformanceMode)
    }

    fun TvTrackerEntry.toDto(): TvTrackerEntryDto = TvTrackerEntryDto(
        playerDisplayName = playerDisplayName,
        cardNumber = cardNumber,
        patternId = patternId,
        patternName = patternName,
        remainingCount = remainingCount,
        neededLabels = neededLabels,
        isOneAway = isOneAway
    )

    fun List<TvTrackerEntry>.toJsonArray(): JsonArray = buildJsonArray {
        forEach { entry ->
            add(
                buildJsonObject {
                    put("playerDisplayName", entry.playerDisplayName)
                    put("cardNumber", entry.cardNumber)
                    put("patternId", entry.patternId)
                    put("patternName", entry.patternName)
                    put("remainingCount", entry.remainingCount)
                    put(
                        "neededLabels",
                        buildJsonArray {
                            entry.neededLabels.forEach { add(JsonPrimitive(it)) }
                        }
                    )
                    put("isOneAway", entry.isOneAway)
                }
            )
        }
    }

    private fun matchedCellsJsonArray(raw: String): JsonArray = buildJsonArray {
        PatternMaskSerializer.decodeMatchedCells(raw).forEach { (r, c) ->
            add(buildJsonArray {
                add(JsonPrimitive(r))
                add(JsonPrimitive(c))
            })
        }
    }

    suspend fun broadcastNumberCallOutcome(
        webSocketHub: WebSocketHub,
        outcome: NumberCallOutcome,
        trackerEntries: List<TvTrackerEntry> = emptyList()
    ) {
        if (outcome.idempotentReplay) return
        val gameId = outcome.game.gameId

        val numberCalledBasePayload = buildJsonObject {
            put("callId", outcome.calledNumber.callId)
            put("callOrder", outcome.calledNumber.callOrder)
            put("number", outcome.calledNumber.number)
            put("callLabel", outcome.calledNumber.callLabel)
            put("calledBy", outcome.calledNumber.calledBy)
            put("calledAt", outcome.calledNumber.calledAt)
            put("totalCalled", outcome.totalCalled)
            put("remainingCount", outcome.remainingCount)
        }

        webSocketHub.broadcast(
            eventType = ServerEventType.NUMBER_CALLED,
            gameId = gameId,
            roles = setOf(SessionRole.PLAYER, SessionRole.ADMIN),
            payload = numberCalledBasePayload
        )

        webSocketHub.broadcast(
            eventType = ServerEventType.NUMBER_CALLED,
            gameId = gameId,
            roles = setOf(SessionRole.TV),
            payload = buildJsonObject {
                put("callId", outcome.calledNumber.callId)
                put("callOrder", outcome.calledNumber.callOrder)
                put("number", outcome.calledNumber.number)
                put("callLabel", outcome.calledNumber.callLabel)
                put("calledBy", outcome.calledNumber.calledBy)
                put("calledAt", outcome.calledNumber.calledAt)
                put("totalCalled", outcome.totalCalled)
                put("remainingCount", outcome.remainingCount)
                put("nearBingoCount", outcome.nearBingoAlerts.size)
                put("trackerEntries", trackerEntries.toJsonArray())
            }
        )

        outcome.detectedWinners.forEach { winner ->
            webSocketHub.broadcast(
                eventType = ServerEventType.BINGO_DETECTED,
                gameId = gameId,
                payload = buildJsonObject {
                    put("winnerId", winner.winnerId)
                    put("playerId", winner.playerId)
                    put("playerDisplayName", winner.playerDisplayName)
                    put("cardId", winner.cardId)
                    put("cardNumber", winner.cardNumber)
                    put("patternId", winner.patternId)
                    put("patternName", winner.patternName)
                    put("winningNumber", winner.winningNumber)
                    put("winningCallOrder", winner.winningCallOrder)
                    put("matchedCells", matchedCellsJsonArray(winner.matchedCellsJson))
                    put("status", winner.status)
                    put("detectedAt", winner.detectedAt)
                }
            )
        }

        outcome.nearBingoAlerts.forEach { alert ->
            webSocketHub.broadcast(
                eventType = ServerEventType.PLAYER_NEAR_BINGO,
                gameId = gameId,
                roles = setOf(SessionRole.PLAYER, SessionRole.ADMIN),
                payload = buildJsonObject {
                    put("playerId", alert.playerId)
                    put("playerDisplayName", alert.playerDisplayName)
                    put("cardId", alert.cardId)
                    put("cardNumber", alert.cardNumber)
                    put("patternId", alert.patternId)
                    put("patternName", alert.patternName)
                    put("missingNumber", alert.missingNumber)
                }
            )
        }

        // Send only aggregate near-bingo count on PLAYER_NEAR_BINGO to preserve strict TV privacy contract
        webSocketHub.broadcast(
            eventType = ServerEventType.PLAYER_NEAR_BINGO,
            gameId = gameId,
            roles = setOf(SessionRole.TV),
            payload = buildJsonObject {
                put("nearBingoCount", outcome.nearBingoAlerts.size)
            }
        )
    }

    suspend fun broadcastTvProgressUpdate(
        webSocketHub: WebSocketHub,
        gameId: String,
        nearBingoCount: Int,
        trackerEntries: List<TvTrackerEntry>,
        reason: String = "STATE_UPDATED"
    ) {
        webSocketHub.broadcast(
            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
            gameId = gameId,
            roles = setOf(SessionRole.TV),
            payload = buildJsonObject {
                put("reason", reason)
                put("nearBingoCount", nearBingoCount)
                put("trackerEntries", trackerEntries.toJsonArray())
            }
        )
    }

    suspend fun broadcastTvSettingsUpdated(
        webSocketHub: WebSocketHub,
        gameId: String,
        settings: TvDisplaySettings
    ) {
        webSocketHub.broadcast(
            eventType = ServerEventType.TV_SETTINGS_UPDATED,
            gameId = gameId,
            roles = setOf(SessionRole.TV, SessionRole.ADMIN),
            payload = settings.toJsonObject()
        )
    }

    suspend fun broadcastTvTestEvent(
        webSocketHub: WebSocketHub,
        gameId: String,
        kind: String
    ) {
        webSocketHub.broadcast(
            eventType = ServerEventType.TV_TEST_EVENT,
            gameId = gameId,
            roles = setOf(SessionRole.TV),
            payload = buildJsonObject {
                put("kind", kind)
                put("triggeredAt", System.currentTimeMillis())
            }
        )
    }

    suspend fun broadcastWinnerReview(
        webSocketHub: WebSocketHub,
        winner: WinnerRecordEntity,
        eventType: ServerEventType
    ) {
        webSocketHub.broadcast(
            eventType = eventType,
            gameId = winner.gameId,
            payload = buildJsonObject {
                put("winnerId", winner.winnerId)
                put("playerId", winner.playerId)
                put("playerDisplayName", winner.playerDisplayName)
                put("cardId", winner.cardId)
                put("cardNumber", winner.cardNumber)
                put("patternId", winner.patternId)
                put("patternName", winner.patternName)
                put("winningNumber", winner.winningNumber)
                put("matchedCells", matchedCellsJsonArray(winner.matchedCellsJson))
                put("status", winner.status)
                winner.overrideReason?.let { put("overrideReason", it) }
                winner.reviewedAt?.let { put("reviewedAt", it) }
            }
        )
    }

    suspend fun broadcastNewGameSync(
        webSocketHub: WebSocketHub,
        repository: BingoServerRepository,
        engineRepository: BingoEngineRepository,
        newGame: GameEntity,
        tvSettings: TvDisplaySettings = TvDisplaySettings()
    ) {
        val connections = webSocketHub.listConnections()
        if (connections.isEmpty()) return

        var cachedTvPayload: JsonObject? = null
        var cachedAdminPayload: JsonObject? = null

        for (conn in connections) {
            when (conn.role) {
                SessionRole.TV -> {
                    val payload = cachedTvPayload ?: buildTvStateSyncPayload(
                        repository = repository,
                        engineRepository = engineRepository,
                        gameId = newGame.gameId,
                        tvSettings = tvSettings
                    ).also { cachedTvPayload = it }
                    webSocketHub.sendToConnection(
                        conn,
                        webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, newGame.gameId, payload)
                    )
                }

                SessionRole.ADMIN -> {
                    val payload = cachedAdminPayload ?: buildStateSyncPayload(
                        repository = repository,
                        engineRepository = engineRepository,
                        gameId = newGame.gameId,
                        selfPlayerId = null
                    ).also { cachedAdminPayload = it }
                    webSocketHub.sendToConnection(
                        conn,
                        webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, newGame.gameId, payload)
                    )
                }

                SessionRole.PLAYER -> {
                    val session = repository.findSessionById(conn.sessionId)
                    if (session != null && session.isActive() && session.gameId == newGame.gameId && session.playerId != null) {
                        webSocketHub.updatePlayerId(conn.connectionId, session.playerId)
                        val payload = buildStateSyncPayload(
                            repository = repository,
                            engineRepository = engineRepository,
                            gameId = newGame.gameId,
                            selfPlayerId = session.playerId
                        )
                        webSocketHub.sendToConnection(
                            conn,
                            webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, newGame.gameId, payload)
                        )
                    }
                }
            }
        }
    }
}

