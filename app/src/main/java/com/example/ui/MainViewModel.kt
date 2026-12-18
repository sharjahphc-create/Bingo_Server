package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.backup.BackupValidationResult
import com.example.data.backup.DatabaseSummary
import com.example.data.backup.GameHistoryRecord
import com.example.data.backup.RestoreResult
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.DisplaySettingsEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.ServerSettingsEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.data.repository.DisplayLayoutRecord
import com.example.data.repository.EngineResult
import com.example.data.repository.ResolvedDisplayState
import com.example.di.AppContainer
import com.example.domain.model.ActorType
import com.example.domain.model.AutoCallerState
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.domain.model.CardStatus
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.CustomLayoutConfig
import com.example.domain.model.DisplayDeviceType
import com.example.domain.model.LayoutTemplateKey
import com.example.domain.model.NetworkInfo
import com.example.domain.model.SelectiveDisplayMode
import com.example.domain.model.ServerEventType
import com.example.domain.model.ServerLifecycleStatus
import com.example.domain.model.ServerRuntimeState
import com.example.domain.model.TvDisplaySettings
import com.example.domain.model.WinnerStatus
import com.example.engine.LiveMonitoringEngine
import com.example.engine.LiveMonitoringSnapshot
import com.example.engine.NearBingoAlert
import com.example.engine.VoiceAnnouncementState
import com.example.engine.WinnerDetectionEngine
import com.example.server.BingoEventBroadcaster
import com.example.server.BingoEventBroadcaster.toDto
import com.example.server.BingoEventBroadcaster.toTvDisplaySettings
import com.example.server.buildTvStateSyncPayload
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayLayoutDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class MainUiState(
    val isInitialized: Boolean = false,
    val settings: ServerSettingsEntity = ServerSettingsEntity(),
    val currentGame: GameEntity? = null,
    val players: List<PlayerEntity> = emptyList(),
    val cards: List<BingoCardEntity> = emptyList(),
    val calledNumbers: List<CalledNumberEntity> = emptyList(),
    val activePatterns: List<WinningPatternEntity> = emptyList(),
    val availablePatterns: List<WinningPatternEntity> = emptyList(),
    val winners: List<WinnerRecordEntity> = emptyList(),
    val nearBingoAlerts: List<NearBingoAlert> = emptyList(),
    val monitoringSnapshot: LiveMonitoringSnapshot = LiveMonitoringSnapshot(),
    val voiceState: VoiceAnnouncementState = VoiceAnnouncementState(),
    val tvDisplaySettings: TvDisplaySettings = TvDisplaySettings(),
    val autoCallerState: AutoCallerState = AutoCallerState(),
    val activeSessionCount: Int = 0,
    val runtimeState: ServerRuntimeState = ServerRuntimeState(),
    val networkInfo: NetworkInfo = NetworkInfo(null, "Detecting...", false),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val auditFilter: ActorType? = null,
    val databaseSummary: DatabaseSummary = DatabaseSummary(),
    val gameHistory: List<GameHistoryRecord> = emptyList(),
    val recoveredActiveGameNotice: String? = null,
    val displays: List<DisplayDeviceDto> = emptyList(),
    val displayLayouts: List<DisplayLayoutDto> = emptyList()
) {
    val requiresPinSetup: Boolean
        get() = isInitialized && !settings.isAdminPinConfigured

    val pendingWinnerCount: Int
        get() = winners.count { it.status == WinnerStatus.DETECTED.name }

    val registeredPlayerCount: Int
        get() = players.count { !it.isRevoked }

    val connectedPlayerCount: Int
        get() = players.count { !it.isRevoked && it.connectionStatus == ConnectionStatus.CONNECTED.name }

    val assignedCardCount: Int
        get() = cards.count { it.cardStatus != CardStatus.VOIDED.name }

    val activeCardCount: Int
        get() = cards.count { it.cardStatus == CardStatus.ACTIVE.name }

    val currentFormat: BingoFormat
        get() = BingoFormat.fromStored(currentGame?.bingoFormat ?: settings.defaultBingoFormat)

    val remainingNumberCount: Int
        get() = (currentFormat.maxNumber - calledNumbers.size).coerceAtLeast(0)

    val activePort: Int
        get() = if (runtimeState.status == ServerLifecycleStatus.RUNNING) runtimeState.port else settings.port

    val joinUrl: String?
        get() {
            val base = networkInfo.buildUrl(activePort) ?: return null
            val code = currentGame?.gameCode
            return if (!code.isNullOrBlank()) "$base/?code=$code" else base
        }

    val tvDisplayUrl: String?
        get() = networkInfo.buildUrl(activePort)?.let { "$it/tv" }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _auditFilter = MutableStateFlow<ActorType?>(null)
    val auditFilter: StateFlow<ActorType?> = _auditFilter.asStateFlow()

    private val _databaseSummary = MutableStateFlow(DatabaseSummary())
    private val _gameHistory = MutableStateFlow<List<GameHistoryRecord>>(emptyList())
    private val _recoveredActiveGameNotice = MutableStateFlow<String?>(null)

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private val auditLogsFlow = _auditFilter.flatMapLatest { filter ->
        container.repository.observeAuditLogs(actorFilter = filter, limit = 200)
    }

    private val reliabilityFlow = combine(
        _databaseSummary,
        _gameHistory,
        _recoveredActiveGameNotice,
        container.voiceAnnouncer.state,
        container.tvDisplaySettingsStore.settings
    ) { dbSummary, history, recoveryNotice, voice, tvSettings ->
        ReliabilitySnapshot(dbSummary, history, recoveryNotice, voice, tvSettings)
    }

    private val coreDataFlow = combine(
        container.repository.settingsFlow,
        container.repository.currentGameFlow,
        container.repository.currentGamePlayersFlow,
        container.repository.observeActiveSessions()
    ) { settings, game, players, sessions ->
        CoreSnapshot(settings, game, players, sessions.size)
    }

    private val engineDataFlow = combine(
        container.engineRepository.currentGameCardsFlow,
        container.engineRepository.currentGameCallsFlow,
        container.autoCallerController.state
    ) { cards, calls, autoCaller ->
        EngineSnapshot(cards, calls, autoCaller)
    }

    private val patternAndWinnerFlow = combine(
        container.engineRepository.currentGameActivePatternsFlow,
        container.engineRepository.currentFormatPatternsFlow,
        container.engineRepository.currentGameWinnersFlow
    ) { activePatterns, availablePatterns, winners ->
        PatternWinnerSnapshot(activePatterns, availablePatterns, winners)
    }

    private val displayDataFlow = combine(
        container.displayRepository.displaysFlow,
        container.displayRepository.layoutsFlow,
        container.webSocketHub.activeConnectionCount
    ) { resolvedDisplays, layouts, wsCount ->
        DisplaySnapshot(
            wsCount = wsCount,
            displays = resolvedDisplays.map { resolved ->
                resolved.toDto(
                    isSocketLive = container.webSocketHub.hasActiveSocketForDisplay(resolved.device.displayId)
                )
            },
            layouts = layouts.map { it.toDto() }
        )
    }

    private val liveStatusFlow = combine(
        container.embeddedServer.runtimeState,
        displayDataFlow,
        container.networkMonitor.networkInfo,
        auditLogsFlow,
        _auditFilter
    ) { runtime, displaySnap, network, logs, filter ->
        LiveSnapshot(
            runtimeState = runtime.copy(activeWebSocketConnections = displaySnap.wsCount),
            networkInfo = network,
            auditLogs = logs,
            auditFilter = filter,
            displays = displaySnap.displays,
            displayLayouts = displaySnap.layouts
        )
    }

    val uiState: StateFlow<MainUiState> = combine(
        coreDataFlow,
        engineDataFlow,
        patternAndWinnerFlow,
        liveStatusFlow,
        reliabilityFlow
    ) { core, engine, pw, live, reliability ->
        val calledSet = engine.calls.mapTo(HashSet()) { it.number }
        val playersById = core.players.associateBy { it.playerId }
        val nearBingo = if (engine.cards.isNotEmpty() && pw.activePatterns.isNotEmpty() && calledSet.isNotEmpty()) {
            WinnerDetectionEngine.evaluateGame(
                cards = engine.cards,
                playersById = playersById,
                calledNumbers = calledSet,
                activePatterns = pw.activePatterns,
                existingWinners = pw.winners
            ).nearBingoAlerts
        } else {
            emptyList()
        }
        val monitoring = LiveMonitoringEngine.computeSnapshot(
            players = core.players,
            cards = engine.cards,
            calledNumbers = calledSet,
            activePatterns = pw.activePatterns,
            winners = pw.winners
        )

        MainUiState(
            isInitialized = core.settings != null,
            settings = core.settings ?: ServerSettingsEntity(),
            currentGame = core.game,
            players = core.players,
            cards = engine.cards,
            calledNumbers = engine.calls,
            activePatterns = pw.activePatterns,
            availablePatterns = pw.availablePatterns,
            winners = pw.winners,
            nearBingoAlerts = nearBingo,
            monitoringSnapshot = monitoring,
            voiceState = reliability.voiceState,
            tvDisplaySettings = reliability.tvDisplaySettings,
            autoCallerState = engine.autoCaller,
            activeSessionCount = core.activeSessionCount,
            runtimeState = live.runtimeState,
            networkInfo = live.networkInfo,
            auditLogs = live.auditLogs,
            auditFilter = live.auditFilter,
            databaseSummary = reliability.databaseSummary,
            gameHistory = reliability.gameHistory,
            recoveredActiveGameNotice = reliability.recoveredActiveGameNotice,
            displays = live.displays,
            displayLayouts = live.displayLayouts
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState()
    )

    init {
        viewModelScope.launch {
            val settings = container.repository.getOrCreateSettings()
            val game = container.repository.ensureActiveLobbyGame()
            container.displayRepository.ensureBuiltInLayouts()
            container.engineRepository.getActivePatternsForGame(game.gameId)
            val existingCalls = container.engineRepository.getCallsForGame(game.gameId)
            if ((game.status == "ACTIVE" || game.status == "PAUSED") && existingCalls.isNotEmpty()) {
                _recoveredActiveGameNotice.value =
                    "Recovered ${game.status.lowercase()} game '${game.title}' (${game.gameCode}) with ${existingCalls.size} called number(s)."
            }
            refreshHistoryAndSummaryInternal()
            container.networkMonitor.refresh()
            if (settings.serverDesiredRunning &&
                container.embeddedServer.runtimeState.value.status == ServerLifecycleStatus.STOPPED
            ) {
                container.startServerService(settings.port)
            }
        }
    }

    fun configureInitialPin(pin: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val result = container.repository.configureInitialAdminPin(pin)
            if (result.isSuccess) {
                onResult(null)
            } else {
                onResult(result.exceptionOrNull()?.message ?: "Unable to configure PIN.")
            }
        }
    }

    fun startServer() {
        val port = uiState.value.settings.port
        container.networkMonitor.refresh()
        container.startServerService(port)
    }

    fun stopServer() {
        container.autoCallerController.stop()
        container.stopServerService()
    }

    fun refreshNetwork() {
        container.networkMonitor.refresh()
    }

    fun createNewLobby() {
        viewModelScope.launch {
            container.autoCallerController.stop()
            val game = container.repository.createNewLobbyGame(ActorType.ADMIN, rotateCode = false)
            BingoEventBroadcaster.broadcastNewGameSync(
                webSocketHub = container.webSocketHub,
                repository = container.repository,
                engineRepository = container.engineRepository,
                newGame = game,
                tvSettings = container.tvDisplaySettingsStore.current(),
                displayRepository = container.displayRepository
            )
            _snackbarEvents.tryEmit("New round ready — same room code ${game.gameCode}")
        }
    }

    fun rotateRoomCode() {
        viewModelScope.launch {
            container.autoCallerController.stop()
            val game = container.repository.createNewLobbyGame(ActorType.ADMIN, rotateCode = true)
            container.webSocketHub.disconnectPlayerSockets(
                gameId = game.gameId,
                reason = "Host generated a new room code (${game.gameCode}). Please join again."
            )
            BingoEventBroadcaster.broadcastNewGameSync(
                webSocketHub = container.webSocketHub,
                repository = container.repository,
                engineRepository = container.engineRepository,
                newGame = game,
                tvSettings = container.tvDisplaySettingsStore.current(),
                displayRepository = container.displayRepository
            )
            _snackbarEvents.tryEmit("New room code: ${game.gameCode}")
        }
    }

    // --- Phase 2: Game Lifecycle & Bingo Engine Actions ---

    fun createGame(title: String, format: BingoFormat, maxCardsPerPlayer: Int) {
        viewModelScope.launch {
            container.autoCallerController.stop()
            when (val res = container.engineRepository.createGame(title, format, maxCardsPerPlayer)) {
                is EngineResult.Success -> {
                    BingoEventBroadcaster.broadcastNewGameSync(
                        webSocketHub = container.webSocketHub,
                        repository = container.repository,
                        engineRepository = container.engineRepository,
                        newGame = res.data,
                        tvSettings = container.tvDisplaySettingsStore.current(),
                        displayRepository = container.displayRepository
                    )
                    _snackbarEvents.tryEmit("New game ready — same room code ${res.data.gameCode}")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun startOrResumeGame() {
        viewModelScope.launch {
            when (val res = container.engineRepository.startOrResumeGame()) {
                is EngineResult.Success -> {
                    val data = res.data
                    container.webSocketHub.broadcast(
                        eventType = data.eventType,
                        gameId = data.game.gameId,
                        payload = buildJsonObject {
                            put("gameCode", data.game.gameCode)
                            put("status", data.game.status)
                            put("bingoFormat", data.game.bingoFormat)
                        }
                    )
                    val verb = if (data.eventType == ServerEventType.GAME_STARTED) "Game started" else "Game resumed"
                    _snackbarEvents.tryEmit(verb)
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun pauseGame() {
        viewModelScope.launch {
            container.autoCallerController.stop()
            when (val res = container.engineRepository.pauseGame()) {
                is EngineResult.Success -> {
                    val data = res.data
                    container.webSocketHub.broadcast(
                        eventType = data.eventType,
                        gameId = data.game.gameId,
                        payload = buildJsonObject {
                            put("gameCode", data.game.gameCode)
                            put("status", data.game.status)
                        }
                    )
                    _snackbarEvents.tryEmit("Game paused")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun finishGame() {
        viewModelScope.launch {
            container.autoCallerController.stop()
            when (val res = container.engineRepository.finishGame()) {
                is EngineResult.Success -> {
                    val data = res.data
                    container.webSocketHub.broadcast(
                        eventType = data.eventType,
                        gameId = data.game.gameId,
                        payload = buildJsonObject {
                            put("gameCode", data.game.gameCode)
                            put("status", data.game.status)
                        }
                    )
                    _snackbarEvents.tryEmit("Game finished")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun callNextRandomNumber() {
        callNumberInternal(requestedNumber = null)
    }

    fun callSpecificNumber(number: Int) {
        callNumberInternal(requestedNumber = number)
    }

    private fun callNumberInternal(requestedNumber: Int?) {
        viewModelScope.launch {
            when (
                val res = container.engineRepository.callNumber(
                    requestedNumber = requestedNumber,
                    calledBy = CallSource.MANUAL,
                    actorType = ActorType.ADMIN
                )
            ) {
                is EngineResult.Success -> {
                    val data = res.data
                    val tvSettings = container.tvDisplaySettingsStore.current()
                    val trackerEntries = container.engineRepository.computeTvTrackerEntriesForGame(
                        gameId = data.game.gameId,
                        maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                        maxEntries = tvSettings.maxNearWinEntriesShown
                    )
                    BingoEventBroadcaster.broadcastNumberCallOutcome(container.webSocketHub, data, trackerEntries)
                    val format = BingoFormat.fromStored(data.game.bingoFormat)
                    container.voiceAnnouncer.announceNumberCall(data.calledNumber, format)
                    if (data.detectedWinners.isNotEmpty()) {
                        container.autoCallerController.stop()
                        container.voiceAnnouncer.announceDetectedWinners(data.detectedWinners)
                        val summary = data.detectedWinners.joinToString {
                            "${it.playerDisplayName} (#${it.cardNumber})"
                        }
                        _snackbarEvents.tryEmit("Bingo detected: $summary")
                    }
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun toggleAutoCaller() {
        if (container.autoCallerController.state.value.isRunning) {
            container.autoCallerController.stop()
        } else {
            if (uiState.value.currentGame?.status != "ACTIVE") {
                _snackbarEvents.tryEmit("Start the game before enabling Auto-Call")
                return
            }
            container.autoCallerController.start()
        }
    }

    fun setAutoCallInterval(seconds: Int) {
        container.autoCallerController.setIntervalSeconds(seconds)
    }

    fun autoAssignCardsToPlayer(playerId: String, count: Int) {
        viewModelScope.launch {
            when (val res = container.engineRepository.autoAssignCardsToPlayer(playerId, count)) {
                is EngineResult.Success -> {
                    val assigned = res.data
                    val gameId = assigned.firstOrNull()?.gameId ?: uiState.value.currentGame?.gameId
                    if (gameId != null) {
                        val totalOwned = container.engineRepository.getCardsForPlayer(gameId, playerId).size
                        container.webSocketHub.sendToPlayer(
                            playerId = playerId,
                            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                            gameId = gameId,
                            payload = buildJsonObject {
                                put("reason", "CARDS_ASSIGNED")
                                put("playerId", playerId)
                                put("newlyAssignedCount", assigned.size)
                                put("assignedCardCount", totalOwned)
                            }
                        )
                        pushTvTrackerUpdate(gameId, "CARDS_ASSIGNED")
                    }
                    _snackbarEvents.tryEmit("Assigned ${assigned.size} unique card(s)")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun manualAssignCardToPlayer(playerId: String, requestedCardNumber: Int?) {
        viewModelScope.launch {
            when (
                val res = container.engineRepository.manualAssignCardToPlayer(
                    playerId = playerId,
                    requestedCardNumber = requestedCardNumber
                )
            ) {
                is EngineResult.Success -> {
                    val card = res.data
                    val totalOwned = container.engineRepository.getCardsForPlayer(card.gameId, playerId).size
                    container.webSocketHub.sendToPlayer(
                        playerId = playerId,
                        eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                        gameId = card.gameId,
                        payload = buildJsonObject {
                            put("reason", "CARDS_ASSIGNED")
                            put("playerId", playerId)
                            put("newlyAssignedCount", 1)
                            put("assignedCardCount", totalOwned)
                        }
                    )
                    pushTvTrackerUpdate(card.gameId, "CARDS_ASSIGNED")
                    _snackbarEvents.tryEmit("Assigned card #${card.cardNumber}")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun autoAssignCardsToAll(targetCardsPerPlayer: Int) {
        viewModelScope.launch {
            when (val res = container.engineRepository.autoAssignCardsToAllPlayers(targetCardsPerPlayer)) {
                is EngineResult.Success -> {
                    val gameId = uiState.value.currentGame?.gameId
                    if (res.data > 0 && gameId != null) {
                        container.webSocketHub.broadcast(
                            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                            gameId = gameId,
                            payload = buildJsonObject {
                                put("reason", "CARDS_BULK_ASSIGNED")
                                put("totalNewlyAssigned", res.data)
                            }
                        )
                        pushTvTrackerUpdate(gameId, "CARDS_BULK_ASSIGNED")
                    }
                    val msg = if (res.data == 0) {
                        "All players already have at least $targetCardsPerPlayer card(s)"
                    } else {
                        "Auto-assigned ${res.data} card(s) across players"
                    }
                    _snackbarEvents.tryEmit(msg)
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun voidCard(cardId: String) {
        viewModelScope.launch {
            val targetCard = uiState.value.cards.firstOrNull { it.cardId == cardId }
            when (val res = container.engineRepository.voidCard(cardId)) {
                is EngineResult.Success -> {
                    if (targetCard != null) {
                        container.webSocketHub.sendToPlayer(
                            playerId = targetCard.playerId,
                            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                            gameId = targetCard.gameId,
                            payload = buildJsonObject {
                                put("reason", "CARD_VOIDED")
                                put("playerId", targetCard.playerId)
                                put("cardId", cardId)
                            }
                        )
                        pushTvTrackerUpdate(targetCard.gameId, "CARD_VOIDED")
                    }
                    _snackbarEvents.tryEmit("Card voided")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    // --- Phase 4: Winning Patterns & Winner Override Actions ---

    fun updateGamePatterns(patternIds: List<String>) {
        viewModelScope.launch {
            when (val res = container.engineRepository.setGamePatterns(patternIds)) {
                is EngineResult.Success -> {
                    val gameId = uiState.value.currentGame?.gameId
                    if (gameId != null) {
                        container.webSocketHub.broadcast(
                            eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                            gameId = gameId,
                            payload = buildJsonObject { put("reason", "PATTERNS_UPDATED") }
                        )
                        pushTvTrackerUpdate(gameId, "PATTERNS_UPDATED")
                    }
                    _snackbarEvents.tryEmit("Active patterns updated (${res.data.size} selected)")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun createCustom75Pattern(name: String, mask5x5: List<List<Int>>) {
        viewModelScope.launch {
            when (val res = container.engineRepository.createCustom75Pattern(name, mask5x5)) {
                is EngineResult.Success -> {
                    _snackbarEvents.tryEmit("Saved custom pattern '${res.data.name}'")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun createCustom90Pattern(name: String, requiredRows: List<Int>) {
        viewModelScope.launch {
            when (val res = container.engineRepository.createCustom90Pattern(name, requiredRows)) {
                is EngineResult.Success -> {
                    _snackbarEvents.tryEmit("Saved custom pattern '${res.data.name}'")
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun deleteCustomPattern(patternId: String) {
        viewModelScope.launch {
            when (val res = container.engineRepository.deleteCustomPattern(patternId)) {
                is EngineResult.Success -> _snackbarEvents.tryEmit("Deleted custom pattern")
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun confirmWinner(winnerId: String) {
        viewModelScope.launch {
            when (
                val res = container.engineRepository.reviewWinner(
                    winnerId = winnerId,
                    targetStatus = WinnerStatus.CONFIRMED
                )
            ) {
                is EngineResult.Success -> {
                    val outcome = res.data
                    BingoEventBroadcaster.broadcastWinnerReview(
                        webSocketHub = container.webSocketHub,
                        winner = outcome.winner,
                        eventType = outcome.eventType
                    )
                    container.voiceAnnouncer.announceConfirmedWinner(outcome.winner)
                    _snackbarEvents.tryEmit(
                        "Confirmed winner: ${outcome.winner.playerDisplayName} (Card #${outcome.winner.cardNumber})"
                    )
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    fun overrideWinner(winnerId: String, status: WinnerStatus, reason: String) {
        viewModelScope.launch {
            when (
                val res = container.engineRepository.reviewWinner(
                    winnerId = winnerId,
                    targetStatus = status,
                    reasonRaw = reason
                )
            ) {
                is EngineResult.Success -> {
                    val outcome = res.data
                    BingoEventBroadcaster.broadcastWinnerReview(
                        webSocketHub = container.webSocketHub,
                        winner = outcome.winner,
                        eventType = outcome.eventType
                    )
                    pushTvTrackerUpdate(outcome.winner.gameId, "WINNER_REVIEWED")
                    _snackbarEvents.tryEmit(
                        "Recorded ${status.name.lowercase()} for ${outcome.winner.playerDisplayName}"
                    )
                }
                is EngineResult.Failure -> _snackbarEvents.tryEmit(res.message)
            }
        }
    }

    // --- Phase 5: Voice Announcement Controls ---

    fun toggleVoiceAnnouncements() {
        val next = !uiState.value.voiceState.enabled
        container.voiceAnnouncer.setEnabled(next)
        _snackbarEvents.tryEmit(if (next) "Voice announcements enabled" else "Voice announcements muted")
    }

    fun setVoiceEnabled(enabled: Boolean) {
        container.voiceAnnouncer.setEnabled(enabled)
    }

    fun setVoiceSpeechRate(rate: Float) {
        container.voiceAnnouncer.setSpeechRate(rate)
    }

    fun setVoiceAnnounceWinners(announce: Boolean) {
        container.voiceAnnouncer.setAnnounceWinners(announce)
    }

    fun testVoiceAnnouncement() {
        container.voiceAnnouncer.speakTestPhrase()
    }

    // --- Bingo Showtime: TV Display Settings & Test Triggers ---

    fun updateTvDisplaySettings(transform: (TvDisplaySettings) -> TvDisplaySettings) {
        val previous = container.tvDisplaySettingsStore.current()
        val updated = container.tvDisplaySettingsStore.update(transform)
        viewModelScope.launch {
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            BingoEventBroadcaster.broadcastTvSettingsUpdated(container.webSocketHub, gameId, updated)
            if (updated.maxRemainingThreshold != previous.maxRemainingThreshold ||
                updated.maxNearWinEntriesShown != previous.maxNearWinEntriesShown
            ) {
                pushTvTrackerUpdate(gameId, "TV_SETTINGS_UPDATED")
            }
        }
    }

    fun testTvAnimation() {
        viewModelScope.launch {
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            BingoEventBroadcaster.broadcastTvTestEvent(container.webSocketHub, gameId, "TEST_ANIMATION")
            _snackbarEvents.tryEmit("Sample animation triggered on TV display")
        }
    }

    fun testTvAnnouncement() {
        viewModelScope.launch {
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            BingoEventBroadcaster.broadcastTvTestEvent(container.webSocketHub, gameId, "TEST_ANNOUNCEMENT")
            _snackbarEvents.tryEmit("Test audio announcement sent to TV display")
        }
    }

    private suspend fun pushTvTrackerUpdate(gameId: String, reason: String) {
        val tvSettings = container.tvDisplaySettingsStore.current()
        val entries = container.engineRepository.computeTvTrackerEntriesForGame(
            gameId = gameId,
            maxRemainingThreshold = tvSettings.maxRemainingThreshold,
            maxEntries = tvSettings.maxNearWinEntriesShown
        )
        BingoEventBroadcaster.broadcastTvProgressUpdate(
            webSocketHub = container.webSocketHub,
            gameId = gameId,
            nearBingoCount = entries.count { it.isOneAway },
            trackerEntries = entries,
            reason = reason
        )
    }

    // --- Bingo Selective Display & Multi-TV Actions ---

    fun createDisplaySlot(
        deviceName: String,
        mode: SelectiveDisplayMode,
        layoutId: String? = null,
        onCreated: ((DisplayDeviceDto) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val created = container.displayRepository.createOrGetPreconfiguredDisplay(
                deviceName = deviceName,
                deviceType = DisplayDeviceType.BROWSER_TV,
                initialMode = mode,
                layoutId = layoutId,
                defaults = container.tvDisplaySettingsStore.current()
            )
            val dto = created.toDto(isSocketLive = false)
            _snackbarEvents.tryEmit("Created display '${created.device.deviceName}' (${created.mode.shortLabel})")
            onCreated?.invoke(dto)
        }
    }

    fun switchDisplayMode(
        displayId: String,
        mode: SelectiveDisplayMode,
        layoutId: String? = null
    ) {
        viewModelScope.launch {
            val updated = container.displayRepository.updateDisplayMode(
                displayId = displayId,
                mode = mode,
                layoutId = layoutId
            ) ?: run {
                _snackbarEvents.tryEmit("Display not found")
                return@launch
            }
            pushModeChangeToDisplay(updated)
            _snackbarEvents.tryEmit("${updated.device.deviceName} -> ${updated.mode.shortLabel}")
        }
    }

    fun assignLayoutToDisplay(displayId: String, layoutId: String) {
        viewModelScope.launch {
            val updated = container.displayRepository.assignLayoutToDisplay(
                displayId = displayId,
                layoutId = layoutId
            ) ?: run {
                _snackbarEvents.tryEmit("Display or layout not found")
                return@launch
            }
            pushLayoutChangeToDisplay(updated)
            _snackbarEvents.tryEmit("${updated.device.deviceName} layout: ${updated.assignedLayout?.entity?.layoutName ?: "Custom"}")
        }
    }

    fun updatePerDisplaySettings(
        displayId: String,
        transform: (DisplaySettingsEntity) -> DisplaySettingsEntity
    ) {
        viewModelScope.launch {
            val updated = container.displayRepository.updateDisplaySettings(displayId, transform) ?: return@launch
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            BingoEventBroadcaster.broadcastDisplaySettingsUpdated(container.webSocketHub, gameId, updated)
            val syncPayload = buildTvStateSyncPayload(
                repository = container.repository,
                engineRepository = container.engineRepository,
                gameId = gameId,
                tvSettings = updated.settings.toTvDisplaySettings(container.tvDisplaySettingsStore.current()),
                resolvedDisplay = updated
            )
            container.webSocketHub.sendToDisplay(
                displayId = displayId,
                eventType = ServerEventType.DISPLAY_STATE_SYNC,
                gameId = gameId,
                payload = syncPayload
            )
        }
    }

    fun renameDisplay(displayId: String, newName: String) {
        viewModelScope.launch {
            if (newName.isBlank()) {
                _snackbarEvents.tryEmit("Display name cannot be blank")
                return@launch
            }
            val updated = container.displayRepository.renameDisplay(displayId, newName) ?: return@launch
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            val syncPayload = buildTvStateSyncPayload(
                repository = container.repository,
                engineRepository = container.engineRepository,
                gameId = gameId,
                tvSettings = updated.settings.toTvDisplaySettings(container.tvDisplaySettingsStore.current()),
                resolvedDisplay = updated
            )
            container.webSocketHub.sendToDisplay(
                displayId = displayId,
                eventType = ServerEventType.DISPLAY_STATE_SYNC,
                gameId = gameId,
                payload = syncPayload
            )
            _snackbarEvents.tryEmit("Renamed to ${updated.device.deviceName}")
        }
    }

    fun disconnectDisplay(displayId: String, removeRecord: Boolean) {
        viewModelScope.launch {
            val existing = container.displayRepository.getDisplay(displayId) ?: return@launch
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            container.webSocketHub.disconnectDisplay(
                displayId = displayId,
                gameId = gameId,
                reason = "Disconnected by host administrator"
            )
            if (removeRecord) {
                container.displayRepository.deleteDisplay(displayId)
                _snackbarEvents.tryEmit("Removed ${existing.device.deviceName}")
            } else {
                container.displayRepository.markDisplayDisconnected(displayId)
                _snackbarEvents.tryEmit("Disconnected ${existing.device.deviceName}")
            }
        }
    }

    fun testDisplayEvent(displayId: String, kind: String) {
        viewModelScope.launch {
            val gameId = uiState.value.currentGame?.gameId
                ?: container.repository.ensureActiveLobbyGame().gameId
            BingoEventBroadcaster.broadcastTvTestEvent(
                webSocketHub = container.webSocketHub,
                gameId = gameId,
                kind = kind,
                targetDisplayId = displayId
            )
            _snackbarEvents.tryEmit("Sent test signal to display")
        }
    }

    fun saveCustomDisplayLayout(
        layoutId: String?,
        layoutName: String,
        templateKey: LayoutTemplateKey,
        config: CustomLayoutConfig,
        assignToDisplayId: String? = null
    ) {
        viewModelScope.launch {
            if (layoutName.isBlank()) {
                _snackbarEvents.tryEmit("Layout name cannot be blank")
                return@launch
            }
            val saved = container.displayRepository.saveCustomLayout(
                layoutId = layoutId,
                layoutName = layoutName,
                templateKey = templateKey,
                config = config
            )
            if (!assignToDisplayId.isNullOrBlank()) {
                container.displayRepository.assignLayoutToDisplay(
                    displayId = assignToDisplayId,
                    layoutId = saved.entity.layoutId
                )?.let { assigned ->
                    pushLayoutChangeToDisplay(assigned)
                }
            } else {
                container.displayRepository.listDisplays()
                    .filter { it.assignedLayout?.entity?.layoutId == saved.entity.layoutId }
                    .forEach { affected -> pushLayoutChangeToDisplay(affected) }
            }
            _snackbarEvents.tryEmit("Saved layout '${saved.entity.layoutName}'")
        }
    }

    fun deleteCustomDisplayLayout(layoutId: String) {
        viewModelScope.launch {
            val existing = container.displayRepository.getLayout(layoutId) ?: return@launch
            if (existing.entity.isBuiltIn) {
                _snackbarEvents.tryEmit("Built-in templates cannot be deleted")
                return@launch
            }
            val affectedIds = container.displayRepository.deleteCustomLayout(layoutId)
            affectedIds.forEach { affectedId ->
                container.displayRepository.getDisplay(affectedId)?.let { resolved ->
                    pushModeChangeToDisplay(resolved)
                }
            }
            _snackbarEvents.tryEmit("Deleted layout '${existing.entity.layoutName}'")
        }
    }

    private suspend fun pushModeChangeToDisplay(resolved: ResolvedDisplayState) {
        val gameId = uiState.value.currentGame?.gameId
            ?: container.repository.ensureActiveLobbyGame().gameId
        val syncPayload = buildTvStateSyncPayload(
            repository = container.repository,
            engineRepository = container.engineRepository,
            gameId = gameId,
            tvSettings = resolved.settings.toTvDisplaySettings(container.tvDisplaySettingsStore.current()),
            resolvedDisplay = resolved
        )
        BingoEventBroadcaster.broadcastDisplayModeChanged(
            webSocketHub = container.webSocketHub,
            gameId = gameId,
            resolved = resolved,
            syncPayload = syncPayload
        )
    }

    private suspend fun pushLayoutChangeToDisplay(resolved: ResolvedDisplayState) {
        val gameId = uiState.value.currentGame?.gameId
            ?: container.repository.ensureActiveLobbyGame().gameId
        val syncPayload = buildTvStateSyncPayload(
            repository = container.repository,
            engineRepository = container.engineRepository,
            gameId = gameId,
            tvSettings = resolved.settings.toTvDisplaySettings(container.tvDisplaySettingsStore.current()),
            resolvedDisplay = resolved
        )
        BingoEventBroadcaster.broadcastDisplayLayoutUpdated(
            webSocketHub = container.webSocketHub,
            gameId = gameId,
            resolved = resolved,
            syncPayload = syncPayload
        )
    }

    // --- Phase 1: Players, Audit & Settings Actions ---

    fun revokePlayer(playerId: String) {
        viewModelScope.launch {
            val revoked = container.embeddedServer.revokePlayerAndDisconnect(playerId)
            if (revoked) {
                _snackbarEvents.tryEmit("Player session revoked and disconnected")
            }
        }
    }

    fun revokeAllSessions() {
        viewModelScope.launch {
            val count = container.embeddedServer.revokeAllAndDisconnect()
            _snackbarEvents.tryEmit("Revoked $count active session(s)")
        }
    }

    fun setAuditFilter(filter: ActorType?) {
        _auditFilter.value = filter
    }

    fun saveSettings(
        serverName: String,
        portText: String,
        format: BingoFormat,
        maxCards: Int,
        tokenExpiryText: String
    ) {
        viewModelScope.launch {
            val port = portText.toIntOrNull()
            if (port == null) {
                _snackbarEvents.tryEmit("Enter a valid numeric port (1024–65535)")
                return@launch
            }
            val expiry = tokenExpiryText.toIntOrNull()
            if (expiry == null) {
                _snackbarEvents.tryEmit("Enter a valid token expiry in minutes (15–10080)")
                return@launch
            }
            val result = container.repository.updateServerSettings(
                serverName = serverName,
                port = port,
                defaultBingoFormat = format,
                defaultMaxCardsPerPlayer = maxCards,
                tokenExpiryMinutes = expiry
            )
            if (result.isSuccess) {
                _snackbarEvents.tryEmit("Settings saved")
            } else {
                _snackbarEvents.tryEmit(result.exceptionOrNull()?.message ?: "Invalid settings")
            }
        }
    }

    fun updateAdminPin(currentPin: String, newPin: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val result = container.repository.updateAdminPin(currentPin, newPin)
            if (result.isSuccess) {
                onResult(null)
                _snackbarEvents.tryEmit("Administrator PIN updated")
            } else {
                onResult(result.exceptionOrNull()?.message ?: "Could not update PIN")
            }
        }
    }

    // --- Phase 6: Local Backup, Verified Restore, Game History & Fault Recovery ---

    fun dismissRecoveryNotice() {
        _recoveredActiveGameNotice.value = null
    }

    fun refreshHistoryAndSummary() {
        viewModelScope.launch {
            refreshHistoryAndSummaryInternal()
        }
    }

    private suspend fun refreshHistoryAndSummaryInternal() {
        runCatching {
            _databaseSummary.value = container.backupManager.getDatabaseSummary()
            _gameHistory.value = container.backupManager.getGameHistory()
        }
    }

    fun exportBackup(writeContent: suspend (String) -> Result<Unit>) {
        viewModelScope.launch {
            val exportResult = runCatching {
                val json = withContext(Dispatchers.IO) {
                    container.backupManager.exportBackupJson()
                }
                withContext(Dispatchers.IO) {
                    writeContent(json).getOrThrow()
                }
            }
            if (exportResult.isSuccess) {
                refreshHistoryAndSummaryInternal()
                _snackbarEvents.tryEmit("Backup exported with SHA-256 checksum")
            } else {
                _snackbarEvents.tryEmit(
                    exportResult.exceptionOrNull()?.message ?: "Unable to export backup file"
                )
            }
        }
    }

    fun inspectBackupJson(rawJson: String, onResult: (BackupValidationResult) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                container.backupManager.inspectBackupJson(rawJson)
            }
            if (result is BackupValidationResult.Invalid) {
                _snackbarEvents.tryEmit(result.reason)
            }
            onResult(result)
        }
    }

    fun confirmRestoreBackup(rawJson: String) {
        viewModelScope.launch {
            container.autoCallerController.stop()
            runCatching { container.embeddedServer.revokeAllAndDisconnect() }
            val result = withContext(Dispatchers.IO) {
                container.backupManager.restoreFromBackupJson(rawJson)
            }
            when (result) {
                is RestoreResult.Success -> {
                    val s = result.summary
                    _recoveredActiveGameNotice.value = null
                    refreshHistoryAndSummaryInternal()
                    _snackbarEvents.tryEmit(
                        "Restored ${s.gameCount} game(s) and ${s.cardCount} card(s). Admin PIN preserved."
                    )
                }
                is RestoreResult.Failure -> {
                    _snackbarEvents.tryEmit(result.reason)
                }
            }
        }
    }

    private data class CoreSnapshot(
        val settings: ServerSettingsEntity?,
        val game: GameEntity?,
        val players: List<PlayerEntity>,
        val activeSessionCount: Int
    )

    private data class EngineSnapshot(
        val cards: List<BingoCardEntity>,
        val calls: List<CalledNumberEntity>,
        val autoCaller: AutoCallerState
    )

    private data class PatternWinnerSnapshot(
        val activePatterns: List<WinningPatternEntity>,
        val availablePatterns: List<WinningPatternEntity>,
        val winners: List<WinnerRecordEntity>
    )

    private data class DisplaySnapshot(
        val wsCount: Int,
        val displays: List<DisplayDeviceDto>,
        val layouts: List<DisplayLayoutDto>
    )

    private data class LiveSnapshot(
        val runtimeState: ServerRuntimeState,
        val networkInfo: NetworkInfo,
        val auditLogs: List<AuditLogEntity>,
        val auditFilter: ActorType?,
        val displays: List<DisplayDeviceDto>,
        val displayLayouts: List<DisplayLayoutDto>
    )

    private data class ReliabilitySnapshot(
        val databaseSummary: DatabaseSummary,
        val gameHistory: List<GameHistoryRecord>,
        val recoveredActiveGameNotice: String?,
        val voiceState: VoiceAnnouncementState,
        val tvDisplaySettings: TvDisplaySettings
    )

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(container) as T
                }
            }
    }
}
