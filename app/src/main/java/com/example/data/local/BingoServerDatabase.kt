package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.AuditLogDao
import com.example.data.local.dao.BingoCardDao
import com.example.data.local.dao.CalledNumberDao
import com.example.data.local.dao.DisplayDao
import com.example.data.local.dao.GameDao
import com.example.data.local.dao.GamePatternDao
import com.example.data.local.dao.PlayerDao
import com.example.data.local.dao.ServerSettingsDao
import com.example.data.local.dao.SessionDao
import com.example.data.local.dao.WinnerRecordDao
import com.example.data.local.dao.WinningPatternDao
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.BingoCardEntity
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.DisplayDeviceEntity
import com.example.data.local.entity.DisplayLayoutEntity
import com.example.data.local.entity.DisplaySettingsEntity
import com.example.data.local.entity.GameEntity
import com.example.data.local.entity.GamePatternEntity
import com.example.data.local.entity.PlayerEntity
import com.example.data.local.entity.ServerSettingsEntity
import com.example.data.local.entity.SessionEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.data.local.entity.WinningPatternEntity

/**
 * Local SQLite database for Android Bingo Server.
 * Never uses destructive migrations; schema upgrades register explicit Migration objects.
 */
@Database(
    entities = [
        ServerSettingsEntity::class,
        GameEntity::class,
        PlayerEntity::class,
        SessionEntity::class,
        AuditLogEntity::class,
        BingoCardEntity::class,
        CalledNumberEntity::class,
        WinningPatternEntity::class,
        GamePatternEntity::class,
        WinnerRecordEntity::class,
        DisplayLayoutEntity::class,
        DisplayDeviceEntity::class,
        DisplaySettingsEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class BingoServerDatabase : RoomDatabase() {
    abstract fun serverSettingsDao(): ServerSettingsDao
    abstract fun gameDao(): GameDao
    abstract fun playerDao(): PlayerDao
    abstract fun sessionDao(): SessionDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun bingoCardDao(): BingoCardDao
    abstract fun calledNumberDao(): CalledNumberDao
    abstract fun winningPatternDao(): WinningPatternDao
    abstract fun gamePatternDao(): GamePatternDao
    abstract fun winnerRecordDao(): WinnerRecordDao
    abstract fun displayDao(): DisplayDao

    companion object {
        const val DATABASE_NAME = "bingo_server.db"

        /**
         * Phase 2 Migration (v1 -> v2):
         * Adds bingo_cards (1-to-many per player & game) and called_numbers tables
         * with foreign keys and uniqueness indices, preserving all Phase 1 data.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bingo_cards` (
                        `cardId` TEXT NOT NULL,
                        `gameId` TEXT NOT NULL,
                        `playerId` TEXT NOT NULL,
                        `cardNumber` INTEGER NOT NULL,
                        `bingoFormat` TEXT NOT NULL,
                        `cardNumbers` TEXT NOT NULL,
                        `cardFingerprint` TEXT NOT NULL,
                        `assignedAt` INTEGER NOT NULL,
                        `cardStatus` TEXT NOT NULL,
                        PRIMARY KEY(`cardId`),
                        FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`playerId`) REFERENCES `players`(`playerId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bingo_cards_gameId` ON `bingo_cards` (`gameId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bingo_cards_playerId` ON `bingo_cards` (`playerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bingo_cards_gameId_playerId` ON `bingo_cards` (`gameId`, `playerId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bingo_cards_gameId_cardNumber` ON `bingo_cards` (`gameId`, `cardNumber`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bingo_cards_gameId_cardFingerprint` ON `bingo_cards` (`gameId`, `cardFingerprint`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `called_numbers` (
                        `callId` TEXT NOT NULL,
                        `gameId` TEXT NOT NULL,
                        `callOrder` INTEGER NOT NULL,
                        `number` INTEGER NOT NULL,
                        `callLabel` TEXT NOT NULL,
                        `idempotencyKey` TEXT,
                        `calledBy` TEXT NOT NULL,
                        `calledAt` INTEGER NOT NULL,
                        PRIMARY KEY(`callId`),
                        FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_called_numbers_gameId` ON `called_numbers` (`gameId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_called_numbers_gameId_number` ON `called_numbers` (`gameId`, `number`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_called_numbers_gameId_callOrder` ON `called_numbers` (`gameId`, `callOrder`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_called_numbers_gameId_idempotencyKey` ON `called_numbers` (`gameId`, `idempotencyKey`)")
            }
        }

        /**
         * Phase 4 Migration (v2 -> v3):
         * Adds winning_patterns, game_patterns (many-to-many active patterns per game),
         * and winner_records (card-specific winner records with audited override columns),
         * preserving all Phase 1 & Phase 2 data non-destructively.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `winning_patterns` (
                        `patternId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `bingoFormat` TEXT NOT NULL,
                        `ruleType` TEXT NOT NULL,
                        `patternMask` TEXT NOT NULL,
                        `isPreset` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`patternId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_winning_patterns_bingoFormat` ON `winning_patterns` (`bingoFormat`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_winning_patterns_bingoFormat_name` ON `winning_patterns` (`bingoFormat`, `name`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `game_patterns` (
                        `gameId` TEXT NOT NULL,
                        `patternId` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `assignedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`gameId`, `patternId`),
                        FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`patternId`) REFERENCES `winning_patterns`(`patternId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_game_patterns_gameId` ON `game_patterns` (`gameId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_game_patterns_patternId` ON `game_patterns` (`patternId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `winner_records` (
                        `winnerId` TEXT NOT NULL,
                        `gameId` TEXT NOT NULL,
                        `playerId` TEXT NOT NULL,
                        `playerDisplayName` TEXT NOT NULL,
                        `cardId` TEXT NOT NULL,
                        `cardNumber` INTEGER NOT NULL,
                        `patternId` TEXT NOT NULL,
                        `patternName` TEXT NOT NULL,
                        `winningNumber` INTEGER NOT NULL,
                        `winningCallOrder` INTEGER NOT NULL,
                        `matchedCellsJson` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `detectedAt` INTEGER NOT NULL,
                        `reviewedAt` INTEGER,
                        `overrideReason` TEXT,
                        PRIMARY KEY(`winnerId`),
                        FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`playerId`) REFERENCES `players`(`playerId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`cardId`) REFERENCES `bingo_cards`(`cardId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`patternId`) REFERENCES `winning_patterns`(`patternId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_winner_records_gameId` ON `winner_records` (`gameId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_winner_records_playerId` ON `winner_records` (`playerId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_winner_records_cardId` ON `winner_records` (`cardId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_winner_records_patternId` ON `winner_records` (`patternId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_winner_records_gameId_cardId_patternId` ON `winner_records` (`gameId`, `cardId`, `patternId`)")
            }
        }

        /**
         * Selective Display Migration (v3 -> v4):
         * Adds display_layouts, display_devices, and display_settings tables for persistent
         * multi-TV selective display modes and custom combined layouts.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `display_layouts` (
                        `layoutId` TEXT NOT NULL,
                        `layoutName` TEXT NOT NULL,
                        `templateKey` TEXT NOT NULL,
                        `layoutType` TEXT NOT NULL,
                        `isBuiltIn` INTEGER NOT NULL,
                        `configJson` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`layoutId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_display_layouts_templateKey` ON `display_layouts` (`templateKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_display_layouts_isBuiltIn` ON `display_layouts` (`isBuiltIn`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `display_devices` (
                        `displayId` TEXT NOT NULL,
                        `deviceName` TEXT NOT NULL,
                        `deviceType` TEXT NOT NULL,
                        `connectionType` TEXT NOT NULL,
                        `connectionStatus` TEXT NOT NULL,
                        `selectedMode` TEXT NOT NULL,
                        `assignedLayoutId` TEXT,
                        `clientIp` TEXT,
                        `sessionTokenHash` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastConnectedAt` INTEGER NOT NULL,
                        `lastHeartbeatAt` INTEGER NOT NULL,
                        PRIMARY KEY(`displayId`),
                        FOREIGN KEY(`assignedLayoutId`) REFERENCES `display_layouts`(`layoutId`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_display_devices_assignedLayoutId` ON `display_devices` (`assignedLayoutId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_display_devices_connectionStatus` ON `display_devices` (`connectionStatus`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_display_devices_lastHeartbeatAt` ON `display_devices` (`lastHeartbeatAt`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `display_settings` (
                        `displayId` TEXT NOT NULL,
                        `soundEffectsEnabled` INTEGER NOT NULL,
                        `voiceAnnouncementsEnabled` INTEGER NOT NULL,
                        `backgroundMusicEnabled` INTEGER NOT NULL,
                        `volumeLevel` REAL NOT NULL,
                        `globeAnimationEnabled` INTEGER NOT NULL,
                        `animationDurationMs` INTEGER NOT NULL,
                        `nearWinAnimationsEnabled` INTEGER NOT NULL,
                        `winnerConfettiEnabled` INTEGER NOT NULL,
                        `recentNumbersCount` INTEGER NOT NULL,
                        `maxNearWinEntriesShown` INTEGER NOT NULL,
                        `maxRemainingThreshold` INTEGER NOT NULL,
                        `lowPerformanceMode` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`displayId`),
                        FOREIGN KEY(`displayId`) REFERENCES `display_devices`(`displayId`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

        fun create(context: Context): BingoServerDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                BingoServerDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(*ALL_MIGRATIONS)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
