package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Single-row server configuration persisted locally.
 * Admin PIN is stored strictly as a salted PBKDF2 hash, never plain text.
 */
@Entity(tableName = "server_settings")
data class ServerSettingsEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val serverName: String = "Local Bingo Host",
    val port: Int = DEFAULT_PORT,
    val adminPinHash: String? = null,
    val adminPinSalt: String? = null,
    val defaultBingoFormat: String = "BALL_75",
    val defaultMaxCardsPerPlayer: Int = 4,
    val tokenExpiryMinutes: Int = 720,
    val serverDesiredRunning: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isAdminPinConfigured: Boolean
        get() = !adminPinHash.isNullOrBlank() && !adminPinSalt.isNullOrBlank()

    companion object {
        const val SINGLETON_ID = 1
        const val DEFAULT_PORT = 8080
    }
}

/**
 * Represents a Bingo game session managed by the Android host.
 * Future Phase 2+ entities (BingoCardEntity, CalledNumberEntity, GamePatternEntity, WinnerEntity)
 * will reference gameId via foreign keys.
 */
@Entity(
    tableName = "games",
    indices = [
        Index(value = ["gameCode"], unique = true),
        Index(value = ["status"])
    ]
)
data class GameEntity(
    @PrimaryKey val gameId: String,
    val gameCode: String,
    val title: String,
    val bingoFormat: String,
    val maxCardsPerPlayer: Int,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long
)

/**
 * Registered player belonging to a specific game.
 * Cards are NEVER embedded in PlayerEntity — Phase 2 adds a one-to-many BingoCardEntity table.
 */
@Entity(
    tableName = "players",
    foreignKeys = [
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["gameId"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId"]),
        Index(value = ["gameId", "normalizedName"], unique = true)
    ]
)
data class PlayerEntity(
    @PrimaryKey val playerId: String,
    val gameId: String,
    val displayName: String,
    val normalizedName: String,
    val connectionStatus: String,
    val joinedAt: Long,
    val lastSeenAt: Long,
    val isRevoked: Boolean = false
)

/**
 * Persisted authentication session for a Player or Admin.
 * Only the SHA-256 hash of the bearer token is stored on disk.
 */
@Entity(
    tableName = "sessions",
    foreignKeys = [
        ForeignKey(
            entity = PlayerEntity::class,
            parentColumns = ["playerId"],
            childColumns = ["playerId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["gameId"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["tokenHash"], unique = true),
        Index(value = ["playerId"]),
        Index(value = ["gameId"]),
        Index(value = ["role", "revokedAt"])
    ]
)
data class SessionEntity(
    @PrimaryKey val sessionId: String,
    val tokenHash: String,
    val role: String,
    val playerId: String?,
    val gameId: String?,
    val issuedAt: Long,
    val expiresAt: Long,
    val revokedAt: Long? = null,
    val lastActiveAt: Long,
    val clientIp: String? = null
) {
    fun isActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        revokedAt == null && expiresAt > nowMillis
}

/**
 * Append-only audit log for security, lifecycle, and administrative events.
 * Records are never silently deleted or rewritten.
 */
@Entity(
    tableName = "audit_logs",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["actorType"]),
        Index(value = ["action"])
    ]
)
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val logId: Long = 0,
    val timestamp: Long,
    val actorType: String,
    val actorId: String? = null,
    val action: String,
    val targetType: String? = null,
    val targetId: String? = null,
    val details: String,
    val clientIp: String? = null
)
