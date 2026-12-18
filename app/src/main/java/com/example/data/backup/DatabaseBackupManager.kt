package com.example.data.backup

import androidx.room.withTransaction
import com.example.data.local.BingoServerDatabase
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.DisplayLayoutEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.GamePatternEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.ServerSettingsEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity
import com.example.domain.model.ActorType
import com.example.domain.model.BingoFormat
import com.example.domain.model.ConnectionStatus
import com.example.engine.PatternPresets
import com.example.security.TokenGenerator
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
data class BackupSettingsDto(
    val serverName: String,
    val port: Int,
    val defaultBingoFormat: String,
    val defaultMaxCardsPerPlayer: Int,
    val tokenExpiryMinutes: Int,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class BackupGameDto(
    val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val maxCardsPerPlayer: Int,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class BackupPlayerDto(
    val playerId: String,
    val gameId: String,
    val displayName: String,
    val normalizedName: String,
    val joinedAt: Long,
    val lastSeenAt: Long,
    val isRevoked: Boolean = false
)

@Serializable
data class BackupCardDto(
    val cardId: String,
    val gameId: String,
    val playerId: String,
    val cardNumber: Int,
    val bingoFormat: String,
    val cardNumbers: String,
    val cardFingerprint: String,
    val assignedAt: Long,
    val cardStatus: String
)

@Serializable
data class BackupCallDto(
    val callId: String,
    val gameId: String,
    val callOrder: Int,
    val number: Int,
    val callLabel: String,
    val idempotencyKey: String? = null,
    val calledBy: String,
    val calledAt: Long
)

@Serializable
data class BackupPatternDto(
    val patternId: String,
    val name: String,
    val bingoFormat: String,
    val ruleType: String,
    val patternMask: String,
    val createdAt: Long
)

@Serializable
data class BackupGamePatternDto(
    val gameId: String,
    val patternId: String,
    val sortOrder: Int,
    val assignedAt: Long
)

@Serializable
data class BackupWinnerDto(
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
    val matchedCellsJson: String,
    val status: String,
    val detectedAt: Long,
    val reviewedAt: Long? = null,
    val overrideReason: String? = null
)

@Serializable
data class BackupAuditLogDto(
    val timestamp: Long,
    val actorType: String,
    val actorId: String? = null,
    val action: String,
    val targetType: String? = null,
    val targetId: String? = null,
    val details: String,
    val clientIp: String? = null
)

@Serializable
data class BackupDisplayLayoutDto(
    val layoutId: String,
    val layoutName: String,
    val templateKey: String,
    val layoutType: String,
    val configJson: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class BingoBackupPayload(
    val settings: BackupSettingsDto? = null,
    val games: List<BackupGameDto> = emptyList(),
    val players: List<BackupPlayerDto> = emptyList(),
    val cards: List<BackupCardDto> = emptyList(),
    val calls: List<BackupCallDto> = emptyList(),
    val customPatterns: List<BackupPatternDto> = emptyList(),
    val gamePatterns: List<BackupGamePatternDto> = emptyList(),
    val winners: List<BackupWinnerDto> = emptyList(),
    val auditLogs: List<BackupAuditLogDto> = emptyList(),
    val displayLayouts: List<BackupDisplayLayoutDto> = emptyList()
)

@Serializable
data class BingoBackupArchive(
    val formatVersion: Int = DatabaseBackupManager.CURRENT_FORMAT_VERSION,
    val schemaVersion: Int = DatabaseBackupManager.CURRENT_SCHEMA_VERSION,
    val exportedAt: Long,
    val sha256Checksum: String,
    val payload: BingoBackupPayload
)

data class BackupPreviewSummary(
    val exportedAt: Long,
    val schemaVersion: Int,
    val gameCount: Int,
    val playerCount: Int,
    val cardCount: Int,
    val callCount: Int,
    val customPatternCount: Int,
    val winnerCount: Int,
    val auditLogCount: Int
)

sealed interface BackupValidationResult {
    data class Valid(
        val archive: BingoBackupArchive,
        val summary: BackupPreviewSummary
    ) : BackupValidationResult

    data class Invalid(val reason: String) : BackupValidationResult
}

sealed interface RestoreResult {
    data class Success(val summary: BackupPreviewSummary) : RestoreResult
    data class Failure(val reason: String) : RestoreResult
}

data class DatabaseSummary(
    val schemaVersion: Int = DatabaseBackupManager.CURRENT_SCHEMA_VERSION,
    val gameCount: Int = 0,
    val playerCount: Int = 0,
    val cardCount: Int = 0,
    val callCount: Int = 0,
    val customPatternCount: Int = 0,
    val winnerCount: Int = 0,
    val auditLogCount: Int = 0
)

data class GameHistoryWinnerSummary(
    val winnerId: String,
    val playerDisplayName: String,
    val cardNumber: Int,
    val patternName: String,
    val status: String,
    val winningNumber: Int,
    val detectedAt: Long
)

data class GameHistoryRecord(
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
    val winners: List<GameHistoryWinnerSummary>
)

/**
 * Local database backup, integrity verification, atomic restore, and game history manager.
 *
 * Security guarantees:
 * - Never exports adminPinHash, adminPinSalt, or sessions (bearer token hashes).
 * - Preserves the host's currently configured Admin PIN across restores.
 * - Verifies SHA-256 checksum using constant-time comparison and full referential integrity
 *   before starting any Room transaction.
 * - Forces all restored players to DISCONNECTED and revokes all active sessions.
 */
class DatabaseBackupManager(
    private val database: BingoServerDatabase
) {
    private val canonicalJson = Json {
        encodeDefaults = true
        prettyPrint = false
        ignoreUnknownKeys = false
    }

    private val archiveOutputJson = Json {
        encodeDefaults = true
        prettyPrint = true
        ignoreUnknownKeys = false
    }

    suspend fun getDatabaseSummary(): DatabaseSummary {
        val games = database.gameDao().getAllGames()
        val players = database.playerDao().getAllPlayers()
        val cards = database.bingoCardDao().getAllCards()
        val calls = database.calledNumberDao().getAllCalls()
        val customPatterns = database.winningPatternDao().getAllPatterns().count { !it.isPreset }
        val winners = database.winnerRecordDao().getAllWinners()
        val auditCount = database.auditLogDao().countAll()
        return DatabaseSummary(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            gameCount = games.size,
            playerCount = players.size,
            cardCount = cards.size,
            callCount = calls.size,
            customPatternCount = customPatterns,
            winnerCount = winners.size,
            auditLogCount = auditCount
        )
    }

    suspend fun getGameHistory(): List<GameHistoryRecord> {
        val games = database.gameDao().getAllGames().sortedByDescending { it.createdAt }
        val playersByGame = database.playerDao().getAllPlayers().groupBy { it.gameId }
        val cardsByGame = database.bingoCardDao().getAllCards().groupBy { it.gameId }
        val callsByGame = database.calledNumberDao().getAllCalls().groupBy { it.gameId }
        val winnersByGame = database.winnerRecordDao().getAllWinners().groupBy { it.gameId }

        return games.map { game ->
            val gameWinners = winnersByGame[game.gameId].orEmpty()
                .sortedByDescending { it.detectedAt }
                .map { w ->
                    GameHistoryWinnerSummary(
                        winnerId = w.winnerId,
                        playerDisplayName = w.playerDisplayName,
                        cardNumber = w.cardNumber,
                        patternName = w.patternName,
                        status = w.status,
                        winningNumber = w.winningNumber,
                        detectedAt = w.detectedAt
                    )
                }
            GameHistoryRecord(
                gameId = game.gameId,
                gameCode = game.gameCode,
                title = game.title,
                bingoFormat = game.bingoFormat,
                status = game.status,
                maxCardsPerPlayer = game.maxCardsPerPlayer,
                playerCount = playersByGame[game.gameId]?.count { !it.isRevoked } ?: 0,
                cardCount = cardsByGame[game.gameId]?.size ?: 0,
                calledCount = callsByGame[game.gameId]?.size ?: 0,
                createdAt = game.createdAt,
                updatedAt = game.updatedAt,
                winners = gameWinners
            )
        }
    }

    suspend fun exportBackupJson(actorId: String = "host_admin"): String {
        val now = System.currentTimeMillis()
        val payload = database.withTransaction {
            val settings = database.serverSettingsDao().getSettings()
            val games = database.gameDao().getAllGames()
            val players = database.playerDao().getAllPlayers()
            val cards = database.bingoCardDao().getAllCards()
            val calls = database.calledNumberDao().getAllCalls()
            val customPatterns = database.winningPatternDao().getAllPatterns().filter { !it.isPreset }
            val gamePatterns = database.gamePatternDao().getAllLinks()
            val winners = database.winnerRecordDao().getAllWinners()
            val auditLogs = database.auditLogDao().getAllLogs()
            val customDisplayLayouts = database.displayDao().getAllLayouts().filter { !it.isBuiltIn }

            BingoBackupPayload(
                settings = settings?.let {
                    BackupSettingsDto(
                        serverName = it.serverName,
                        port = it.port,
                        defaultBingoFormat = it.defaultBingoFormat,
                        defaultMaxCardsPerPlayer = it.defaultMaxCardsPerPlayer,
                        tokenExpiryMinutes = it.tokenExpiryMinutes,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt
                    )
                },
                games = games.map {
                    BackupGameDto(
                        gameId = it.gameId,
                        gameCode = it.gameCode,
                        title = it.title,
                        bingoFormat = it.bingoFormat,
                        maxCardsPerPlayer = it.maxCardsPerPlayer,
                        status = it.status,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt
                    )
                },
                players = players.map {
                    BackupPlayerDto(
                        playerId = it.playerId,
                        gameId = it.gameId,
                        displayName = it.displayName,
                        normalizedName = it.normalizedName,
                        joinedAt = it.joinedAt,
                        lastSeenAt = it.lastSeenAt,
                        isRevoked = it.isRevoked
                    )
                },
                cards = cards.map {
                    BackupCardDto(
                        cardId = it.cardId,
                        gameId = it.gameId,
                        playerId = it.playerId,
                        cardNumber = it.cardNumber,
                        bingoFormat = it.bingoFormat,
                        cardNumbers = it.cardNumbers,
                        cardFingerprint = it.cardFingerprint,
                        assignedAt = it.assignedAt,
                        cardStatus = it.cardStatus
                    )
                },
                calls = calls.map {
                    BackupCallDto(
                        callId = it.callId,
                        gameId = it.gameId,
                        callOrder = it.callOrder,
                        number = it.number,
                        callLabel = it.callLabel,
                        idempotencyKey = it.idempotencyKey,
                        calledBy = it.calledBy,
                        calledAt = it.calledAt
                    )
                },
                customPatterns = customPatterns.map {
                    BackupPatternDto(
                        patternId = it.patternId,
                        name = it.name,
                        bingoFormat = it.bingoFormat,
                        ruleType = it.ruleType,
                        patternMask = it.patternMask,
                        createdAt = it.createdAt
                    )
                },
                gamePatterns = gamePatterns.map {
                    BackupGamePatternDto(
                        gameId = it.gameId,
                        patternId = it.patternId,
                        sortOrder = it.sortOrder,
                        assignedAt = it.assignedAt
                    )
                },
                winners = winners.map {
                    BackupWinnerDto(
                        winnerId = it.winnerId,
                        gameId = it.gameId,
                        playerId = it.playerId,
                        playerDisplayName = it.playerDisplayName,
                        cardId = it.cardId,
                        cardNumber = it.cardNumber,
                        patternId = it.patternId,
                        patternName = it.patternName,
                        winningNumber = it.winningNumber,
                        winningCallOrder = it.winningCallOrder,
                        matchedCellsJson = it.matchedCellsJson,
                        status = it.status,
                        detectedAt = it.detectedAt,
                        reviewedAt = it.reviewedAt,
                        overrideReason = it.overrideReason
                    )
                },
                auditLogs = auditLogs.map {
                    BackupAuditLogDto(
                        timestamp = it.timestamp,
                        actorType = it.actorType,
                        actorId = it.actorId,
                        action = it.action,
                        targetType = it.targetType,
                        targetId = it.targetId,
                        details = it.details,
                        clientIp = it.clientIp
                    )
                },
                displayLayouts = customDisplayLayouts.map {
                    BackupDisplayLayoutDto(
                        layoutId = it.layoutId,
                        layoutName = it.layoutName,
                        templateKey = it.templateKey,
                        layoutType = it.layoutType,
                        configJson = it.configJson,
                        createdAt = it.createdAt,
                        updatedAt = it.updatedAt
                    )
                }
            )
        }

        val checksum = computePayloadChecksum(payload)
        val archive = BingoBackupArchive(
            formatVersion = CURRENT_FORMAT_VERSION,
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAt = now,
            sha256Checksum = checksum,
            payload = payload
        )

        database.auditLogDao().insert(
            AuditLogEntity(
                timestamp = now,
                actorType = ActorType.ADMIN.name,
                actorId = actorId,
                action = "DATABASE_BACKUP_EXPORTED",
                targetType = "DATABASE",
                targetId = BingoServerDatabase.DATABASE_NAME,
                details = "Exported local backup (games=${payload.games.size}, players=${payload.players.size}, cards=${payload.cards.size}, calls=${payload.calls.size}, winners=${payload.winners.size})"
            )
        )

        return archiveOutputJson.encodeToString(archive)
    }

    fun inspectBackupJson(rawJson: String): BackupValidationResult {
        if (rawJson.isBlank()) {
            return BackupValidationResult.Invalid("Backup file is empty.")
        }
        val byteLength = rawJson.toByteArray(Charsets.UTF_8).size
        if (byteLength > MAX_BACKUP_BYTES) {
            return BackupValidationResult.Invalid("Backup file exceeds the 15 MB safety limit.")
        }

        val archive = try {
            canonicalJson.decodeFromString<BingoBackupArchive>(rawJson)
        } catch (_: Exception) {
            return BackupValidationResult.Invalid("File is not a valid Android Bingo Server backup archive.")
        }

        if (archive.formatVersion != CURRENT_FORMAT_VERSION) {
            return BackupValidationResult.Invalid(
                "Unsupported backup format version (${archive.formatVersion}). Expected $CURRENT_FORMAT_VERSION."
            )
        }
        if (archive.schemaVersion != CURRENT_SCHEMA_VERSION) {
            return BackupValidationResult.Invalid(
                "Unsupported database schema version (${archive.schemaVersion}). Expected $CURRENT_SCHEMA_VERSION."
            )
        }

        val expectedChecksum = computePayloadChecksum(archive.payload)
        val providedBytes = archive.sha256Checksum.lowercase().toByteArray(Charsets.UTF_8)
        val expectedBytes = expectedChecksum.lowercase().toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(providedBytes, expectedBytes)) {
            return BackupValidationResult.Invalid(
                "Backup integrity check failed (SHA-256 mismatch). The file may be corrupted or modified."
            )
        }

        val payload = archive.payload
        payload.settings?.let { s ->
            if (s.port !in 1024..65535) {
                return BackupValidationResult.Invalid("Backup contains an invalid server port (${s.port}).")
            }
            if (s.defaultMaxCardsPerPlayer !in 1..20) {
                return BackupValidationResult.Invalid("Backup contains an invalid default card limit.")
            }
            if (s.tokenExpiryMinutes !in 15..10080) {
                return BackupValidationResult.Invalid("Backup contains an invalid session expiry setting.")
            }
        }

        val gameIds = HashSet<String>(payload.games.size)
        val gameCodes = HashSet<String>(payload.games.size)
        for (game in payload.games) {
            if (game.gameId.isBlank() || !gameIds.add(game.gameId)) {
                return BackupValidationResult.Invalid("Backup contains duplicate or blank game IDs.")
            }
            if (game.gameCode.isBlank() || !gameCodes.add(game.gameCode)) {
                return BackupValidationResult.Invalid("Backup contains duplicate or blank game codes.")
            }
            if (game.bingoFormat != BingoFormat.BALL_75.name && game.bingoFormat != BingoFormat.BALL_90.name) {
                return BackupValidationResult.Invalid("Backup contains an unknown bingo format (${game.bingoFormat}).")
            }
        }

        val presetPatternIds = PatternPresets.allPresets().mapTo(HashSet()) { it.patternId }
        val customPatternIds = HashSet<String>(payload.customPatterns.size)
        for (pattern in payload.customPatterns) {
            if (pattern.patternId.isBlank() || pattern.patternId in presetPatternIds || !customPatternIds.add(pattern.patternId)) {
                return BackupValidationResult.Invalid("Backup contains invalid or duplicate custom pattern IDs.")
            }
        }
        val validPatternIds = presetPatternIds + customPatternIds

        val playerGameMap = HashMap<String, String>(payload.players.size)
        for (player in payload.players) {
            if (player.playerId.isBlank() || player.gameId !in gameIds) {
                return BackupValidationResult.Invalid("Backup references a missing game for player ${player.displayName}.")
            }
            if (playerGameMap.put(player.playerId, player.gameId) != null) {
                return BackupValidationResult.Invalid("Backup contains duplicate player IDs.")
            }
        }

        val cardGameMap = HashMap<String, String>(payload.cards.size)
        for (card in payload.cards) {
            if (card.cardId.isBlank() || card.gameId !in gameIds) {
                return BackupValidationResult.Invalid("Backup references a missing game for card #${card.cardNumber}.")
            }
            val ownerGameId = playerGameMap[card.playerId]
            if (ownerGameId == null || ownerGameId != card.gameId) {
                return BackupValidationResult.Invalid("Backup references an invalid player for card #${card.cardNumber}.")
            }
            if (cardGameMap.put(card.cardId, card.gameId) != null) {
                return BackupValidationResult.Invalid("Backup contains duplicate card IDs.")
            }
        }

        for (call in payload.calls) {
            if (call.callId.isBlank() || call.gameId !in gameIds) {
                return BackupValidationResult.Invalid("Backup references a missing game for called number ${call.number}.")
            }
        }

        for (link in payload.gamePatterns) {
            if (link.gameId !in gameIds || link.patternId !in validPatternIds) {
                return BackupValidationResult.Invalid("Backup contains an invalid game-to-pattern assignment.")
            }
        }

        for (winner in payload.winners) {
            if (winner.winnerId.isBlank() ||
                winner.gameId !in gameIds ||
                playerGameMap[winner.playerId] != winner.gameId ||
                cardGameMap[winner.cardId] != winner.gameId ||
                winner.patternId !in validPatternIds
            ) {
                return BackupValidationResult.Invalid("Backup contains an inconsistent winner record (${winner.winnerId}).")
            }
        }

        val summary = BackupPreviewSummary(
            exportedAt = archive.exportedAt,
            schemaVersion = archive.schemaVersion,
            gameCount = payload.games.size,
            playerCount = payload.players.size,
            cardCount = payload.cards.size,
            callCount = payload.calls.size,
            customPatternCount = payload.customPatterns.size,
            winnerCount = payload.winners.size,
            auditLogCount = payload.auditLogs.size
        )
        return BackupValidationResult.Valid(archive = archive, summary = summary)
    }

    suspend fun restoreFromBackupJson(
        rawJson: String,
        actorId: String = "host_admin"
    ): RestoreResult {
        val validation = inspectBackupJson(rawJson)
        if (validation is BackupValidationResult.Invalid) {
            return RestoreResult.Failure(validation.reason)
        }
        val valid = validation as BackupValidationResult.Valid
        val payload = valid.archive.payload
        val now = System.currentTimeMillis()

        return try {
            database.withTransaction {
                val existingSettings = database.serverSettingsDao().getSettings()

                // Clear tables in strict child -> parent foreign-key order
                database.winnerRecordDao().deleteAll()
                database.gamePatternDao().deleteAll()
                database.calledNumberDao().deleteAll()
                database.bingoCardDao().deleteAll()
                database.sessionDao().deleteAll()
                database.playerDao().deleteAll()
                database.gameDao().deleteAll()
                database.auditLogDao().deleteAll()
                database.winningPatternDao().deleteAllCustomPatterns()
                database.displayDao().deleteAllCustomLayouts()

                // Re-seed all built-in preset patterns
                database.winningPatternDao().insertAllIgnore(PatternPresets.allPresets())

                // Restore custom display layouts
                for (layout in payload.displayLayouts) {
                    if (layout.layoutId.isNotBlank() && layout.layoutName.isNotBlank()) {
                        database.displayDao().upsertLayout(
                            DisplayLayoutEntity(
                                layoutId = layout.layoutId,
                                layoutName = layout.layoutName,
                                templateKey = layout.templateKey,
                                layoutType = layout.layoutType,
                                isBuiltIn = false,
                                configJson = layout.configJson,
                                createdAt = layout.createdAt,
                                updatedAt = layout.updatedAt
                            )
                        )
                    }
                }

                // Restore custom winning patterns
                if (payload.customPatterns.isNotEmpty()) {
                    database.winningPatternDao().insertAllIgnore(
                        payload.customPatterns.map {
                            WinningPatternEntity(
                                patternId = it.patternId,
                                name = it.name,
                                bingoFormat = it.bingoFormat,
                                ruleType = it.ruleType,
                                patternMask = it.patternMask,
                                isPreset = false,
                                createdAt = it.createdAt
                            )
                        }
                    )
                }

                // Restore non-secret settings while strictly preserving host's local Admin PIN hash/salt
                val restoredSettings = payload.settings?.let { s ->
                    ServerSettingsEntity(
                        id = ServerSettingsEntity.SINGLETON_ID,
                        serverName = s.serverName,
                        port = s.port,
                        adminPinHash = existingSettings?.adminPinHash,
                        adminPinSalt = existingSettings?.adminPinSalt,
                        defaultBingoFormat = s.defaultBingoFormat,
                        defaultMaxCardsPerPlayer = s.defaultMaxCardsPerPlayer,
                        tokenExpiryMinutes = s.tokenExpiryMinutes,
                        serverDesiredRunning = existingSettings?.serverDesiredRunning ?: false,
                        createdAt = s.createdAt,
                        updatedAt = now
                    )
                } ?: existingSettings ?: ServerSettingsEntity(createdAt = now, updatedAt = now)
                database.serverSettingsDao().upsert(restoredSettings)

                // Insert restored records in strict parent -> child foreign-key order
                if (payload.games.isNotEmpty()) {
                    database.gameDao().insertAll(
                        payload.games.map {
                            GameEntity(
                                gameId = it.gameId,
                                gameCode = it.gameCode,
                                title = it.title,
                                bingoFormat = it.bingoFormat,
                                maxCardsPerPlayer = it.maxCardsPerPlayer,
                                status = it.status,
                                createdAt = it.createdAt,
                                updatedAt = it.updatedAt
                            )
                        }
                    )
                }

                if (payload.gamePatterns.isNotEmpty()) {
                    database.gamePatternDao().insertAll(
                        payload.gamePatterns.map {
                            GamePatternEntity(
                                gameId = it.gameId,
                                patternId = it.patternId,
                                sortOrder = it.sortOrder,
                                assignedAt = it.assignedAt
                            )
                        }
                    )
                }

                if (payload.players.isNotEmpty()) {
                    database.playerDao().insertAll(
                        payload.players.map {
                            PlayerEntity(
                                playerId = it.playerId,
                                gameId = it.gameId,
                                displayName = it.displayName,
                                normalizedName = it.normalizedName,
                                connectionStatus = ConnectionStatus.DISCONNECTED.name,
                                joinedAt = it.joinedAt,
                                lastSeenAt = it.lastSeenAt,
                                isRevoked = it.isRevoked
                            )
                        }
                    )
                }

                if (payload.cards.isNotEmpty()) {
                    database.bingoCardDao().insertAll(
                        payload.cards.map {
                            BingoCardEntity(
                                cardId = it.cardId,
                                gameId = it.gameId,
                                playerId = it.playerId,
                                cardNumber = it.cardNumber,
                                bingoFormat = it.bingoFormat,
                                cardNumbers = it.cardNumbers,
                                cardFingerprint = it.cardFingerprint,
                                assignedAt = it.assignedAt,
                                cardStatus = it.cardStatus
                            )
                        }
                    )
                }

                if (payload.calls.isNotEmpty()) {
                    database.calledNumberDao().insertAll(
                        payload.calls.map {
                            CalledNumberEntity(
                                callId = it.callId,
                                gameId = it.gameId,
                                callOrder = it.callOrder,
                                number = it.number,
                                callLabel = it.callLabel,
                                idempotencyKey = it.idempotencyKey,
                                calledBy = it.calledBy,
                                calledAt = it.calledAt
                            )
                        }
                    )
                }

                if (payload.winners.isNotEmpty()) {
                    database.winnerRecordDao().insertAllIgnore(
                        payload.winners.map {
                            WinnerRecordEntity(
                                winnerId = it.winnerId,
                                gameId = it.gameId,
                                playerId = it.playerId,
                                playerDisplayName = it.playerDisplayName,
                                cardId = it.cardId,
                                cardNumber = it.cardNumber,
                                patternId = it.patternId,
                                patternName = it.patternName,
                                winningNumber = it.winningNumber,
                                winningCallOrder = it.winningCallOrder,
                                matchedCellsJson = it.matchedCellsJson,
                                status = it.status,
                                detectedAt = it.detectedAt,
                                reviewedAt = it.reviewedAt,
                                overrideReason = it.overrideReason
                            )
                        }
                    )
                }

                if (payload.auditLogs.isNotEmpty()) {
                    database.auditLogDao().insertAll(
                        payload.auditLogs.map {
                            AuditLogEntity(
                                timestamp = it.timestamp,
                                actorType = it.actorType,
                                actorId = it.actorId,
                                action = it.action,
                                targetType = it.targetType,
                                targetId = it.targetId,
                                details = it.details,
                                clientIp = it.clientIp
                            )
                        }
                    )
                }

                database.auditLogDao().insert(
                    AuditLogEntity(
                        timestamp = now,
                        actorType = ActorType.ADMIN.name,
                        actorId = actorId,
                        action = "DATABASE_RESTORED",
                        targetType = "DATABASE",
                        targetId = BingoServerDatabase.DATABASE_NAME,
                        details = "Restored verified backup (games=${payload.games.size}, players=${payload.players.size}, cards=${payload.cards.size}, calls=${payload.calls.size}, winners=${payload.winners.size}); Admin PIN preserved and active sessions cleared."
                    )
                )
            }
            RestoreResult.Success(valid.summary)
        } catch (e: Exception) {
            RestoreResult.Failure("Database restore rolled back safely: ${e.message ?: "constraint violation"}")
        }
    }

    private fun computePayloadChecksum(payload: BingoBackupPayload): String {
        val canonicalPayload = canonicalJson.encodeToString(payload)
        return TokenGenerator.sha256Hex(canonicalPayload)
    }

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
        const val CURRENT_SCHEMA_VERSION = 4
        const val MAX_BACKUP_BYTES = 15 * 1024 * 1024 // 15 MB safety cap
    }
}
