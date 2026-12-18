package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.BingoServerDatabase
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.ServerSettingsEntity
import com.example.data.local.entity.SessionEntity
import com.example.domain.model.ActorType
import com.example.domain.model.BingoFormat
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.GameStatus
import com.example.domain.model.SessionRole
import com.example.security.InputValidator
import com.example.security.PinHasher
import com.example.security.TokenGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import java.util.UUID

sealed interface JoinResult {
    data class Success(
        val player: PlayerEntity,
        val game: GameEntity,
        val sessionId: String,
        val rawSessionToken: String,
        val expiresAt: Long,
        val reconnected: Boolean
    ) : JoinResult

    data class Failure(val code: Int, val errorCode: String, val message: String) : JoinResult
}

sealed interface AdminAuthResult {
    data class Success(
        val sessionId: String,
        val rawSessionToken: String,
        val expiresAt: Long
    ) : AdminAuthResult

    data class Failure(val code: Int, val errorCode: String, val message: String) : AdminAuthResult
}

data class AuthenticatedSession(
    val session: SessionEntity,
    val player: PlayerEntity?
)

/**
 * Single authoritative repository over Room/SQLite for Phase 1 Server Foundation.
 * Uses Room transactions for all multi-table mutations so persisted state and audit logs stay consistent.
 */
