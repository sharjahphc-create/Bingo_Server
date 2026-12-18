package com.example.server

import com.example.data.local.entity.DisplaySettingsEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.DisplayLayoutRecord
import com.example.data.repository.DisplayManagementRepository
import com.example.data.repository.NumberCallOutcome
import com.example.data.repository.ResolvedDisplayState
import com.example.domain.model.CustomLayoutConfig
import com.example.domain.model.DisplaySubscriptionCategory
import com.example.domain.model.ServerEventType
import com.example.domain.model.SessionRole
import com.example.domain.model.TvDisplayMode
import com.example.domain.model.TvDisplaySettings
import com.example.domain.model.TvTrackerEntry
import com.example.engine.PatternMaskSerializer
import com.example.server.protocol.CustomLayoutConfigDto
import com.example.server.protocol.DisplayComponentConfigDto
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayLayoutDto
import com.example.server.protocol.PerDisplaySettingsDto
import com.example.server.protocol.TvDisplaySettingsDto
import com.example.server.protocol.TvTrackerEntryDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Shared event broadcaster ensuring NUMBER_CALLED, BINGO_DETECTED, PLAYER_NEAR_BINGO,
 * PLAYER_PROGRESS_UPDATED, WINNER_DECLARED, WINNER_DISPUTED, TV_SETTINGS_UPDATED,
 * TV_TEST_EVENT, selective DISPLAY_* events, and game rollover sync envelopes follow one canonical structure.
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

    fun DisplaySettingsEntity.toPerDisplayDto(): PerDisplaySettingsDto = PerDisplaySettingsDto(
        soundEffectsEnabled = soundEffectsEnabled,
        voiceAnnouncementsEnabled = voiceAnnouncementsEnabled,
        backgroundMusicEnabled = backgroundMusicEnabled,
        volumeLevel = volumeLevel,
        globeAnimationEnabled = globeAnimationEnabled,
        animationDurationMs = animationDurationMs,
        nearWinAnimationsEnabled = nearWinAnimationsEnabled,
        winnerConfettiEnabled = winnerConfettiEnabled,
        recentNumbersCount = recentNumbersCount,
        maxNearWinEntriesShown = maxNearWinEntriesShown,
        maxRemainingThreshold = maxRemainingThreshold,
        lowPerformanceMode = lowPerformanceMode
    )

    fun DisplaySettingsEntity.toTvDisplaySettings(globalDefaults: TvDisplaySettings = TvDisplaySettings()): TvDisplaySettings =
        globalDefaults.copy(
            mode = TvDisplayMode.SHOWTIME,
            animationDurationMs = animationDurationMs,
            globeAnimationEnabled = globeAnimationEnabled,
            soundEffectsEnabled = soundEffectsEnabled,
            voiceAnnouncementsEnabled = voiceAnnouncementsEnabled,
            volumeLevel = volumeLevel,
            nearWinAnimationsEnabled = nearWinAnimationsEnabled,
            winnerConfettiEnabled = winnerConfettiEnabled,
            maxNearWinEntriesShown = maxNearWinEntriesShown,
            maxRemainingThreshold = maxRemainingThreshold,
            backgroundMusicEnabled = backgroundMusicEnabled,
            lowPerformanceMode = lowPerformanceMode
        ).normalized()

    fun DisplaySettingsEntity.toJsonObject(): JsonObject = buildJsonObject {
        put("soundEffectsEnabled", soundEffectsEnabled)
        put("voiceAnnouncementsEnabled", voiceAnnouncementsEnabled)
        put("backgroundMusicEnabled", backgroundMusicEnabled)
        put("volumeLevel", volumeLevel)
        put("globeAnimationEnabled", globeAnimationEnabled)
        put("animationDurationMs", animationDurationMs)
        put("nearWinAnimationsEnabled", nearWinAnimationsEnabled)
        put("winnerConfettiEnabled", winnerConfettiEnabled)
        put("recentNumbersCount", recentNumbersCount)
        put("maxNearWinEntriesShown", maxNearWinEntriesShown)
        put("maxRemainingThreshold", maxRemainingThreshold)
        put("lowPerformanceMode", lowPerformanceMode)
    }

    fun CustomLayoutConfig.toDto(): CustomLayoutConfigDto = CustomLayoutConfigDto(
        layoutType = layoutType.name,
        columns = columns,
        components = components.sortedBy { it.order }.map { c ->
            DisplayComponentConfigDto(
                componentType = c.componentType.name,
                enabled = c.enabled,
                size = c.size.name,
                columnSpan = c.columnSpan,
                order = c.order
            )
        }
    )

    fun CustomLayoutConfig.toJsonObject(): JsonObject = buildJsonObject {
        put("layoutType", layoutType.name)
        put("columns", columns)
        put(
            "components",
            buildJsonArray {
                components.sortedBy { it.order }.forEach { c ->
                    add(
                        buildJsonObject {
                            put("componentType", c.componentType.name)
                            put("enabled", c.enabled)
                            put("size", c.size.name)
                            put("columnSpan", c.columnSpan)
                            put("order", c.order)
                        }
                    )
                }
            }
        )
    }

    fun DisplayLayoutRecord.toDto(): DisplayLayoutDto = DisplayLayoutDto(
        layoutId = entity.layoutId,
        layoutName = entity.layoutName,
        templateKey = entity.templateKey,
        layoutType = entity.layoutType,
        isBuiltIn = entity.isBuiltIn,
        config = config.toDto(),
        createdAt = entity.createdAt,
        updatedAt = entity.updatedAt
    )

    fun DisplayLayoutRecord.toJsonObject(): JsonObject = buildJsonObject {
        put("layoutId", entity.layoutId)
        put("layoutName", entity.layoutName)
        put("templateKey", entity.templateKey)
        put("layoutType", entity.layoutType)
        put("isBuiltIn", entity.isBuiltIn)
        put("config", config.toJsonObject())
        put("createdAt", entity.createdAt)
        put("updatedAt", entity.updatedAt)
    }

    fun ResolvedDisplayState.toDto(isSocketLive: Boolean = false): DisplayDeviceDto = DisplayDeviceDto(
        displayId = device.displayId,
        deviceName = device.deviceName,
        deviceType = device.deviceType,
        connectionType = device.connectionType,
        connectionStatus = device.connectionStatus,
        selectedMode = mode.name,
        assignedLayoutId = assignedLayout?.entity?.layoutId,
        assignedLayoutName = assignedLayout?.entity?.layoutName,
        clientIp = device.clientIp,
        createdAt = device.createdAt,
        lastConnectedAt = device.lastConnectedAt,
        lastHeartbeatAt = device.lastHeartbeatAt,
        isSocketLive = isSocketLive,
        activeLayout = assignedLayout?.toDto(),
        displaySettings = settings.toPerDisplayDto()
    )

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

        val trackerJson = trackerEntries.toJsonArray()
        webSocketHub.broadcastToTvDisplays(
            eventType = ServerEventType.NUMBER_CALLED,
            gameId = gameId,
            requiredCategory = null
        ) { conn ->
            val includeTracker = conn.displayId == null ||
                DisplaySubscriptionCategory.TRACKER in conn.subscriptionCategories
            buildJsonObject {
                put("callId", outcome.calledNumber.callId)
                put("callOrder", outcome.calledNumber.callOrder)
                put("number", outcome.calledNumber.number)
                put("callLabel", outcome.calledNumber.callLabel)
                put("calledBy", outcome.calledNumber.calledBy)
                put("calledAt", outcome.calledNumber.calledAt)
                put("totalCalled", outcome.totalCalled)
                put("remainingCount", outcome.remainingCount)
                if (includeTracker) {
                    put("nearBingoCount", outcome.nearBingoAlerts.size)
                    put("trackerEntries", trackerJson)
                }
            }
        }

        outcome.detectedWinners.forEach { winner ->
            val winnerPayload = buildJsonObject {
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
            webSocketHub.broadcast(
                eventType = ServerEventType.BINGO_DETECTED,
                gameId = gameId,
                roles = setOf(SessionRole.PLAYER, SessionRole.ADMIN),
                payload = winnerPayload
            )
            webSocketHub.broadcastToTvDisplays(
                eventType = ServerEventType.BINGO_DETECTED,
                gameId = gameId,
                requiredCategory = DisplaySubscriptionCategory.WINNERS
            ) { winnerPayload }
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
        val tvNearPayload = buildJsonObject {
            put("nearBingoCount", outcome.nearBingoAlerts.size)
        }
        webSocketHub.broadcastToTvDisplays(
            eventType = ServerEventType.PLAYER_NEAR_BINGO,
            gameId = gameId,
            requiredCategory = DisplaySubscriptionCategory.TRACKER
        ) { tvNearPayload }
    }

    suspend fun broadcastTvProgressUpdate(
        webSocketHub: WebSocketHub,
        gameId: String,
        nearBingoCount: Int,
        trackerEntries: List<TvTrackerEntry>,
        reason: String = "STATE_UPDATED"
    ) {
        val payload = buildJsonObject {
            put("reason", reason)
            put("nearBingoCount", nearBingoCount)
            put("trackerEntries", trackerEntries.toJsonArray())
        }
        webSocketHub.broadcastToTvDisplays(
            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
            gameId = gameId,
            requiredCategory = DisplaySubscriptionCategory.TRACKER
        ) { payload }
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
        kind: String,
        targetDisplayId: String? = null
    ) {
        val payload = buildJsonObject {
            put("kind", kind)
            put("triggeredAt", System.currentTimeMillis())
        }
        if (targetDisplayId != null) {
            webSocketHub.sendToDisplay(
                displayId = targetDisplayId,
                eventType = ServerEventType.TV_TEST_EVENT,
                gameId = gameId,
                payload = payload
            )
        } else {
            webSocketHub.broadcast(
                eventType = ServerEventType.TV_TEST_EVENT,
                gameId = gameId,
                roles = setOf(SessionRole.TV),
                payload = payload
            )
        }
    }

    suspend fun broadcastDisplayModeChanged(
        webSocketHub: WebSocketHub,
        gameId: String,
        resolved: ResolvedDisplayState,
        syncPayload: JsonObject
    ) {
        webSocketHub.updateDisplaySubscriptions(resolved.device.displayId, resolved.subscriptions)
        val modePayload = buildJsonObject {
            put("displayId", resolved.device.displayId)
            put("deviceName", resolved.device.deviceName)
            put("selectedMode", resolved.mode.name)
            put("assignedLayoutId", resolved.assignedLayout?.entity?.layoutId?.let { JsonPrimitive(it) } ?: JsonNull)
            resolved.assignedLayout?.let { put("activeLayout", it.toJsonObject()) }
            put("perDisplaySettings", resolved.settings.toJsonObject())
        }
        webSocketHub.sendToDisplay(
            displayId = resolved.device.displayId,
            eventType = ServerEventType.DISPLAY_MODE_CHANGED,
            gameId = gameId,
            payload = modePayload
        )
        webSocketHub.sendToDisplay(
            displayId = resolved.device.displayId,
            eventType = ServerEventType.DISPLAY_STATE_SYNC,
            gameId = gameId,
            payload = syncPayload
        )
    }

    suspend fun broadcastDisplayLayoutUpdated(
        webSocketHub: WebSocketHub,
        gameId: String,
        resolved: ResolvedDisplayState,
        syncPayload: JsonObject
    ) {
        webSocketHub.updateDisplaySubscriptions(resolved.device.displayId, resolved.subscriptions)
        val layoutPayload = buildJsonObject {
            put("displayId", resolved.device.displayId)
            put("deviceName", resolved.device.deviceName)
            put("selectedMode", resolved.mode.name)
            put("assignedLayoutId", resolved.assignedLayout?.entity?.layoutId?.let { JsonPrimitive(it) } ?: JsonNull)
            resolved.assignedLayout?.let { put("activeLayout", it.toJsonObject()) }
        }
        webSocketHub.sendToDisplay(
            displayId = resolved.device.displayId,
            eventType = ServerEventType.DISPLAY_LAYOUT_UPDATED,
            gameId = gameId,
            payload = layoutPayload
        )
        webSocketHub.sendToDisplay(
            displayId = resolved.device.displayId,
            eventType = ServerEventType.DISPLAY_STATE_SYNC,
            gameId = gameId,
            payload = syncPayload
        )
    }

    suspend fun broadcastDisplaySettingsUpdated(
        webSocketHub: WebSocketHub,
        gameId: String,
        resolved: ResolvedDisplayState
    ) {
        val payload = buildJsonObject {
            put("displayId", resolved.device.displayId)
            put("perDisplaySettings", resolved.settings.toJsonObject())
        }
        webSocketHub.sendToDisplay(
            displayId = resolved.device.displayId,
            eventType = ServerEventType.DISPLAY_SETTINGS_UPDATED,
            gameId = gameId,
            payload = payload
        )
    }

    suspend fun broadcastWinnerReview(
        webSocketHub: WebSocketHub,
        winner: WinnerRecordEntity,
        eventType: ServerEventType
    ) {
        val payload = buildJsonObject {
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
        webSocketHub.broadcast(
            eventType = eventType,
            gameId = winner.gameId,
            roles = setOf(SessionRole.PLAYER, SessionRole.ADMIN),
            payload = payload
        )
        webSocketHub.broadcastToTvDisplays(
            eventType = eventType,
            gameId = winner.gameId,
            requiredCategory = DisplaySubscriptionCategory.WINNERS
        ) { payload }
    }

    suspend fun broadcastNewGameSync(
        webSocketHub: WebSocketHub,
        repository: BingoServerRepository,
        engineRepository: BingoEngineRepository,
        newGame: GameEntity,
        tvSettings: TvDisplaySettings = TvDisplaySettings(),
        displayRepository: DisplayManagementRepository? = null
    ) {
        val connections = webSocketHub.listConnections()
        if (connections.isEmpty()) return

        var cachedTvPayload: JsonObject? = null
        var cachedAdminPayload: JsonObject? = null

        for (conn in connections) {
            when (conn.role) {
                SessionRole.TV -> {
                    val connDisplayId = conn.displayId
                    val resolved = if (connDisplayId != null && displayRepository != null) {
                        displayRepository.getDisplay(connDisplayId)
                    } else {
                        null
                    }
                    if (resolved != null) {
                        val payload = buildTvStateSyncPayload(
                            repository = repository,
                            engineRepository = engineRepository,
                            gameId = newGame.gameId,
                            tvSettings = resolved.settings.toTvDisplaySettings(tvSettings),
                            resolvedDisplay = resolved
                        )
                        webSocketHub.sendToConnection(
                            conn,
                            webSocketHub.createEnvelope(ServerEventType.DISPLAY_STATE_SYNC, newGame.gameId, payload)
                        )
                    } else {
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


