package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.EngineResult
import com.example.data.repository.JoinResult
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.domain.model.CardStatus
import com.example.domain.model.GameStatus
import com.example.domain.model.WinnerStatus
import com.example.engine.Bingo75CardGenerator
import com.example.engine.Bingo90CardGenerator
import com.example.engine.BingoCardSerializer
import com.example.engine.PatternPresets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BingoEngineRepositoryTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var serverRepo: BingoServerRepository
    private lateinit var engineRepo: BingoEngineRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        serverRepo = BingoServerRepository(database)
        engineRepo = BingoEngineRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun multiCardAssignment_enforcesLimitAndRejectsDuplicateCardsAndNumbers() = runTest {
        val created = engineRepo.createGame("Saturday 75-Ball", BingoFormat.BALL_75, maxCardsPerPlayer = 3)
        assertTrue(created is EngineResult.Success)
        val game = (created as EngineResult.Success).data

        val p1 = (serverRepo.joinOrReconnectPlayer("Alice", game.gameCode, null, "192.168.1.10") as JoinResult.Success).player
        val p2 = (serverRepo.joinOrReconnectPlayer("Bob", game.gameCode, null, "192.168.1.11") as JoinResult.Success).player

        // Auto-assign 2 cards to Alice
        val autoRes = engineRepo.autoAssignCardsToPlayer(p1.playerId, 2)
        assertTrue(autoRes is EngineResult.Success)
        val aliceCards = (autoRes as EngineResult.Success).data
        assertEquals(2, aliceCards.size)
        assertEquals(listOf(1, 2), aliceCards.map { it.cardNumber })

        // Requesting 2 more cards for Alice exceeds limit of 3 -> 409 MAX_CARDS_EXCEEDED
        val overLimit = engineRepo.autoAssignCardsToPlayer(p1.playerId, 2)
        assertTrue(overLimit is EngineResult.Failure)
        assertEquals("MAX_CARDS_EXCEEDED", (overLimit as EngineResult.Failure).errorCode)

        // Manual assign with duplicate cardNumber (#1) to Bob -> 409 DUPLICATE_CARD_NUMBER
        val dupNum = engineRepo.manualAssignCardToPlayer(p2.playerId, requestedCardNumber = 1)
        assertTrue(dupNum is EngineResult.Failure)
        assertEquals("DUPLICATE_CARD_NUMBER", (dupNum as EngineResult.Failure).errorCode)

        // Manual assign with duplicate grid content to Bob -> 409 DUPLICATE_CARD_CONTENT
        val aliceFirstGrid = BingoCardSerializer.decodeGrid(aliceCards.first().cardNumbers)
        val dupGrid = engineRepo.manualAssignCardToPlayer(p2.playerId, requestedCardNumber = 10, customGrid = aliceFirstGrid)
        assertTrue(dupGrid is EngineResult.Failure)
        assertEquals("DUPLICATE_CARD_CONTENT", (dupGrid as EngineResult.Failure).errorCode)

        // Manual assign a 90-ball grid into a 75-ball game -> 400 INVALID_CARD_GRID
        val wrongFormatGrid = Bingo90CardGenerator.generateCard(Random(1)).grid
        val badFormat = engineRepo.manualAssignCardToPlayer(p2.playerId, requestedCardNumber = 11, customGrid = wrongFormatGrid)
        assertTrue(badFormat is EngineResult.Failure)
        assertEquals("INVALID_CARD_GRID", (badFormat as EngineResult.Failure).errorCode)

        // Valid manual assign with explicit cardNumber (#10) to Bob succeeds
        val custom75 = Bingo75CardGenerator.generateCard(Random(99)).grid
        val manualOk = engineRepo.manualAssignCardToPlayer(p2.playerId, requestedCardNumber = 10, customGrid = custom75)
        assertTrue(manualOk is EngineResult.Success)
        assertEquals(10, (manualOk as EngineResult.Success).data.cardNumber)

        // Bulk assign up to 3 cards per player fills remaining slots cleanly
        val bulkRes = engineRepo.autoAssignCardsToAllPlayers(targetCardsPerPlayer = 3)
        assertTrue(bulkRes is EngineResult.Success)
        assertEquals(3, (bulkRes as EngineResult.Success).data) // 1 more for Alice + 2 more for Bob
        assertEquals(3, engineRepo.getCardsForPlayer(game.gameId, p1.playerId).size)
        assertEquals(3, engineRepo.getCardsForPlayer(game.gameId, p2.playerId).size)
        assertEquals(6, engineRepo.countAssignedCardsForGame(game.gameId))
    }

    @Test
    fun ninetyBallGame_lifecycleAndIdempotentNumberCalling_workCorrectly() = runTest {
        val game = (engineRepo.createGame("UK 90-Ball", BingoFormat.BALL_90, maxCardsPerPlayer = 5) as EngineResult.Success).data

        // Calling before starting game is rejected
        val premature = engineRepo.callNumber()
        assertTrue(premature is EngineResult.Failure)
        assertEquals("GAME_NOT_ACTIVE", (premature as EngineResult.Failure).errorCode)

        // Start game
        val started = engineRepo.startOrResumeGame()
        assertTrue(started is EngineResult.Success)
        assertEquals(GameStatus.ACTIVE.name, (started as EngineResult.Success).data.game.status)

        // Manual call with idempotency key
        val call1 = engineRepo.callNumber(requestedNumber = 88, calledBy = CallSource.MANUAL, idempotencyKey = "req-001")
        assertTrue(call1 is EngineResult.Success)
        val firstOutcome = (call1 as EngineResult.Success).data
        assertEquals(88, firstOutcome.calledNumber.number)
        assertEquals("88", firstOutcome.calledNumber.callLabel)
        assertEquals(1, firstOutcome.totalCalled)
        assertEquals(89, firstOutcome.remainingCount)
        assertFalse(firstOutcome.idempotentReplay)

        // Replaying the same idempotency key returns identical record without creating a duplicate
        val replay = engineRepo.callNumber(requestedNumber = 88, calledBy = CallSource.MANUAL, idempotencyKey = "req-001")
        assertTrue(replay is EngineResult.Success)
        val replayOutcome = (replay as EngineResult.Success).data
        assertTrue(replayOutcome.idempotentReplay)
        assertEquals(firstOutcome.calledNumber.callId, replayOutcome.calledNumber.callId)
        assertEquals(1, engineRepo.getCallsForGame(game.gameId).size)

        // Duplicate number with a different key is rejected
        val duplicate = engineRepo.callNumber(requestedNumber = 88, idempotencyKey = "req-002")
        assertTrue(duplicate is EngineResult.Failure)
        assertEquals("NUMBER_ALREADY_CALLED", (duplicate as EngineResult.Failure).errorCode)

        // Out-of-range number rejected
        val outOfRange = engineRepo.callNumber(requestedNumber = 91)
        assertTrue(outOfRange is EngineResult.Failure)
        assertEquals("NUMBER_OUT_OF_RANGE", (outOfRange as EngineResult.Failure).errorCode)

        // Random call draws a different number
        val randomCall = engineRepo.callNumber(calledBy = CallSource.AUTO)
        assertTrue(randomCall is EngineResult.Success)
        assertEquals(2, (randomCall as EngineResult.Success).data.totalCalled)

        // Pause blocks calls; resume re-enables calls; finish closes game
        assertTrue(engineRepo.pauseGame() is EngineResult.Success)
        assertTrue(engineRepo.callNumber() is EngineResult.Failure)
        assertTrue(engineRepo.startOrResumeGame() is EngineResult.Success)
        assertTrue(engineRepo.callNumber() is EngineResult.Success)
        assertEquals(3, engineRepo.getCallsForGame(game.gameId).size)
        assertTrue(engineRepo.finishGame() is EngineResult.Success)
    }

    @Test
    fun migration1To2_preservesPhase1DataAndCreatesPhase2Tables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        // Create a real v1 database with Phase 1 schema & sample row
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `server_settings` (`id` INTEGER NOT NULL, `serverName` TEXT NOT NULL, `port` INTEGER NOT NULL, `adminPinHash` TEXT, `adminPinSalt` TEXT, `defaultBingoFormat` TEXT NOT NULL, `defaultMaxCardsPerPlayer` INTEGER NOT NULL, `tokenExpiryMinutes` INTEGER NOT NULL, `serverDesiredRunning` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("CREATE TABLE `games` (`gameId` TEXT NOT NULL, `gameCode` TEXT NOT NULL, `title` TEXT NOT NULL, `bingoFormat` TEXT NOT NULL, `maxCardsPerPlayer` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`gameId`))")
                        db.execSQL("CREATE UNIQUE INDEX `index_games_gameCode` ON `games` (`gameCode`)")
                        db.execSQL("CREATE INDEX `index_games_status` ON `games` (`status`)")
                        db.execSQL("CREATE TABLE `players` (`playerId` TEXT NOT NULL, `gameId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `normalizedName` TEXT NOT NULL, `connectionStatus` TEXT NOT NULL, `joinedAt` INTEGER NOT NULL, `lastSeenAt` INTEGER NOT NULL, `isRevoked` INTEGER NOT NULL, PRIMARY KEY(`playerId`), FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE INDEX `index_players_gameId` ON `players` (`gameId`)")
                        db.execSQL("CREATE UNIQUE INDEX `index_players_gameId_normalizedName` ON `players` (`gameId`, `normalizedName`)")
                        db.execSQL("CREATE TABLE `sessions` (`sessionId` TEXT NOT NULL, `tokenHash` TEXT NOT NULL, `role` TEXT NOT NULL, `playerId` TEXT, `gameId` TEXT, `issuedAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, `revokedAt` INTEGER, `lastActiveAt` INTEGER NOT NULL, `clientIp` TEXT, PRIMARY KEY(`sessionId`), FOREIGN KEY(`playerId`) REFERENCES `players`(`playerId`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`gameId`) REFERENCES `games`(`gameId`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                        db.execSQL("CREATE UNIQUE INDEX `index_sessions_tokenHash` ON `sessions` (`tokenHash`)")
                        db.execSQL("CREATE INDEX `index_sessions_playerId` ON `sessions` (`playerId`)")
                        db.execSQL("CREATE INDEX `index_sessions_gameId` ON `sessions` (`gameId`)")
                        db.execSQL("CREATE INDEX `index_sessions_role_revokedAt` ON `sessions` (`role`, `revokedAt`)")
                        db.execSQL("CREATE TABLE `audit_logs` (`logId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `actorType` TEXT NOT NULL, `actorId` TEXT, `action` TEXT NOT NULL, `targetType` TEXT, `targetId` TEXT, `details` TEXT NOT NULL, `clientIp` TEXT)")
                        db.execSQL("CREATE INDEX `index_audit_logs_timestamp` ON `audit_logs` (`timestamp`)")
                        db.execSQL("CREATE INDEX `index_audit_logs_actorType` ON `audit_logs` (`actorType`)")
                        db.execSQL("CREATE INDEX `index_audit_logs_action` ON `audit_logs` (`action`)")

                        db.execSQL("INSERT INTO games VALUES ('g-v1', 'OLD123', 'Legacy Lobby', 'BALL_75', 4, 'WAITING', 1000, 1000)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        openHelper.writableDatabase.close()

        // Re-open with Room v2 applying MIGRATION_1_2 (no destructive migration!)
        val migratedDb = Room.databaseBuilder(context, BingoServerDatabase::class.java, dbName)
            .addMigrations(*BingoServerDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        runTest {
            val preservedGame = migratedDb.gameDao().getById("g-v1")
            assertEquals("OLD123", preservedGame?.gameCode)
            assertEquals(0, migratedDb.bingoCardDao().countAssignedCardsForGame("g-v1"))
            assertEquals(0, migratedDb.calledNumberDao().getCallsForGame("g-v1").size)
            assertEquals(0, migratedDb.winnerRecordDao().getWinnersForGame("g-v1").size)
            val migratedEngine = BingoEngineRepository(migratedDb)
            val activePatterns = migratedEngine.getActivePatternsForGame("g-v1")
            assertEquals(1, activePatterns.size)
            assertEquals(PatternPresets.PRESET_75_ANY_LINE, activePatterns.first().patternId)
        }

        migratedDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun phase4WinnerDetectionAndAuditedOverride_preservesOriginalDetectionAndAuditTrail() = runTest {
        val game = (engineRepo.createGame("Finals 75", BingoFormat.BALL_75, maxCardsPerPlayer = 4) as EngineResult.Success).data
        val player = (serverRepo.joinOrReconnectPlayer("Nadia", game.gameCode, null, "192.168.1.33") as JoinResult.Success).player

        // Assign deterministic 75-ball card with known Four Corners: 1, 61, 5, 65
        val grid = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 65)
        )
        val card = (engineRepo.manualAssignCardToPlayer(player.playerId, 1, grid) as EngineResult.Success).data

        // Assign Four Corners pattern; verify cross-format 90-ball pattern is rejected
        val badPatternAssign = engineRepo.setGamePatterns(listOf(PatternPresets.PRESET_90_LINE_1))
        assertTrue(badPatternAssign is EngineResult.Failure)
        assertEquals("PATTERN_FORMAT_MISMATCH", (badPatternAssign as EngineResult.Failure).errorCode)

        val patternAssign = engineRepo.setGamePatterns(listOf(PatternPresets.PRESET_75_FOUR_CORNERS))
        assertTrue(patternAssign is EngineResult.Success)
        assertTrue(engineRepo.startOrResumeGame() is EngineResult.Success)

        // Call 3 corners -> near-bingo detected
        engineRepo.callNumber(1)
        engineRepo.callNumber(61)
        val thirdCall = (engineRepo.callNumber(5) as EngineResult.Success).data
        assertTrue(thirdCall.detectedWinners.isEmpty())
        assertEquals(1, thirdCall.nearBingoAlerts.size)
        assertEquals(65, thirdCall.nearBingoAlerts.first().missingNumber)

        // Call 4th corner -> winner automatically detected & persisted
        val fourthCall = (engineRepo.callNumber(65) as EngineResult.Success).data
        assertEquals(1, fourthCall.detectedWinners.size)
        val detected = fourthCall.detectedWinners.first()
        assertEquals(WinnerStatus.DETECTED.name, detected.status)
        assertEquals(card.cardId, detected.cardId)
        assertEquals(65, detected.winningNumber)
        val originalDetectedAt = detected.detectedAt

        // Disqualifying without a reason is rejected
        val missingReason = engineRepo.reviewWinner(detected.winnerId, WinnerStatus.DISQUALIFIED, "  ")
        assertTrue(missingReason is EngineResult.Failure)
        assertEquals("OVERRIDE_REASON_REQUIRED", (missingReason as EngineResult.Failure).errorCode)

        // Disqualify with recorded reason -> preserves original detectedAt, restores card to ACTIVE, keeps BINGO_DETECTED audit
        val dqOutcome = (engineRepo.reviewWinner(detected.winnerId, WinnerStatus.DISQUALIFIED, "Player stepped out before call") as EngineResult.Success).data
        assertEquals(WinnerStatus.DISQUALIFIED.name, dqOutcome.winner.status)
        assertEquals(originalDetectedAt, dqOutcome.winner.detectedAt)
        assertEquals("Player stepped out before call", dqOutcome.winner.overrideReason)

        val cardAfterDq = engineRepo.getCardsForPlayer(game.gameId, player.playerId).first()
        assertEquals(CardStatus.ACTIVE.name, cardAfterDq.cardStatus)

        val logs = database.auditLogDao().getRecentLogs(100)
        assertTrue(logs.any { it.action == "BINGO_DETECTED" && it.targetId == detected.winnerId })
        assertTrue(logs.any { it.action == "WINNER_DISQUALIFIED" && it.targetId == detected.winnerId && it.details.contains("Player stepped out before call") })
    }

    @Test
    fun persistentRoomCode_carriesActivePlayersAcrossGames_andRotateCodeRevokesSessions() = runTest {
        val game1 = (engineRepo.createGame("Round 1", BingoFormat.BALL_75, maxCardsPerPlayer = 4) as EngineResult.Success).data
        val roomCode = game1.gameCode

        val aliceJoin = serverRepo.joinOrReconnectPlayer("Alice", roomCode, null, "192.168.1.20") as JoinResult.Success
        serverRepo.joinOrReconnectPlayer("Bob", roomCode, null, "192.168.1.21") as JoinResult.Success
        engineRepo.autoAssignCardsToPlayer(aliceJoin.player.playerId, 2)

        // Create Game 2 keeping the same room code (default behavior)
        val game2 = (engineRepo.createGame("Round 2", BingoFormat.BALL_90, maxCardsPerPlayer = 4) as EngineResult.Success).data
        assertEquals(roomCode, game2.gameCode)

        // Historical Game 1 keeps its players/cards under an archived code for Game History & backup integrity
        val archivedGame1 = database.gameDao().getById(game1.gameId)
        assertEquals("$roomCode-R1", archivedGame1?.gameCode)
        assertEquals(2, engineRepo.getCardsForPlayer(game1.gameId, aliceJoin.player.playerId).size)

        // Alice and Bob are carried into Game 2 with zero old cards, and their existing tokens still authenticate
        val game2Players = database.playerDao().getPlayersForGame(game2.gameId)
        assertEquals(2, game2Players.size)
        val authAlice = serverRepo.authenticateToken(
            rawToken = aliceJoin.rawSessionToken,
            requiredRole = com.example.domain.model.SessionRole.PLAYER
        )
        assertTrue(authAlice != null)
        assertEquals(game2.gameId, authAlice!!.session.gameId)
        assertTrue(engineRepo.getCardsForPlayer(game2.gameId, authAlice.player!!.playerId).isEmpty())

        // Explicitly rotating code creates a brand-new code and revokes old player sessions
        val game3 = serverRepo.createNewLobbyGame(com.example.domain.model.ActorType.ADMIN, rotateCode = true)
        assertFalse(game3.gameCode == roomCode)
        assertTrue(database.playerDao().getPlayersForGame(game3.gameId).isEmpty())
        val revokedAuth = serverRepo.authenticateToken(
            rawToken = aliceJoin.rawSessionToken,
            requiredRole = com.example.domain.model.SessionRole.PLAYER
        )
        assertEquals(null, revokedAuth)
    }
}

