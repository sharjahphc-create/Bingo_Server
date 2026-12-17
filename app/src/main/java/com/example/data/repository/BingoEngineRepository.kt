package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.BingoServerDatabase
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.GamePatternEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.ActorType
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.domain.model.CardStatus
import com.example.domain.model.GameStatus
import com.example.domain.model.PatternRuleType
import com.example.domain.model.ServerEventType
import com.example.domain.model.TvTrackerEntry
import com.example.domain.model.WinnerStatus
import com.example.engine.BingoCardSerializer
import com.example.engine.BingoFormatEngine
import com.example.engine.GeneratedBingoCard
import com.example.engine.LiveMonitoringEngine
import com.example.engine.NearBingoAlert
import com.example.engine.PatternMaskSerializer
import com.example.engine.PatternPresets
import com.example.engine.WinnerDetectionEngine
import com.example.security.InputValidator
import com.example.security.TokenGenerator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import java.util.UUID

sealed interface EngineResult<out T> {
    data class Success<T>(val data: T) : EngineResult<T>
    data class Failure(val httpCode: Int, val errorCode: String, val message: String) : EngineResult<Nothing>
}

data class GameTransitionOutcome(
    val game: GameEntity,
    val eventType: ServerEventType
)

data class NumberCallOutcome(
    val game: GameEntity,
    val calledNumber: CalledNumberEntity,
    val totalCalled: Int,
    val remainingCount: Int,
    val idempotentReplay: Boolean,
    val detectedWinners: List<WinnerRecordEntity> = emptyList(),
    val nearBingoAlerts: List<NearBingoAlert> = emptyList()
)

data class WinnerReviewOutcome(
    val winner: WinnerRecordEntity,
    val eventType: ServerEventType
)

/**
 * Authoritative Phase 2 Bingo Engine repository.
 * Handles game creation, 75/90-ball multi-card assignment, unique card enforcement,
 * game lifecycle transitions, and idempotent number calling inside Room transactions.
 */