class BingoServerRepository(
    private val database: BingoServerDatabase,
    private val clock: () -> Long = System::currentTimeMillis
) {
    internal val roomDatabase: BingoServerDatabase
        get() = database

    private val settingsDao = database.serverSettingsDao()
    private val gameDao = database.gameDao()
    private val playerDao = database.playerDao()
    private val sessionDao = database.sessionDao()
    private val auditLogDao = database.auditLogDao()

    val settingsFlow: Flow<ServerSettingsEntity?> = settingsDao.observeSettings()
    val currentGameFlow: Flow<GameEntity?> = gameDao.observeCurrentGame()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val currentGamePlayersFlow: Flow<List<PlayerEntity>> =
        currentGameFlow.flatMapLatest { game ->
            if (game == null) flowOf(emptyList()) else playerDao.observePlayersForGame(game.gameId)
        }

    fun observeActiveSessions(): Flow<List<SessionEntity>> =
        sessionDao.observeActiveSessions(clock())

    fun observeAuditLogs(actorFilter: ActorType? = null, limit: Int = 200): Flow<List<AuditLogEntity>> =
        if (actorFilter == null) {
            auditLogDao.observeRecentLogs(limit)
        } else {
            auditLogDao.observeLogsByActor(actorFilter.name, limit)
        }

    suspend fun getOrCreateSettings(): ServerSettingsEntity {
        val existing = settingsDao.getSettings()
        if (existing != null) return existing
        val now = clock()
        val defaults = ServerSettingsEntity(createdAt = now, updatedAt = now)
        settingsDao.upsert(defaults)
        return defaults
    }

    suspend fun ensureActiveLobbyGame(): GameEntity = database.withTransaction {
        ensureActiveLobbyGameLocked()
    }

    private suspend fun ensureActiveLobbyGameLocked(): GameEntity {
        val existing = gameDao.getCurrentGame()
        if (existing != null) return existing

        val settings = getOrCreateSettings()
        val now = clock()
        val game = GameEntity(
            gameId = UUID.randomUUID().toString(),
            gameCode = generateUniqueGameCode(),
            title = "${settings.serverName} Lobby",
            bingoFormat = settings.defaultBingoFormat,
            maxCardsPerPlayer = settings.defaultMaxCardsPerPlayer,
            status = GameStatus.WAITING.name,
            createdAt = now,
            updatedAt = now
        )
        gameDao.insert(game)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.SYSTEM.name,
                action = "LOBBY_CREATED",
                targetType = "GAME",
                targetId = game.gameId,
                details = "Created waiting lobby ${game.gameCode} (${game.bingoFormat}, max ${game.maxCardsPerPlayer} cards/player)"
            )
        )
        return game
    }

    suspend fun createNewLobbyGame(
        actorType: ActorType = ActorType.ADMIN,
        rotateCode: Boolean = false
    ): GameEntity = database.withTransaction {
        val settings = getOrCreateSettings()
        val now = clock()
        val previous = gameDao.getCurrentGame() ?: gameDao.getLatestGame()
        val targetCode = resolveRoomCodeAndArchivePrevious(
            database = database,
            previous = previous,
            rotateCode = rotateCode,
            now = now,
            generateUnique = ::generateUniqueGameCode
        )
        val newGame = GameEntity(
            gameId = UUID.randomUUID().toString(),
            gameCode = targetCode,
            title = "${settings.serverName} Lobby",
            bingoFormat = settings.defaultBingoFormat,
            maxCardsPerPlayer = settings.defaultMaxCardsPerPlayer,
            status = GameStatus.WAITING.name,
            createdAt = now,
            updatedAt = now
        )
        gameDao.insert(newGame)
        val carriedCount = if (!rotateCode && previous != null) {
            carryActivePlayersToNewGame(
                database = database,
                previousGameId = previous.gameId,
                newGameId = newGame.gameId,
                now = now
            )
        } else {
            0
        }
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = actorType.name,
                action = if (rotateCode) "LOBBY_CODE_ROTATED" else "LOBBY_ROTATED",
                targetType = "GAME",
                targetId = newGame.gameId,
                details = if (rotateCode) {
                    "Generated new room code ${newGame.gameCode} (${newGame.bingoFormat})."
                } else {
                    "Opened new lobby ${newGame.gameCode} (${newGame.bingoFormat}), carried $carriedCount active player(s)."
                }
            )
        )
        newGame
    }

    suspend fun configureInitialAdminPin(pin: String): Result<Unit> {
        if (!InputValidator.isValidPin(pin)) {
            return Result.failure(IllegalArgumentException("PIN must be 4 to 8 numeric digits."))
        }
        return database.withTransaction {
            val current = getOrCreateSettings()
            if (current.isAdminPinConfigured) {
                return@withTransaction Result.failure(IllegalStateException("Admin PIN is already configured."))
            }
            val hashed = PinHasher.hashPin(pin)
            val now = clock()
            settingsDao.upsert(
                current.copy(
                    adminPinHash = hashed.hashBase64,
                    adminPinSalt = hashed.saltBase64,
                    updatedAt = now
                )
            )
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.ADMIN.name,
                    action = "ADMIN_PIN_CONFIGURED",
                    targetType = "SETTINGS",
                    targetId = ServerSettingsEntity.SINGLETON_ID.toString(),
                    details = "Initial administrator PIN configured using salted PBKDF2."
                )
            )
            Result.success(Unit)
        }
    }

    suspend fun updateAdminPin(currentPin: String, newPin: String): Result<Unit> {
        if (!InputValidator.isValidPin(newPin)) {
            return Result.failure(IllegalArgumentException("New PIN must be 4 to 8 numeric digits."))
        }
        return database.withTransaction {
            val current = getOrCreateSettings()
            if (current.isAdminPinConfigured &&
                !PinHasher.verifyPin(currentPin, current.adminPinHash, current.adminPinSalt)
            ) {
                auditLogDao.insert(
                    AuditLogEntity(
                        timestamp = clock(),
                        actorType = ActorType.ADMIN.name,
                        action = "ADMIN_PIN_CHANGE_FAILED",
                        targetType = "SETTINGS",
                        details = "Administrator PIN change rejected: current PIN mismatch."
                    )
                )
                return@withTransaction Result.failure(IllegalArgumentException("Current PIN is incorrect."))
            }
            val hashed = PinHasher.hashPin(newPin)
            val now = clock()
            settingsDao.upsert(
                current.copy(
                    adminPinHash = hashed.hashBase64,
                    adminPinSalt = hashed.saltBase64,
                    updatedAt = now
                )
            )
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.ADMIN.name,
                    action = "ADMIN_PIN_UPDATED",
                    targetType = "SETTINGS",
                    details = "Administrator PIN rotated."
                )
            )
            Result.success(Unit)
        }
    }

    suspend fun updateServerSettings(
        serverName: String,
        port: Int,
        defaultBingoFormat: BingoFormat,
        defaultMaxCardsPerPlayer: Int,
        tokenExpiryMinutes: Int
    ): Result<ServerSettingsEntity> {
        val cleanName = InputValidator.sanitizeServerName(serverName)
            ?: return Result.failure(IllegalArgumentException("Server name must be 2 to 40 characters."))
        if (!InputValidator.isValidPort(port)) {
            return Result.failure(IllegalArgumentException("Port must be between 1024 and 65535."))
        }
        if (!InputValidator.isValidMaxCards(defaultMaxCardsPerPlayer)) {
            return Result.failure(IllegalArgumentException("Max cards per player must be 1 to 20."))
        }
        if (!InputValidator.isValidTokenExpiryMinutes(tokenExpiryMinutes)) {
            return Result.failure(IllegalArgumentException("Token expiry must be 15 to 10080 minutes."))
        }

        val updated = database.withTransaction {
            val current = getOrCreateSettings()
            val now = clock()
            val next = current.copy(
                serverName = cleanName,
                port = port,
                defaultBingoFormat = defaultBingoFormat.name,
                defaultMaxCardsPerPlayer = defaultMaxCardsPerPlayer,
                tokenExpiryMinutes = tokenExpiryMinutes,
                updatedAt = now
            )
            settingsDao.upsert(next)
            val activeGame = gameDao.getCurrentGame()
            if (activeGame != null && activeGame.status == GameStatus.WAITING.name) {
                gameDao.update(
                    activeGame.copy(
                        title = "$cleanName Lobby",
                        bingoFormat = defaultBingoFormat.name,
                        maxCardsPerPlayer = defaultMaxCardsPerPlayer,
                        updatedAt = now
                    )
                )
            }
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.ADMIN.name,
                    action = "SETTINGS_UPDATED",
                    targetType = "SETTINGS",
                    details = "Server='$cleanName', port=$port, format=${defaultBingoFormat.label}, maxCards=$defaultMaxCardsPerPlayer, expiry=${tokenExpiryMinutes}m"
                )
            )
            next
        }
        return Result.success(updated)
    }

    suspend fun setServerDesiredRunning(running: Boolean) {
        val now = clock()
        getOrCreateSettings()
        settingsDao.updateDesiredRunning(running, now)
    }

    /**
     * Called on server startup/recovery: ensures an active lobby exists and resets stale
     * CONNECTED flags left behind by a prior process kill, preserving registered players and valid tokens.
     */
    suspend fun prepareServerStartup(recovered: Boolean, port: Int): GameEntity = database.withTransaction {
        val now = clock()
        val resetCount = playerDao.resetAllConnectedPlayers(now)
        val game = ensureActiveLobbyGameLocked()
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.SYSTEM.name,
                action = if (recovered) "SERVER_RECOVERED" else "SERVER_STARTED",
                targetType = "SERVER",
                targetId = game.gameId,
                details = buildString {
                    append(if (recovered) "Recovered server on port $port" else "Started server on port $port")
                    append(" (lobby ${game.gameCode})")
                    if (resetCount > 0) append("; reset $resetCount stale connection(s) for safe reconnection")
                }
            )
        )
        game
    }

    suspend fun recordServerStopped(reason: String) = database.withTransaction {
        val now = clock()
        playerDao.resetAllConnectedPlayers(now)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.SYSTEM.name,
                action = "SERVER_STOPPED",
                targetType = "SERVER",
                details = reason
            )
        )
    }

    suspend fun authenticateAdminPin(pin: String, clientIp: String?): AdminAuthResult {
        val settings = getOrCreateSettings()
        val now = clock()
        if (!settings.isAdminPinConfigured) {
            return AdminAuthResult.Failure(
                code = 503,
                errorCode = "ADMIN_PIN_NOT_CONFIGURED",
                message = "Administrator PIN has not been set on the host device yet."
            )
        }
        if (!PinHasher.verifyPin(pin, settings.adminPinHash, settings.adminPinSalt)) {
            recordAudit(
                actorType = ActorType.ADMIN,
                action = "ADMIN_AUTH_FAILED",
                targetType = "AUTH",
                details = "Invalid administrator PIN attempt.",
                clientIp = clientIp
            )
            return AdminAuthResult.Failure(
                code = 401,
                errorCode = "INVALID_CREDENTIALS",
                message = "Invalid administrator PIN."
            )
        }

        val rawToken = TokenGenerator.generateOpaqueToken()
        val tokenHash = TokenGenerator.sha256Hex(rawToken)
        val sessionId = UUID.randomUUID().toString()
        val expiresAt = now + settings.tokenExpiryMinutes * 60_000L
        val activeGame = ensureActiveLobbyGame()

        database.withTransaction {
            sessionDao.insert(
                SessionEntity(
                    sessionId = sessionId,
                    tokenHash = tokenHash,
                    role = SessionRole.ADMIN.name,
                    playerId = null,
                    gameId = activeGame.gameId,
                    issuedAt = now,
                    expiresAt = expiresAt,
                    revokedAt = null,
                    lastActiveAt = now,
                    clientIp = clientIp
                )
            )
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.ADMIN.name,
                    actorId = sessionId,
                    action = "ADMIN_AUTH_SUCCESS",
                    targetType = "SESSION",
                    targetId = sessionId,
                    details = "Admin session issued (expires in ${settings.tokenExpiryMinutes}m).",
                    clientIp = clientIp
                )
            )
        }
        return AdminAuthResult.Success(
            sessionId = sessionId,
            rawSessionToken = rawToken,
            expiresAt = expiresAt
        )
    }

    /**
     * Registers a new player or restores an existing player's session when a valid reconnectToken is supplied.
     */
    suspend fun joinOrReconnectPlayer(
        displayNameRaw: String?,
        gameCodeRaw: String?,
        reconnectToken: String?,
        clientIp: String?
    ): JoinResult = database.withTransaction {
        val now = clock()
        val settings = getOrCreateSettings()
        val game = ensureActiveLobbyGame()

        // 1. Reconnection path using existing non-revoked bearer token
        if (!reconnectToken.isNullOrBlank()) {
            val tokenHash = TokenGenerator.sha256Hex(reconnectToken.trim())
            val session = sessionDao.findByTokenHash(tokenHash)
            if (session != null &&
                session.role == SessionRole.PLAYER.name &&
                session.isActive(now) &&
                session.gameId == game.gameId &&
                session.playerId != null
            ) {
                val player = playerDao.getById(session.playerId)
                if (player != null && !player.isRevoked) {
                    sessionDao.touch(session.sessionId, now)
                    playerDao.updateConnectionStatus(player.playerId, ConnectionStatus.CONNECTED.name, now)
                    auditLogDao.insert(
                        AuditLogEntity(
                            timestamp = now,
                            actorType = ActorType.PLAYER.name,
                            actorId = player.playerId,
                            action = "PLAYER_RECONNECTED",
                            targetType = "PLAYER",
                            targetId = player.playerId,
                            details = "Player '${player.displayName}' restored session.",
                            clientIp = clientIp
                        )
                    )
                    return@withTransaction JoinResult.Success(
                        player = player.copy(connectionStatus = ConnectionStatus.CONNECTED.name, lastSeenAt = now),
                        game = game,
                        sessionId = session.sessionId,
                        rawSessionToken = reconnectToken.trim(),
                        expiresAt = session.expiresAt,
                        reconnected = true
                    )
                }
            }
            return@withTransaction JoinResult.Failure(
                code = 401,
                errorCode = "SESSION_INVALID",
                message = "Previous session expired or was revoked. Please join again."
            )
        }

        // 2. Validate lobby code if supplied
        if (!gameCodeRaw.isNullOrBlank()) {
            val cleanCode = InputValidator.sanitizeGameCode(gameCodeRaw)
            if (cleanCode == null || cleanCode != game.gameCode) {
                return@withTransaction JoinResult.Failure(
                    code = 400,
                    errorCode = "INVALID_GAME_CODE",
                    message = "Lobby code does not match the active game."
                )
            }
        }

        // 3. Validate player display name
        val cleanName = InputValidator.sanitizeDisplayName(displayNameRaw)
            ?: return@withTransaction JoinResult.Failure(
                code = 400,
                errorCode = "INVALID_DISPLAY_NAME",
                message = "Display name must be 2–32 letters, numbers, spaces, or basic punctuation."
            )
        val normalized = InputValidator.normalizeNameKey(cleanName)
        val existingPlayer = playerDao.findByNormalizedName(game.gameId, normalized)
        if (existingPlayer != null) {
            return@withTransaction JoinResult.Failure(
                code = 409,
                errorCode = "NAME_ALREADY_TAKEN",
                message = "A player named '$cleanName' is already registered in this lobby."
            )
        }

        // 4. Persist PlayerEntity + hashed SessionEntity + AuditLogEntity atomically
        val playerId = UUID.randomUUID().toString()
        val player = PlayerEntity(
            playerId = playerId,
            gameId = game.gameId,
            displayName = cleanName,
            normalizedName = normalized,
            connectionStatus = ConnectionStatus.CONNECTED.name,
            joinedAt = now,
            lastSeenAt = now,
            isRevoked = false
        )
        val rawToken = TokenGenerator.generateOpaqueToken()
        val tokenHash = TokenGenerator.sha256Hex(rawToken)
        val sessionId = UUID.randomUUID().toString()
        val expiresAt = now + settings.tokenExpiryMinutes * 60_000L

        playerDao.insert(player)
        sessionDao.insert(
            SessionEntity(
                sessionId = sessionId,
                tokenHash = tokenHash,
                role = SessionRole.PLAYER.name,
                playerId = playerId,
                gameId = game.gameId,
                issuedAt = now,
                expiresAt = expiresAt,
                revokedAt = null,
                lastActiveAt = now,
                clientIp = clientIp
            )
        )
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.PLAYER.name,
                actorId = playerId,
                action = "PLAYER_JOINED",
                targetType = "PLAYER",
                targetId = playerId,
                details = "Player '$cleanName' registered in lobby ${game.gameCode}.",
                clientIp = clientIp
            )
        )

        JoinResult.Success(
            player = player,
            game = game,
            sessionId = sessionId,
            rawSessionToken = rawToken,
            expiresAt = expiresAt,
            reconnected = false
        )
    }

    suspend fun authenticateToken(
        rawToken: String?,
        requiredRole: SessionRole? = null
    ): AuthenticatedSession? {
        if (rawToken.isNullOrBlank()) return null
        val now = clock()
        val tokenHash = TokenGenerator.sha256Hex(rawToken.trim())
        val session = sessionDao.findByTokenHash(tokenHash) ?: return null
        if (!session.isActive(now)) return null
        if (requiredRole != null && session.role != requiredRole.name) return null

        val player = session.playerId?.let { playerDao.getById(it) }
        if (session.role == SessionRole.PLAYER.name && (player == null || player.isRevoked)) {
            return null
        }

        sessionDao.touch(session.sessionId, now)
        return AuthenticatedSession(session = session, player = player)
    }

    suspend fun markPlayerConnection(
        playerId: String,
        status: ConnectionStatus,
        clientIp: String? = null
    ): PlayerEntity? = database.withTransaction {
        val player = playerDao.getById(playerId) ?: return@withTransaction null
        val now = clock()
        playerDao.updateConnectionStatus(playerId, status.name, now)
        if (status == ConnectionStatus.DISCONNECTED) {
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.PLAYER.name,
                    actorId = playerId,
                    action = "PLAYER_DISCONNECTED",
                    targetType = "PLAYER",
                    targetId = playerId,
                    details = "Player '${player.displayName}' disconnected.",
                    clientIp = clientIp
                )
            )
        }
        player.copy(connectionStatus = status.name, lastSeenAt = now)
    }

    suspend fun revokePlayerSession(
        playerId: String,
        reason: String = "Revoked by host administrator",
        clientIp: String? = null
    ): Boolean = database.withTransaction {
        val player = playerDao.getById(playerId) ?: return@withTransaction false
        val now = clock()
        val revokedCount = sessionDao.revokeAllForPlayer(playerId, now)
        playerDao.markRevoked(playerId, now)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.ADMIN.name,
                action = "SESSION_REVOKED",
                targetType = "PLAYER",
                targetId = playerId,
                details = "Revoked $revokedCount session(s) for '${player.displayName}': $reason",
                clientIp = clientIp
            )
        )
        true
    }

    suspend fun revokeSessionById(sessionId: String, clientIp: String? = null): SessionEntity? =
        database.withTransaction {
            val session = sessionDao.findById(sessionId) ?: return@withTransaction null
            val now = clock()
            sessionDao.revokeById(sessionId, now)
            session.playerId?.let { playerDao.markRevoked(it, now) }
            auditLogDao.insert(
                AuditLogEntity(
                    timestamp = now,
                    actorType = ActorType.ADMIN.name,
                    action = "SESSION_REVOKED",
                    targetType = "SESSION",
                    targetId = sessionId,
                    details = "Revoked ${session.role} session $sessionId.",
                    clientIp = clientIp
                )
            )
            session.copy(revokedAt = now)
        }

    suspend fun revokeAllActiveSessions(): Int = database.withTransaction {
        val now = clock()
        val count = sessionDao.revokeAllActive(now)
        playerDao.resetAllConnectedPlayers(now)
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.ADMIN.name,
                action = "ALL_SESSIONS_REVOKED",
                targetType = "SESSION",
                details = "Revoked $count active session(s) across the server."
            )
        )
        count
    }

    suspend fun recordAudit(
        actorType: ActorType,
        action: String,
        targetType: String? = null,
        targetId: String? = null,
        details: String,
        actorId: String? = null,
        clientIp: String? = null
    ) {
        auditLogDao.insert(
            AuditLogEntity(
                timestamp = clock(),
                actorType = actorType.name,
                actorId = actorId,
                action = action,
                targetType = targetType,
                targetId = targetId,
                details = details,
                clientIp = clientIp
            )
        )
    }

    suspend fun findSessionById(sessionId: String): SessionEntity? =
        sessionDao.findById(sessionId)

    suspend fun getPlayersForCurrentGame(): List<PlayerEntity> {
        val game = ensureActiveLobbyGame()
        return playerDao.getPlayersForGame(game.gameId)
    }

    suspend fun countRegisteredPlayers(gameId: String): Int =
        playerDao.countRegisteredPlayers(gameId)

    suspend fun countConnectedPlayers(gameId: String): Int =
        playerDao.countConnectedPlayers(gameId)

    private suspend fun generateUniqueGameCode(): String {
        repeat(10) {
            val candidate = TokenGenerator.generateGameCode()
            if (gameDao.getByCode(candidate) == null) return candidate
        }
        return UUID.randomUUID().toString().take(6).uppercase()
    }
}

