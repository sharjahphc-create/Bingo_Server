package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Individual Bingo card assigned to a registered player within a game.
 * Enforces one-to-many PlayerEntity -> BingoCardEntity relationship (Section 3.5 & 6).
 * Unique constraints guarantee no duplicate cardNumber or duplicate grid layout (cardFingerprint)
 * within the same game.
 */
@Entity(
    tableName = "bingo_cards",
    foreignKeys = [
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["gameId"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PlayerEntity::class,
            parentColumns = ["playerId"],
            childColumns = ["playerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId"]),
        Index(value = ["playerId"]),
        Index(value = ["gameId", "playerId"]),
        Index(value = ["gameId", "cardNumber"], unique = true),
        Index(value = ["gameId", "cardFingerprint"], unique = true)
    ]
)
data class BingoCardEntity(
    @PrimaryKey val cardId: String,
    val gameId: String,
    val playerId: String,
    val cardNumber: Int,
    val bingoFormat: String,
    val cardNumbers: String,
    val cardFingerprint: String,
    val assignedAt: Long,
    val cardStatus: String
)

/**
 * Persisted called number record for a game.
 * Unique constraints on (gameId, number), (gameId, callOrder), and (gameId, idempotencyKey)
 * prevent duplicate calls even under concurrent or retried requests.
 */
@Entity(
    tableName = "called_numbers",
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
        Index(value = ["gameId", "number"], unique = true),
        Index(value = ["gameId", "callOrder"], unique = true),
        Index(value = ["gameId", "idempotencyKey"], unique = true)
    ]
)
data class CalledNumberEntity(
    @PrimaryKey val callId: String,
    val gameId: String,
    val callOrder: Int,
    val number: Int,
    val callLabel: String,
    val idempotencyKey: String?,
    val calledBy: String,
    val calledAt: Long
)