class BingoEngineRepository(
    private val database: BingoServerDatabase,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val gameDao = database.gameDao()
    private val playerDao = database.playerDao()
    private val cardDao = database.bingoCardDao()
    private val calledNumberDao = database.calledNumberDao()
    private val auditLogDao = database.auditLogDao()
    private val patternDao = database.winningPatternDao()
    private val gamePatternDao = database.gamePatternDao()
    private val winnerDao = database.winnerRecordDao()

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentGameCardsFlow: Flow<List<BingoCardEntity>> =
        gameDao.observeCurrentGame().flatMapLatest { game ->
            if (game == null) flowOf(emptyList()) else cardDao.observeCardsForGame(game.gameId)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentGameCallsFlow: Flow<List<CalledNumberEntity>> =
        gameDao.observeCurrentGame().flatMapLatest { game ->
            if (game == null) flowOf(emptyList()) else calledNumberDao.observeCallsForGame(game.gameId)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentGameActivePatternsFlow: Flow<List<WinningPatternEntity>> =
        gameDao.observeCurrentGame().flatMapLatest { game ->
            if (game == null) flowOf(emptyList()) else gamePatternDao.observePatternsForGame(game.gameId)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentFormatPatternsFlow: Flow<List<WinningPatternEntity>> =
        gameDao.observeCurrentGame().flatMapLatest { game ->
            val fmt = game?.bingoFormat ?: BingoFormat.BALL_75.name
            patternDao.observePatternsByFormat(fmt)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    val currentGameWinnersFlow: Flow<List<WinnerRecordEntity>> =
        gameDao.observeCurrentGame().flatMapLatest { game ->
            if (game == null) flowOf(emptyList()) else winnerDao.observeWinnersForGame(game.gameId)
        }

    suspend fun getCardsForPlayer(gameId: String, playerId: String): List<BingoCardEntity> =
        cardDao.getCardsForPlayer(gameId, playerId).filter { it.cardStatus != CardStatus.VOIDED.name }

    suspend fun getCardsForGame(gameId: String): List<BingoCardEntity> =
        cardDao.getCardsForGame(gameId)

    suspend fun getCallsForGame(gameId: String): List<CalledNumberEntity> =
        calledNumberDao.getCallsForGame(gameId)

    suspend fun countAssignedCardsForGame(gameId: String): Int =
        cardDao.countAssignedCardsForGame(gameId)

    suspend fun getPatternsForFormat(format: BingoFormat): List<WinningPatternEntity> {
        ensurePresetPatternsSeeded()
        return patternDao.getPatternsByFormat(format.name)
    }

    suspend fun getActivePatternsForGame(gameId: String): List<WinningPatternEntity> {
        val game = gameDao.getById(gameId) ?: return emptyList()
        return ensureDefaultPatternsForGame(game)
    }

    suspend fun getWinnersForGame(gameId: String): List<WinnerRecordEntity> =
        winnerDao.getWinnersForGame(gameId)

    suspend fun computeTvTrackerEntriesForGame(
        gameId: String,
        maxRemainingThreshold: Int = 3,
        maxEntries: Int = 8
    ): List<TvTrackerEntry> {
        val game = gameDao.getById(gameId) ?: return emptyList()
        val format = BingoFormat.fromStored(game.bingoFormat)
        val players = playerDao.getPlayersForGame(gameId)
        val cards = cardDao.getCardsForGame(gameId)
        val calls = calledNumberDao.getCallsForGame(gameId)
        val activePatterns = ensureDefaultPatternsForGame(game)
        val winners = winnerDao.getWinnersForGame(gameId)
        val calledSet = calls.mapTo(HashSet()) { it.number }
        return LiveMonitoringEngine.computeTvTrackerEntries(
            players = players,
            cards = cards,
            calledNumbers = calledSet,
            activePatterns = activePatterns,
            winners = winners,
            format = format,
            maxRemainingThreshold = maxRemainingThreshold,
            maxEntries = maxEntries
        )
    }

    suspend fun ensurePresetPatternsSeeded() {
        patternDao.insertAllIgnore(PatternPresets.allPresets(createdAt = 1L))
    }

    private suspend fun ensureDefaultPatternsForGame(game: GameEntity): List<WinningPatternEntity> {
        ensurePresetPatternsSeeded()
        val existing = gamePatternDao.getPatternsForGame(game.gameId)
        if (existing.isNotEmpty()) return existing

        val format = BingoFormat.fromStored(game.bingoFormat)
        val defaultId = PatternPresets.defaultPresetIdFor(format)
        gamePatternDao.insertAll(
            listOf(
                GamePatternEntity(
                    gameId = game.gameId,
                    patternId = defaultId,
                    sortOrder = 0,
                    assignedAt = clock()
                )
            )
        )
        return gamePatternDao.getPatternsForGame(game.gameId)
    }

    /**
     * Creates a new Bingo game in WAITING status with explicit format and max-cards-per-player cap.
     * Reuses the existing lobby code and carries active players over by default so players never
     * need to re-scan the QR code or re-enter a room code between rounds.
     */
    suspend fun createGame(
        titleRaw: String,
        bingoFormat: BingoFormat,
        maxCardsPerPlayer: Int,
        actorType: ActorType = ActorType.ADMIN,
        rotateCode: Boolean = false
    ): EngineResult<GameEntity> {
        val cleanTitle = titleRaw.trim().replace(Regex("\\s+"), " ")
        if (cleanTitle.length !in 2..48) {
            return EngineResult.Failure(400, "INVALID_GAME_TITLE", "Game title must be 2 to 48 characters.")
        }
        if (!InputValidator.isValidMaxCards(maxCardsPerPlayer)) {
            return EngineResult.Failure(400, "INVALID_MAX_CARDS", "Max cards per player must be between 1 and 20.")
        }

        val game = database.withTransaction {
            val now = clock()
            val previous = gameDao.getCurrentGame() ?: gameDao.getLatestGame()
            val targetCode = resolveRoomCodeAndArchivePrevious(
                database = database,
                previous = previous,
                rotateCode = rotateCode,
                now = now,
                generateUnique = ::generateUniqueGameCode
            )
            val created = GameEntity(
                gameId = UUID.randomUUID().toString(),
                gameCode = targetCode,
                title = cleanTitle,
                bingoFormat = bingoFormat.name,
                maxCardsPerPlayer = maxCardsPerPlayer,
                status = GameStatus.WAITING.name,
                createdAt = now,
                updatedAt = now
            )
            gameDao.insert(created)
            ensureDefaultPatternsForGame(created)
            val carriedCount = if (!rotateCode && previous != null) {
                carryActivePlayersToNewGame(
                    database = database,
                    previousGameId = previous.gameId,
                    newGameId = created.gameId,
                    now = now
                )
            } else {
                0
            }
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "GAME_CREATED",
                    targetType = "GAME",
                    targetId = created.gameId,
                    details = "Created ${bingoFormat.label} game '${created.title}' (${created.gameCode}), max $maxCardsPerPlayer card(s)/player, carried $carriedCount player(s)."
                )
            )
            created
        }
        return EngineResult.Success(game)
    }

    /**
     * Automatically generates and assigns [count] unique Bingo cards to [playerId],
     * strictly respecting maxCardsPerPlayer and game-wide uniqueness.
     */
    suspend fun autoAssignCardsToPlayer(
        playerId: String,
        count: Int,
        actorType: ActorType = ActorType.ADMIN
    ): EngineResult<List<BingoCardEntity>> {
        if (count <= 0) {
            return EngineResult.Failure(400, "INVALID_CARD_COUNT", "Card count must be at least 1.")
        }

        return database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No active game exists.")
            val player = playerDao.getById(playerId)
                ?: return@withTransaction EngineResult.Failure(404, "PLAYER_NOT_FOUND", "Player not found.")
            if (player.gameId != game.gameId || player.isRevoked) {
                return@withTransaction EngineResult.Failure(409, "PLAYER_INELIGIBLE", "Player is revoked or not in the current game.")
            }

            val existingActiveCount = cardDao.countActiveCardsForPlayer(game.gameId, playerId)
            if (existingActiveCount + count > game.maxCardsPerPlayer) {
                val remaining = (game.maxCardsPerPlayer - existingActiveCount).coerceAtLeast(0)
                return@withTransaction EngineResult.Failure(
                    409,
                    "MAX_CARDS_EXCEEDED",
                    "${player.displayName} can receive at most $remaining more card(s) (limit: ${game.maxCardsPerPlayer})."
                )
            }

            val format = BingoFormat.fromStored(game.bingoFormat)
            val existingFingerprints = cardDao.getCardsForGame(game.gameId)
                .mapTo(HashSet()) { it.cardFingerprint }
            var nextCardNumber = cardDao.getMaxCardNumber(game.gameId) + 1
            val now = clock()

            val assigned = mutableListOf<BingoCardEntity>()
            repeat(count) {
                val generated = BingoFormatEngine.generateUniqueCard(format, existingFingerprints)
                existingFingerprints.add(generated.fingerprint)
                assigned.add(
                    BingoCardEntity(
                        cardId = UUID.randomUUID().toString(),
                        gameId = game.gameId,
                        playerId = player.playerId,
                        cardNumber = nextCardNumber++,
                        bingoFormat = format.name,
                        cardNumbers = generated.serializedNumbers,
                        cardFingerprint = generated.fingerprint,
                        assignedAt = now,
                        cardStatus = CardStatus.ACTIVE.name
                    )
                )
            }

            cardDao.insertAll(assigned)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "CARDS_AUTO_ASSIGNED",
                    targetType = "PLAYER",
                    targetId = player.playerId,
                    details = "Assigned ${assigned.size} ${format.label} card(s) (#${assigned.first().cardNumber}–#${assigned.last().cardNumber}) to '${player.displayName}'."
                )
            )
            EngineResult.Success(assigned)
        }
    }

    /**
     * Automatically assigns cards to every active player in the current game up to [targetCardsPerPlayer]
     * (clamped by the game's maxCardsPerPlayer).
     */
    suspend fun autoAssignCardsToAllPlayers(
        targetCardsPerPlayer: Int,
        actorType: ActorType = ActorType.ADMIN
    ): EngineResult<Int> {
        if (targetCardsPerPlayer <= 0) {
            return EngineResult.Failure(400, "INVALID_CARD_COUNT", "Target cards per player must be at least 1.")
        }
        return database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No active game exists.")
            val effectiveTarget = targetCardsPerPlayer.coerceAtMost(game.maxCardsPerPlayer)
            val players = playerDao.getPlayersForGame(game.gameId).filterNot { it.isRevoked }
            if (players.isEmpty()) {
                return@withTransaction EngineResult.Failure(400, "NO_PLAYERS", "No registered players in the current game.")
            }

            val format = BingoFormat.fromStored(game.bingoFormat)
            val existingFingerprints = cardDao.getCardsForGame(game.gameId)
                .mapTo(HashSet()) { it.cardFingerprint }
            var nextCardNumber = cardDao.getMaxCardNumber(game.gameId) + 1
            val now = clock()
            val allToInsert = mutableListOf<BingoCardEntity>()

            for (player in players) {
                val owned = cardDao.countActiveCardsForPlayer(game.gameId, player.playerId)
                val needed = (effectiveTarget - owned).coerceAtLeast(0)
                repeat(needed) {
                    val generated = BingoFormatEngine.generateUniqueCard(format, existingFingerprints)
                    existingFingerprints.add(generated.fingerprint)
                    allToInsert.add(
                        BingoCardEntity(
                            cardId = UUID.randomUUID().toString(),
                            gameId = game.gameId,
                            playerId = player.playerId,
                            cardNumber = nextCardNumber++,
                            bingoFormat = format.name,
                            cardNumbers = generated.serializedNumbers,
                            cardFingerprint = generated.fingerprint,
                            assignedAt = now,
                            cardStatus = CardStatus.ACTIVE.name
                        )
                    )
                }
            }

            if (allToInsert.isNotEmpty()) {
                cardDao.insertAll(allToInsert)
                auditLogDao.insert(
                    AuditLogEntity(
                        timestamp = now,
                        actorType = actorType.name,
                        action = "CARDS_BULK_ASSIGNED",
                        targetType = "GAME",
                        targetId = game.gameId,
                        details = "Auto-assigned ${allToInsert.size} ${format.label} card(s) across ${players.size} player(s) (target $effectiveTarget/player)."
                    )
                )
            }
            EngineResult.Success(allToInsert.size)
        }
    }

    /**
     * Manual card assignment with explicit optional cardNumber and optional custom grid.
     * Strictly rejects duplicate cardNumber, duplicate grid layout (cardFingerprint), invalid format grid,
     * and exceeding maxCardsPerPlayer.
     */
    suspend fun manualAssignCardToPlayer(
        playerId: String,
        requestedCardNumber: Int? = null,
        customGrid: List<List<Int>>? = null,
        actorType: ActorType = ActorType.ADMIN
    ): EngineResult<BingoCardEntity> {
        if (requestedCardNumber != null && requestedCardNumber <= 0) {
            return EngineResult.Failure(400, "INVALID_CARD_NUMBER", "Card number must be a positive integer.")
        }

        return database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No active game exists.")
            val player = playerDao.getById(playerId)
                ?: return@withTransaction EngineResult.Failure(404, "PLAYER_NOT_FOUND", "Player not found.")
            if (player.gameId != game.gameId || player.isRevoked) {
                return@withTransaction EngineResult.Failure(409, "PLAYER_INELIGIBLE", "Player is revoked or not in the current game.")
            }

            val existingActiveCount = cardDao.countActiveCardsForPlayer(game.gameId, playerId)
            if (existingActiveCount >= game.maxCardsPerPlayer) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "MAX_CARDS_EXCEEDED",
                    "${player.displayName} has already reached the limit of ${game.maxCardsPerPlayer} card(s)."
                )
            }

            val cardNumber = requestedCardNumber ?: (cardDao.getMaxCardNumber(game.gameId) + 1)
            if (cardDao.existsCardNumber(game.gameId, cardNumber)) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "DUPLICATE_CARD_NUMBER",
                    "Card #$cardNumber is already assigned in this game."
                )
            }

            val format = BingoFormat.fromStored(game.bingoFormat)
            val generator = BingoFormatEngine.generatorFor(format)
            val generated: GeneratedBingoCard = if (customGrid != null) {
                if (!generator.validateGrid(customGrid)) {
                    return@withTransaction EngineResult.Failure(
                        400,
                        "INVALID_CARD_GRID",
                        "Provided card grid is not valid for ${format.label} Bingo."
                    )
                }
                val serialized = BingoCardSerializer.encodeGrid(customGrid)
                val fingerprint = BingoCardSerializer.computeFingerprint(format, customGrid)
                if (cardDao.existsFingerprint(game.gameId, fingerprint)) {
                    return@withTransaction EngineResult.Failure(
                        409,
                        "DUPLICATE_CARD_CONTENT",
                        "An identical ${format.label} card already exists in this game."
                    )
                }
                GeneratedBingoCard(format, customGrid, serialized, fingerprint)
            } else {
                val existingFingerprints = cardDao.getCardsForGame(game.gameId)
                    .mapTo(HashSet()) { it.cardFingerprint }
                BingoFormatEngine.generateUniqueCard(format, existingFingerprints)
            }

            val now = clock()
            val entity = BingoCardEntity(
                cardId = UUID.randomUUID().toString(),
                gameId = game.gameId,
                playerId = player.playerId,
                cardNumber = cardNumber,
                bingoFormat = format.name,
                cardNumbers = generated.serializedNumbers,
                cardFingerprint = generated.fingerprint,
                assignedAt = now,
                cardStatus = CardStatus.ACTIVE.name
            )
            cardDao.insert(entity)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "CARD_MANUALLY_ASSIGNED",
                    targetType = "CARD",
                    targetId = entity.cardId,
                    details = "Manually assigned ${format.label} card #$cardNumber to '${player.displayName}'."
                )
            )
            EngineResult.Success(entity)
        }
    }

    suspend fun voidCard(cardId: String, actorType: ActorType = ActorType.ADMIN): EngineResult<Unit> =
        database.withTransaction {
            val now = clock()
            cardDao.updateCardStatus(cardId, CardStatus.VOIDED.name)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "CARD_VOIDED",
                    targetType = "CARD",
                    targetId = cardId,
                    details = "Voided card $cardId."
                )
            )
            EngineResult.Success(Unit)
        }

    suspend fun startOrResumeGame(actorType: ActorType = ActorType.ADMIN): EngineResult<GameTransitionOutcome> =
        database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No game found.")
            val currentStatus = GameStatus.fromStored(game.status)
            val eventType = when (currentStatus) {
                GameStatus.WAITING -> ServerEventType.GAME_STARTED
                GameStatus.PAUSED -> ServerEventType.GAME_RESUMED
                GameStatus.ACTIVE -> return@withTransaction EngineResult.Failure(
                    409,
                    "GAME_ALREADY_ACTIVE",
                    "Game is already active."
                )
                GameStatus.FINISHED -> return@withTransaction EngineResult.Failure(
                    409,
                    "GAME_ALREADY_FINISHED",
                    "Finished games cannot be restarted. Create a new game instead."
                )
            }

            val now = clock()
            gameDao.updateStatus(game.gameId, GameStatus.ACTIVE.name, now)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = eventType.name,
                    targetType = "GAME",
                    targetId = game.gameId,
                    details = "${if (eventType == ServerEventType.GAME_STARTED) "Started" else "Resumed"} game ${game.gameCode} (${game.bingoFormat})."
                )
            )
            EngineResult.Success(
                GameTransitionOutcome(
                    game = game.copy(status = GameStatus.ACTIVE.name, updatedAt = now),
                    eventType = eventType
                )
            )
        }

    suspend fun pauseGame(actorType: ActorType = ActorType.ADMIN): EngineResult<GameTransitionOutcome> =
        database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No game found.")
            if (game.status != GameStatus.ACTIVE.name) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "GAME_NOT_ACTIVE",
                    "Only an active game can be paused."
                )
            }
            val now = clock()
            gameDao.updateStatus(game.gameId, GameStatus.PAUSED.name, now)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = ServerEventType.GAME_PAUSED.name,
                    targetType = "GAME",
                    targetId = game.gameId,
                    details = "Paused game ${game.gameCode}."
                )
            )
            EngineResult.Success(
                GameTransitionOutcome(
                    game = game.copy(status = GameStatus.PAUSED.name, updatedAt = now),
                    eventType = ServerEventType.GAME_PAUSED
                )
            )
        }

    suspend fun finishGame(actorType: ActorType = ActorType.ADMIN): EngineResult<GameTransitionOutcome> =
        database.withTransaction {
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No game found.")
            val now = clock()
            gameDao.updateStatus(game.gameId, GameStatus.FINISHED.name, now)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = ServerEventType.GAME_FINISHED.name,
                    targetType = "GAME",
                    targetId = game.gameId,
                    details = "Finished game ${game.gameCode}."
                )
            )
            EngineResult.Success(
                GameTransitionOutcome(
                    game = game.copy(status = GameStatus.FINISHED.name, updatedAt = now),
                    eventType = ServerEventType.GAME_FINISHED
                )
            )
        }

    /**
     * Calls the next random uncalled number or a specific valid [requestedNumber].
     * Enforces idempotency via [idempotencyKey] and rejects duplicate numbers or inactive games.
     */
    suspend fun callNumber(
        requestedNumber: Int? = null,
        calledBy: CallSource = CallSource.MANUAL,
        idempotencyKey: String? = null,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<NumberCallOutcome> = database.withTransaction {
        val game = gameDao.getCurrentGame()
            ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No active game exists.")
        val format = BingoFormat.fromStored(game.bingoFormat)
        val generator = BingoFormatEngine.generatorFor(format)

        val cleanKey = idempotencyKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanKey != null) {
            val replay = calledNumberDao.findByIdempotencyKey(game.gameId, cleanKey)
            if (replay != null) {
                val allCalls = calledNumberDao.getCallsForGame(game.gameId)
                return@withTransaction EngineResult.Success(
                    NumberCallOutcome(
                        game = game,
                        calledNumber = replay,
                        totalCalled = allCalls.size,
                        remainingCount = (format.maxNumber - allCalls.size).coerceAtLeast(0),
                        idempotentReplay = true
                    )
                )
            }
        }

        if (game.status != GameStatus.ACTIVE.name) {
            return@withTransaction EngineResult.Failure(
                409,
                "GAME_NOT_ACTIVE",
                "Start or resume the game before calling numbers (current status: ${game.status})."
            )
        }

        val existingCalls = calledNumberDao.getCallsForGame(game.gameId)
        val calledSet = existingCalls.mapTo(HashSet()) { it.number }

        val chosenNumber: Int = if (requestedNumber != null) {
            if (requestedNumber !in generator.validRange) {
                return@withTransaction EngineResult.Failure(
                    400,
                    "NUMBER_OUT_OF_RANGE",
                    "Number must be between ${generator.validRange.first} and ${generator.validRange.last} for ${format.label}."
                )
            }
            if (requestedNumber in calledSet) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "NUMBER_ALREADY_CALLED",
                    "Number ${generator.formatCallLabel(requestedNumber)} has already been called in this game."
                )
            }
            requestedNumber
        } else {
            BingoFormatEngine.drawRandomUncalledNumber(format, calledSet)
                ?: return@withTransaction EngineResult.Failure(
                    409,
                    "ALL_NUMBERS_CALLED",
                    "All ${format.maxNumber} numbers have already been called."
                )
        }

        val now = clock()
        val callOrder = calledNumberDao.getMaxCallOrder(game.gameId) + 1
        val label = generator.formatCallLabel(chosenNumber)
        val entity = CalledNumberEntity(
            callId = UUID.randomUUID().toString(),
            gameId = game.gameId,
            callOrder = callOrder,
            number = chosenNumber,
            callLabel = label,
            idempotencyKey = cleanKey,
            calledBy = calledBy.name,
            calledAt = now
        )
        calledNumberDao.insert(entity)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = actorType.name,
                action = "NUMBER_CALLED",
                targetType = "GAME",
                targetId = game.gameId,
                details = "Call #$callOrder: $label (${calledBy.name}).",
                clientIp = clientIp
            )
        )

        val totalCalled = existingCalls.size + 1
        val updatedCalledSet = calledSet + chosenNumber
        val activePatterns = ensureDefaultPatternsForGame(game)
        val allCards = cardDao.getCardsForGame(game.gameId)
        val playersById = playerDao.getPlayersForGame(game.gameId).associateBy { it.playerId }
        val existingWinners = winnerDao.getWinnersForGame(game.gameId)

        val detection = WinnerDetectionEngine.evaluateGame(
            cards = allCards,
            playersById = playersById,
            calledNumbers = updatedCalledSet,
            activePatterns = activePatterns,
            existingWinners = existingWinners
        )

        val newWinnerRecords = detection.newlyDetectedWinners.map { candidate ->
            WinnerRecordEntity(
                winnerId = UUID.randomUUID().toString(),
                gameId = game.gameId,
                playerId = candidate.playerId,
                playerDisplayName = candidate.playerDisplayName,
                cardId = candidate.cardId,
                cardNumber = candidate.cardNumber,
                patternId = candidate.patternId,
                patternName = candidate.patternName,
                winningNumber = chosenNumber,
                winningCallOrder = callOrder,
                matchedCellsJson = PatternMaskSerializer.encodeMatchedCells(candidate.matchedCells),
                status = WinnerStatus.DETECTED.name,
                detectedAt = now
            )
        }

        if (newWinnerRecords.isNotEmpty()) {
            winnerDao.insertAllIgnore(newWinnerRecords)
            newWinnerRecords.forEach { rec ->
                cardDao.updateCardStatus(rec.cardId, CardStatus.WINNER.name)
                auditLogDao.insert(
                    AuditLogEntity(
                        timestamp = now,
                        actorType = ActorType.SYSTEM.name,
                        action = "BINGO_DETECTED",
                        targetType = "WINNER",
                        targetId = rec.winnerId,
                        details = "Detected winner '${rec.playerDisplayName}' on Card #${rec.cardNumber} (${rec.patternName}) on call #$callOrder ($label)."
                    )
                )
            }
        }

        EngineResult.Success(
            NumberCallOutcome(
                game = game,
                calledNumber = entity,
                totalCalled = totalCalled,
                remainingCount = (format.maxNumber - totalCalled).coerceAtLeast(0),
                idempotentReplay = false,
                detectedWinners = newWinnerRecords,
                nearBingoAlerts = detection.nearBingoAlerts
            )
        )
    }

    // --- Phase 4: Winning Pattern Management & Audited Winner Overrides ---

    suspend fun setGamePatterns(
        patternIds: List<String>,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<List<WinningPatternEntity>> {
        val distinctIds = patternIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isEmpty()) {
            return EngineResult.Failure(400, "PATTERNS_REQUIRED", "Select at least one winning pattern for the game.")
        }

        return database.withTransaction {
            ensurePresetPatternsSeeded()
            val game = gameDao.getCurrentGame()
                ?: return@withTransaction EngineResult.Failure(404, "NO_ACTIVE_GAME", "No active game exists.")
            val selected = patternDao.getByIds(distinctIds)
            if (selected.size != distinctIds.size) {
                return@withTransaction EngineResult.Failure(404, "PATTERN_NOT_FOUND", "One or more selected patterns were not found.")
            }
            if (selected.any { it.bingoFormat != game.bingoFormat }) {
                return@withTransaction EngineResult.Failure(
                    400,
                    "PATTERN_FORMAT_MISMATCH",
                    "All assigned patterns must match the game's ${BingoFormat.fromStored(game.bingoFormat).label} format."
                )
            }

            val now = clock()
            val ordered = distinctIds.mapNotNull { id -> selected.firstOrNull { it.patternId == id } }
            gamePatternDao.clearForGame(game.gameId)
            gamePatternDao.insertAll(
                ordered.mapIndexed { idx, p ->
                    GamePatternEntity(
                        gameId = game.gameId,
                        patternId = p.patternId,
                        sortOrder = idx,
                        assignedAt = now
                    )
                }
            )
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "GAME_PATTERNS_UPDATED",
                    targetType = "GAME",
                    targetId = game.gameId,
                    details = "Assigned ${ordered.size} pattern(s) to game ${game.gameCode}: ${ordered.joinToString { it.name }}.",
                    clientIp = clientIp
                )
            )
            EngineResult.Success(ordered)
        }
    }

    suspend fun createCustom75Pattern(
        nameRaw: String,
        mask5x5: List<List<Int>>,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<WinningPatternEntity> {
        val cleanName = nameRaw.trim().replace(Regex("\\s+"), " ")
        if (cleanName.length !in 2..36) {
            return EngineResult.Failure(400, "INVALID_PATTERN_NAME", "Pattern name must be 2 to 36 characters.")
        }
        if (mask5x5.size != 5 || mask5x5.any { it.size != 5 }) {
            return EngineResult.Failure(400, "INVALID_PATTERN_MASK", "75-Ball custom pattern must be a 5x5 grid.")
        }
        val normalized = mask5x5.map { row -> row.map { if (it != 0) 1 else 0 } }
        val nonFreeSelected = normalized.flatMapIndexed { r, row ->
            row.mapIndexedNotNull { c, v -> if (v == 1 && !(r == 2 && c == 2)) 1 else null }
        }.size
        if (nonFreeSelected < 2) {
            return EngineResult.Failure(
                400,
                "PATTERN_TOO_SMALL",
                "Select at least 2 numbered squares on the 5x5 grid."
            )
        }

        return database.withTransaction {
            ensurePresetPatternsSeeded()
            if (patternDao.existsNameForFormat(BingoFormat.BALL_75.name, cleanName)) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "DUPLICATE_PATTERN_NAME",
                    "A 75-Ball pattern named '$cleanName' already exists."
                )
            }
            val now = clock()
            val entity = WinningPatternEntity(
                patternId = "custom_75_${UUID.randomUUID()}",
                name = cleanName,
                bingoFormat = BingoFormat.BALL_75.name,
                ruleType = PatternRuleType.CUSTOM_MASK.name,
                patternMask = PatternMaskSerializer.encode75Mask(normalized),
                isPreset = false,
                createdAt = now
            )
            patternDao.insert(entity)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "CUSTOM_PATTERN_CREATED",
                    targetType = "PATTERN",
                    targetId = entity.patternId,
                    details = "Created custom 75-Ball pattern '$cleanName' ($nonFreeSelected required cells).",
                    clientIp = clientIp
                )
            )
            EngineResult.Success(entity)
        }
    }

    suspend fun createCustom90Pattern(
        nameRaw: String,
        requiredRows: List<Int>,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<WinningPatternEntity> {
        val cleanName = nameRaw.trim().replace(Regex("\\s+"), " ")
        if (cleanName.length !in 2..36) {
            return EngineResult.Failure(400, "INVALID_PATTERN_NAME", "Pattern name must be 2 to 36 characters.")
        }
        val cleanRows = requiredRows.filter { it in 0..2 }.distinct().sorted()
        if (cleanRows.isEmpty()) {
            return EngineResult.Failure(400, "INVALID_PATTERN_ROWS", "Select at least one ticket row (Top, Middle, or Bottom).")
        }

        return database.withTransaction {
            ensurePresetPatternsSeeded()
            if (patternDao.existsNameForFormat(BingoFormat.BALL_90.name, cleanName)) {
                return@withTransaction EngineResult.Failure(
                    409,
                    "DUPLICATE_PATTERN_NAME",
                    "A 90-Ball pattern named '$cleanName' already exists."
                )
            }
            val now = clock()
            val entity = WinningPatternEntity(
                patternId = "custom_90_${UUID.randomUUID()}",
                name = cleanName,
                bingoFormat = BingoFormat.BALL_90.name,
                ruleType = PatternRuleType.CUSTOM_ROWS_90.name,
                patternMask = PatternMaskSerializer.encode90Rows(cleanRows),
                isPreset = false,
                createdAt = now
            )
            patternDao.insert(entity)
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = "CUSTOM_PATTERN_CREATED",
                    targetType = "PATTERN",
                    targetId = entity.patternId,
                    details = "Created custom 90-Ball pattern '$cleanName' (rows ${cleanRows.map { it + 1 }.joinToString()}).",
                    clientIp = clientIp
                )
            )
            EngineResult.Success(entity)
        }
    }

    suspend fun deleteCustomPattern(
        patternId: String,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<Unit> = database.withTransaction {
        val existing = patternDao.getById(patternId)
            ?: return@withTransaction EngineResult.Failure(404, "PATTERN_NOT_FOUND", "Pattern not found.")
        if (existing.isPreset) {
            return@withTransaction EngineResult.Failure(409, "PRESET_IMMUTABLE", "Built-in preset patterns cannot be deleted.")
        }
        patternDao.deleteCustomPattern(patternId)
        val now = clock()
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = actorType.name,
                action = "CUSTOM_PATTERN_DELETED",
                targetType = "PATTERN",
                targetId = patternId,
                details = "Deleted custom pattern '${existing.name}'.",
                clientIp = clientIp
            )
        )
        EngineResult.Success(Unit)
    }

    /**
     * Administrator winner confirmation / dispute / disqualification.
     * NEVER deletes or rewrites the original detection timestamp or BINGO_DETECTED audit entry.
     */
    suspend fun reviewWinner(
        winnerId: String,
        targetStatus: WinnerStatus,
        reasonRaw: String? = null,
        actorType: ActorType = ActorType.ADMIN,
        clientIp: String? = null
    ): EngineResult<WinnerReviewOutcome> {
        if (targetStatus == WinnerStatus.DETECTED) {
            return EngineResult.Failure(400, "INVALID_WINNER_STATUS", "Target review status must be CONFIRMED, DISPUTED, or DISQUALIFIED.")
        }
        val cleanReason = reasonRaw?.trim()?.takeIf { it.isNotEmpty() }
        if ((targetStatus == WinnerStatus.DISPUTED || targetStatus == WinnerStatus.DISQUALIFIED) &&
            (cleanReason == null || cleanReason.length !in 3..200)
        ) {
            return EngineResult.Failure(
                400,
                "OVERRIDE_REASON_REQUIRED",
                "A reason (3–200 characters) is required when disputing or disqualifying a winner."
            )
        }

        return database.withTransaction {
            val record = winnerDao.getById(winnerId)
                ?: return@withTransaction EngineResult.Failure(404, "WINNER_NOT_FOUND", "Winner record not found.")

            val now = clock()
            winnerDao.updateReviewStatus(
                winnerId = record.winnerId,
                status = targetStatus.name,
                reviewedAt = now,
                overrideReason = cleanReason
            )

            // Restore card to ACTIVE if disqualified and no other active win remains on this card
            if (targetStatus == WinnerStatus.DISQUALIFIED) {
                val remainingWins = winnerDao.countActiveWinsForCard(record.gameId, record.cardId)
                if (remainingWins == 0) {
                    cardDao.updateCardStatus(record.cardId, CardStatus.ACTIVE.name)
                }
            } else if (targetStatus == WinnerStatus.CONFIRMED) {
                cardDao.updateCardStatus(record.cardId, CardStatus.WINNER.name)
            }

            val auditAction = when (targetStatus) {
                WinnerStatus.CONFIRMED -> "WINNER_CONFIRMED"
                WinnerStatus.DISPUTED -> "WINNER_DISPUTED"
                WinnerStatus.DISQUALIFIED -> "WINNER_DISQUALIFIED"
                WinnerStatus.DETECTED -> "BINGO_DETECTED"
            }
            val reasonNote = if (cleanReason != null) " Reason: $cleanReason" else ""
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = actorType.name,
                    action = auditAction,
                    targetType = "WINNER",
                    targetId = record.winnerId,
                    details = "$auditAction for '${record.playerDisplayName}' Card #${record.cardNumber} (${record.patternName}).$reasonNote",
                    clientIp = clientIp
                )
            )

            val updated = record.copy(
                status = targetStatus.name,
                reviewedAt = now,
                overrideReason = cleanReason
            )
            val wsEvent = if (targetStatus == WinnerStatus.CONFIRMED) {
                ServerEventType.WINNER_DECLARED
            } else {
                ServerEventType.WINNER_DISPUTED
            }
            EngineResult.Success(WinnerReviewOutcome(winner = updated, eventType = wsEvent))
        }
    }

    private suspend fun generateUniqueGameCode(): String {
        repeat(10) {
            val candidate = TokenGenerator.generateGameCode()
            if (gameDao.getByCode(candidate) == null) return candidate
        }
        return UUID.randomUUID().toString().take(6).uppercase()
    }
}