internal suspend fun resolveRoomCodeAndArchivePrevious(
    database: BingoServerDatabase,
    previous: GameEntity?,
    rotateCode: Boolean,
    now: Long,
    generateUnique: suspend () -> String
): String {
    if (previous == null) return generateUnique()
    val gameDao = database.gameDao()
    val sessionDao = database.sessionDao()

    if (rotateCode) {
        gameDao.updateStatus(previous.gameId, GameStatus.FINISHED.name, now)
        sessionDao.revokePlayerSessionsForGame(previous.gameId, now)
        return generateUnique()
    }

    val baseCode = previous.gameCode.substringBefore("-").ifBlank { previous.gameCode }
    val reusableCode = if (previous.gameCode == baseCode || gameDao.getByCode(baseCode) == null) {
        baseCode
    } else {
        generateUnique()
    }

    if (previous.gameCode == reusableCode) {
        var roundIdx = 1
        var archivedCode = "$reusableCode-R$roundIdx"
        while (gameDao.getByCode(archivedCode) != null) {
            roundIdx++
            archivedCode = "$reusableCode-R$roundIdx"
        }
        gameDao.updateCodeAndStatus(previous.gameId, archivedCode, GameStatus.FINISHED.name, now)
    } else {
        gameDao.updateStatus(previous.gameId, GameStatus.FINISHED.name, now)
    }

    return reusableCode
}

