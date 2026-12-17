package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.ServerSettingsEntity
import com.example.data.local.entity.SessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ServerSettingsDao {
    @Query("SELECT * FROM server_settings WHERE id = :id LIMIT 1")
    fun observeSettings(id: Int = ServerSettingsEntity.SINGLETON_ID): Flow<ServerSettingsEntity?>

    @Query("SELECT * FROM server_settings WHERE id = :id LIMIT 1")
    suspend fun getSettings(id: Int = ServerSettingsEntity.SINGLETON_ID): ServerSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(settings: ServerSettingsEntity)

    @Query("UPDATE server_settings SET serverDesiredRunning = :running, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateDesiredRunning(
        running: Boolean,
        updatedAt: Long,
        id: Int = ServerSettingsEntity.SINGLETON_ID
    )
}

@Dao
interface GameDao {
    @Query("SELECT * FROM games WHERE status != 'FINISHED' ORDER BY createdAt DESC LIMIT 1")
    fun observeCurrentGame(): Flow<GameEntity?>

    @Query("SELECT * FROM games WHERE status != 'FINISHED' ORDER BY createdAt DESC LIMIT 1")
    suspend fun getCurrentGame(): GameEntity?

    @Query("SELECT * FROM games ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestGame(): GameEntity?

    @Query("SELECT * FROM games WHERE gameId = :gameId LIMIT 1")
    suspend fun getById(gameId: String): GameEntity?

    @Query("SELECT * FROM games WHERE gameCode = :gameCode LIMIT 1")
    suspend fun getByCode(gameCode: String): GameEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(game: GameEntity)

    @Update
    suspend fun update(game: GameEntity)

    @Query("SELECT * FROM games ORDER BY createdAt DESC")
    fun observeAllGames(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games ORDER BY createdAt ASC")
    suspend fun getAllGames(): List<GameEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(games: List<GameEntity>)

    @Query("DELETE FROM games")
    suspend fun deleteAll()

    @Query("UPDATE games SET status = :status, updatedAt = :updatedAt WHERE gameId = :gameId")
    suspend fun updateStatus(gameId: String, status: String, updatedAt: Long)

    @Query("UPDATE games SET gameCode = :gameCode, status = :status, updatedAt = :updatedAt WHERE gameId = :gameId")
    suspend fun updateCodeAndStatus(gameId: String, gameCode: String, status: String, updatedAt: Long)
}

@Dao
interface PlayerDao {
    @Query("SELECT * FROM players WHERE gameId = :gameId ORDER BY joinedAt ASC")
    fun observePlayersForGame(gameId: String): Flow<List<PlayerEntity>>

    @Query("SELECT * FROM players WHERE gameId = :gameId ORDER BY joinedAt ASC")
    suspend fun getPlayersForGame(gameId: String): List<PlayerEntity>

    @Query("SELECT * FROM players WHERE playerId = :playerId LIMIT 1")
    suspend fun getById(playerId: String): PlayerEntity?

    @Query("SELECT * FROM players WHERE gameId = :gameId AND normalizedName = :normalizedName LIMIT 1")
    suspend fun findByNormalizedName(gameId: String, normalizedName: String): PlayerEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(player: PlayerEntity)

    @Query("UPDATE players SET connectionStatus = :status, lastSeenAt = :timestamp WHERE playerId = :playerId")
    suspend fun updateConnectionStatus(playerId: String, status: String, timestamp: Long)

    @Query("UPDATE players SET connectionStatus = 'DISCONNECTED', lastSeenAt = :timestamp WHERE connectionStatus = 'CONNECTED'")
    suspend fun resetAllConnectedPlayers(timestamp: Long): Int

    @Query("UPDATE players SET isRevoked = 1, connectionStatus = 'DISCONNECTED', lastSeenAt = :timestamp WHERE playerId = :playerId")
    suspend fun markRevoked(playerId: String, timestamp: Long)

    @Query("SELECT COUNT(*) FROM players WHERE gameId = :gameId AND isRevoked = 0")
    suspend fun countRegisteredPlayers(gameId: String): Int

    @Query("SELECT * FROM players ORDER BY joinedAt ASC")
    suspend fun getAllPlayers(): List<PlayerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(players: List<PlayerEntity>)

    @Query("DELETE FROM players")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM players WHERE gameId = :gameId AND connectionStatus = 'CONNECTED' AND isRevoked = 0")
    suspend fun countConnectedPlayers(gameId: String): Int
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE tokenHash = :tokenHash LIMIT 1")
    suspend fun findByTokenHash(tokenHash: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun findById(sessionId: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE playerId = :playerId AND revokedAt IS NULL ORDER BY issuedAt DESC LIMIT 1")
    suspend fun findLatestActiveForPlayer(playerId: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE gameId = :gameId AND role = 'PLAYER' AND revokedAt IS NULL AND expiresAt > :nowMillis AND playerId IS NOT NULL")
    suspend fun getActivePlayerSessionsForGame(gameId: String, nowMillis: Long): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE revokedAt IS NULL AND expiresAt > :nowMillis ORDER BY issuedAt DESC")
    fun observeActiveSessions(nowMillis: Long): Flow<List<SessionEntity>>

    @Query("SELECT COUNT(*) FROM sessions WHERE revokedAt IS NULL AND expiresAt > :nowMillis")
    fun observeActiveSessionCount(nowMillis: Long): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(session: SessionEntity)

    @Query("UPDATE sessions SET lastActiveAt = :timestamp WHERE sessionId = :sessionId")
    suspend fun touch(sessionId: String, timestamp: Long)

    @Query("UPDATE sessions SET playerId = :newPlayerId, gameId = :newGameId WHERE sessionId = :sessionId")
    suspend fun migrateSessionToPlayerAndGame(sessionId: String, newPlayerId: String, newGameId: String)

    @Query("UPDATE sessions SET revokedAt = :revokedAt WHERE sessionId = :sessionId AND revokedAt IS NULL")
    suspend fun revokeById(sessionId: String, revokedAt: Long): Int

    @Query("UPDATE sessions SET revokedAt = :revokedAt WHERE playerId = :playerId AND revokedAt IS NULL")
    suspend fun revokeAllForPlayer(playerId: String, revokedAt: Long): Int

    @Query("UPDATE sessions SET revokedAt = :revokedAt WHERE gameId = :gameId AND role = 'PLAYER' AND revokedAt IS NULL")
    suspend fun revokePlayerSessionsForGame(gameId: String, revokedAt: Long): Int

    @Query("UPDATE sessions SET revokedAt = :revokedAt WHERE revokedAt IS NULL")
    suspend fun revokeAllActive(revokedAt: Long): Int

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC, logId DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 200): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs WHERE actorType = :actorType ORDER BY timestamp DESC, logId DESC LIMIT :limit")
    fun observeLogsByActor(actorType: String, limit: Int = 200): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC, logId DESC LIMIT :limit")
    suspend fun getRecentLogs(limit: Int = 100): List<AuditLogEntity>

    @Query("SELECT * FROM audit_logs ORDER BY logId ASC")
    suspend fun getAllLogs(): List<AuditLogEntity>

    @Query("SELECT COUNT(*) FROM audit_logs")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<AuditLogEntity>)

    @Query("DELETE FROM audit_logs")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(log: AuditLogEntity): Long
}
