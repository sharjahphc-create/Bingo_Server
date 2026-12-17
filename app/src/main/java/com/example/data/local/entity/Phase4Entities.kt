package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "winning_patterns",
    indices = [
        Index(value = ["bingoFormat"]),
        Index(value = ["bingoFormat", "name"], unique = true)
    ]
)
data class WinningPatternEntity(
    @PrimaryKey val patternId: String,
    val name: String,
    val bingoFormat: String, // BALL_75 | BALL_90
    val ruleType: String, // PatternRuleType.name
    val patternMask: String, // JSON 5x5 int mask (0/1) for CUSTOM_MASK, JSON row list for CUSTOM_ROWS_90, or ""
    val isPreset: Boolean,
    val createdAt: Long
)

@Entity(
    tableName = "game_patterns",
    primaryKeys = ["gameId", "patternId"],
    foreignKeys = [
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["gameId"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = WinningPatternEntity::class,
            parentColumns = ["patternId"],
            childColumns = ["patternId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId"]),
        Index(value = ["patternId"])
    ]
)
data class GamePatternEntity(
    val gameId: String,
    val patternId: String,
    val sortOrder: Int,
    val assignedAt: Long
)

@Entity(
    tableName = "winner_records",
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
        ),
        ForeignKey(
            entity = BingoCardEntity::class,
            parentColumns = ["cardId"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = WinningPatternEntity::class,
            parentColumns = ["patternId"],
            childColumns = ["patternId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId"]),
        Index(value = ["playerId"]),
        Index(value = ["cardId"]),
        Index(value = ["patternId"]),
        Index(value = ["gameId", "cardId", "patternId"], unique = true)
    ]
)
data class WinnerRecordEntity(
    @PrimaryKey val winnerId: String,
    val gameId: String,
    val playerId: String,
    val playerDisplayName: String,
    val cardId: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val winningNumber: Int,
    val winningCallOrder: Int,
    val matchedCellsJson: String, // JSON array of [row, col] pairs
    val status: String, // DETECTED | CONFIRMED | DISPUTED | DISQUALIFIED
    val detectedAt: Long,
    val reviewedAt: Long? = null,
    val overrideReason: String? = null
)