internal suspend fun carryActivePlayersToNewGame(
    database: BingoServerDatabase,
    previousGameId: String,
    newGameId: String,
    now: Long
): Int {
    val playerDao = database.playerDao()
    val sessionDao = database.sessionDao()
    val activeSessions = sessionDao.getActivePlayerSessionsForGame(previousGameId, now)
    if (activeSessions.isEmpty()) return 0

    var carried = 0
    val sessionsByPlayer = activeSessions.groupBy { it.playerId }
    for ((oldPlayerId, sessions) in sessionsByPlayer) {
        if (oldPlayerId == null) continue
        val oldPlayer = playerDao.getById(oldPlayerId) ?: continue
        if (oldPlayer.isRevoked) continue

        val newPlayerId = UUID.randomUUID().toString()
        playerDao.insert(
            PlayerEntity(
                playerId = newPlayerId,
                gameId = newGameId,
                displayName = oldPlayer.displayName,
                normalizedName = oldPlayer.normalizedName,
                connectionStatus = oldPlayer.connectionStatus,
                joinedAt = oldPlayer.joinedAt,
                lastSeenAt = now,
                isRevoked = false
            )
        )
        for (session in sessions) {
            sessionDao.migrateSessionToPlayerAndGame(
                sessionId = session.sessionId,
                newPlayerId = newPlayerId,
                newGameId = newGameId
            )
        }
        carried++
    }
    return carried
}
