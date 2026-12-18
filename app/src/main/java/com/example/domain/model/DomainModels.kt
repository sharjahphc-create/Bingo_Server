package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class BingoFormat(val label: String, val maxNumber: Int) {
    BALL_75("75-Ball", 75),
    BALL_90("90-Ball", 90);

    companion object {
        fun fromStored(value: String): BingoFormat =
            entries.firstOrNull { it.name == value } ?: BALL_75
    }
}

@Serializable
enum class GameStatus {
    WAITING,
    ACTIVE,
    PAUSED,
    FINISHED;

    companion object {
        fun fromStored(value: String): GameStatus =
            entries.firstOrNull { it.name == value } ?: WAITING
    }
}

@Serializable
enum class ConnectionStatus {
    CONNECTED,
    DISCONNECTED;

    companion object {
        fun fromStored(value: String): ConnectionStatus =
            entries.firstOrNull { it.name == value } ?: DISCONNECTED
    }
}

@Serializable
enum class SessionRole {
    PLAYER,
    ADMIN,
    TV;

    companion object {
        fun fromStored(value: String): SessionRole =
            entries.firstOrNull { it.name == value } ?: PLAYER
    }
}

@Serializable
enum class ActorType {
    ADMIN,
    PLAYER,
    SYSTEM;

    companion object {
        fun fromStored(value: String): ActorType =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

@Serializable
enum class ServerEventType {
    STATE_SYNC,
    GAME_STARTED,
    GAME_PAUSED,
    GAME_RESUMED,
    GAME_FINISHED,
    NUMBER_CALLED,
    PLAYER_JOINED,
    PLAYER_DISCONNECTED,
    PLAYER_PROGRESS_UPDATED,
    PLAYER_NEAR_BINGO,
    BINGO_DETECTED,
    WINNER_DECLARED,
    WINNER_DISPUTED,
    TV_SETTINGS_UPDATED,
    TV_TEST_EVENT,
    DISPLAY_REGISTERED,
    DISPLAY_CONNECTED,
    DISPLAY_DISCONNECTED,
    DISPLAY_MODE_CHANGED,
    DISPLAY_LAYOUT_UPDATED,
    DISPLAY_SETTINGS_UPDATED,
    DISPLAY_STATE_SYNC,
    SESSION_REVOKED,
    HEARTBEAT
}

enum class ServerLifecycleStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

data class NetworkInfo(
    val ipAddress: String?,
    val transportLabel: String,
    val isAvailable: Boolean,
    val interfaceName: String? = null
) {
    fun buildUrl(port: Int): String? = ipAddress?.let { "http://$it:$port" }
}

data class ServerRuntimeState(
    val status: ServerLifecycleStatus = ServerLifecycleStatus.STOPPED,
    val port: Int = 8080,
    val startedAt: Long? = null,
    val errorMessage: String? = null,
    val activeWebSocketConnections: Int = 0
)

@Serializable
enum class CardStatus {
    ACTIVE,
    VOIDED,
    WINNER;

    companion object {
        fun fromStored(value: String): CardStatus =
            entries.firstOrNull { it.name == value } ?: ACTIVE
    }
}

@Serializable
enum class CallSource {
    MANUAL,
    AUTO
}

data class AutoCallerState(
    val isRunning: Boolean = false,
    val intervalSeconds: Int = 5
)

@Serializable
enum class WinnerStatus {
    DETECTED,
    CONFIRMED,
    DISPUTED,
    DISQUALIFIED;

    companion object {
        fun fromStored(value: String): WinnerStatus =
            entries.firstOrNull { it.name == value } ?: DETECTED
    }
}

@Serializable
enum class PatternRuleType(val format: BingoFormat) {
    // 75-Ball Rules (strictly BALL_75)
    ANY_LINE(BingoFormat.BALL_75),
    ANY_HORIZONTAL_LINE(BingoFormat.BALL_75),
    ANY_VERTICAL_LINE(BingoFormat.BALL_75),
    ANY_DIAGONAL(BingoFormat.BALL_75),
    FOUR_CORNERS(BingoFormat.BALL_75),
    FULL_HOUSE(BingoFormat.BALL_75),
    CUSTOM_MASK(BingoFormat.BALL_75),

    // 90-Ball Rules (strictly BALL_90)
    LINE_1(BingoFormat.BALL_90),
    LINE_2(BingoFormat.BALL_90),
    FULL_HOUSE_90(BingoFormat.BALL_90),
    FOUR_CORNERS_90(BingoFormat.BALL_90),
    CUSTOM_ROWS_90(BingoFormat.BALL_90);

    companion object {
        fun fromStored(value: String, fallbackFormat: BingoFormat): PatternRuleType =
            entries.firstOrNull { it.name == value }
                ?: if (fallbackFormat == BingoFormat.BALL_90) LINE_1 else ANY_LINE
    }
}


