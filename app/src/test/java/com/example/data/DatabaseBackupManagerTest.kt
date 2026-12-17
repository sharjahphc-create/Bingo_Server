package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupCardDto
import com.example.data.backup.BackupGameDto
import com.example.data.backup.BackupValidationResult
import com.example.data.backup.BingoBackupArchive
import com.example.data.backup.BingoBackupPayload
import com.example.data.backup.DatabaseBackupManager
import com.example.data.backup.RestoreResult
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.AdminAuthResult
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.EngineResult
import com.example.data.repository.JoinResult
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.WinnerStatus
import com.example.engine.Bingo75CardGenerator
import com.example.engine.BingoCardSerializer
import com.example.engine.PatternPresets
import com.example.security.TokenGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseBackupManagerTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var serverRepo: BingoServerRepository
    private lateinit var engineRepo: BingoEngineRepository
    private lateinit var backupManager: DatabaseBackupManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        serverRepo = BingoServerRepository(database)
        engineRepo = BingoEngineRepository(database)
        backupManager = DatabaseBackupManager(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun exportAndRestoreRoundTrip_preservesAllGameDataExcludesSecretsAndPreservesHostPin() = runTest {
        // 1. Configure initial PIN, create game, custom pattern, players, cards, calls, winner & admin session
        assertTrue(serverRepo.configureInitialAdminPin("4321").isSuccess)
        val adminAuth = serverRepo.authenticateAdminPin("4321", "192.168.1.5")
        assertTrue(adminAuth is AdminAuthResult.Success)
        val adminToken = (adminAuth as AdminAuthResult.Success).rawSessionToken

        val created = engineRepo.createGame("Friday Hall Bingo", BingoFormat.BALL_75, maxCardsPerPlayer = 3)
        val game = (created as EngineResult.Success).data

        val customMask = List(5) { r -> List(5) { c -> if (r == 0 || r == 4) 1 else 0 } }
        val customPattern = (engineRepo.createCustom75Pattern("Top And Bottom", customMask) as EngineResult.Success).data
        assertTrue(engineRepo.setGamePatterns(listOf(PatternPresets.PRESET_75_ANY_LINE, customPattern.patternId)) is EngineResult.Success)

        val alice = (serverRepo.joinOrReconnectPlayer("Alice", game.gameCode, null, "192.168.1.10") as JoinResult.Success).player
        val bob = (serverRepo.joinOrReconnectPlayer("Bob", game.gameCode, null, "192.168.1.11") as JoinResult.Success).player
        serverRepo.markPlayerConnection(alice.playerId, ConnectionStatus.CONNECTED, "192.168.1.10")

        val customGrid = Bingo75CardGenerator.generateCard(Random(17)).grid
        val aliceCard = (engineRepo.manualAssignCardToPlayer(alice.playerId, 1, customGrid) as EngineResult.Success).data
        assertTrue(engineRepo.autoAssignCardsToPlayer(bob.playerId, 2) is EngineResult.Success)
        assertTrue(engineRepo.startOrResumeGame() is EngineResult.Success)

        // Call top row of Alice's card to trigger a winner
        val topRowNumbers = customGrid[0].filter { it > 0 }
        var detectedWinnerId: String? = null
        for (n in topRowNumbers) {
            val res = engineRepo.callNumber(requestedNumber = n, calledBy = CallSource.MANUAL)
            assertTrue(res is EngineResult.Success)
            val outcome = (res as EngineResult.Success).data
            if (outcome.detectedWinners.isNotEmpty()) {
                detectedWinnerId = outcome.detectedWinners.first().winnerId
            }
        }
        assertNotNull("Expected automatic winner detection", detectedWinnerId)
        assertTrue(engineRepo.reviewWinner(detectedWinnerId!!, WinnerStatus.CONFIRMED) is EngineResult.Success)

        // 2. Export backup and assert secrets are NEVER included
        val preExportSummary = backupManager.getDatabaseSummary()
        val exportedJson = backupManager.exportBackupJson()
        assertFalse("Export must never contain adminPinHash", exportedJson.contains("adminPinHash"))
        assertFalse("Export must never contain adminPinSalt", exportedJson.contains("adminPinSalt"))
        assertFalse("Export must never contain raw PIN", exportedJson.contains("\"4321\""))
        assertFalse("Export must never contain raw session token", exportedJson.contains(adminToken))
        assertFalse("Export must never contain hashed session token", exportedJson.contains(TokenGenerator.sha256Hex(adminToken)))
        assertFalse("Export must never contain sessions table", exportedJson.contains("\"sessions\""))

        // 3. Rotate host Admin PIN and overwrite DB with unrelated game before restoring
        assertTrue(serverRepo.updateAdminPin("4321", "9876").isSuccess)
        assertTrue(engineRepo.finishGame() is EngineResult.Success)
        assertTrue(engineRepo.createGame("Temporary Game", BingoFormat.BALL_90, maxCardsPerPlayer = 2) is EngineResult.Success)

        // 4. Restore from backup
        val restoreResult = backupManager.restoreFromBackupJson(exportedJson)
        assertTrue("Expected restore success, got $restoreResult", restoreResult is RestoreResult.Success)
        val summary = (restoreResult as RestoreResult.Success).summary
        assertEquals(preExportSummary.gameCount, summary.gameCount)
        assertEquals(2, summary.playerCount)
        assertEquals(3, summary.cardCount)
        assertEquals(topRowNumbers.size, summary.callCount)
        assertEquals(1, summary.customPatternCount)
        assertTrue(summary.winnerCount >= 1)

        // 5. Verify restored state, DISCONNECTED players, empty sessions, preserved new PIN, and audit trail
        val restoredGame = database.gameDao().getById(game.gameId)
        assertNotNull(restoredGame)
        assertEquals("Friday Hall Bingo", restoredGame!!.title)

        val restoredPlayers = database.playerDao().getPlayersForGame(game.gameId)
        assertEquals(2, restoredPlayers.size)
        assertTrue("All restored players must default to DISCONNECTED", restoredPlayers.all { it.connectionStatus == ConnectionStatus.DISCONNECTED.name })

        val restoredCards = database.bingoCardDao().getCardsForGame(game.gameId)
        assertEquals(3, restoredCards.size)
        assertEquals(aliceCard.cardId, restoredCards.first { it.cardNumber == 1 }.cardId)

        val restoredWinners = database.winnerRecordDao().getWinnersForGame(game.gameId)
        assertTrue(restoredWinners.any { it.winnerId == detectedWinnerId && it.status == WinnerStatus.CONFIRMED.name })

        val activeSessions = serverRepo.observeActiveSessions().first()
        assertTrue("All active sessions must be cleared after restore", activeSessions.isEmpty())

        // Host's rotated PIN ("9876") must remain intact; old PIN ("4321") must fail
        assertTrue(serverRepo.authenticateAdminPin("9876", "127.0.0.1") is AdminAuthResult.Success)
        assertTrue(serverRepo.authenticateAdminPin("4321", "127.0.0.1") is AdminAuthResult.Failure)

        val logs = database.auditLogDao().getRecentLogs(20)
        assertTrue(logs.any { it.action == "DATABASE_RESTORED" })
    }

    @Test
    fun restoreRejectsTamperedChecksumAndCorruptedJsonWithoutMutatingDatabase() = runTest {
        val game = (engineRepo.createGame("Original Unmodified Game", BingoFormat.BALL_75, 4) as EngineResult.Success).data
        serverRepo.joinOrReconnectPlayer("Sentinel", game.gameCode, null, "192.168.1.99")

        val validBackup = backupManager.exportBackupJson()
        val tamperedBackup = validBackup.replace("Original Unmodified Game", "Tampered Game Title")

        val tamperedResult = backupManager.restoreFromBackupJson(tamperedBackup)
        assertTrue(tamperedResult is RestoreResult.Failure)
        assertTrue((tamperedResult as RestoreResult.Failure).reason.contains("SHA-256"))

        val corruptResult = backupManager.restoreFromBackupJson("{ not valid json")
        assertTrue(corruptResult is RestoreResult.Failure)

        val emptyResult = backupManager.restoreFromBackupJson("   ")
        assertTrue(emptyResult is RestoreResult.Failure)

        // Database must remain completely untouched
        val currentGame = database.gameDao().getById(game.gameId)
        assertEquals("Original Unmodified Game", currentGame?.title)
        assertEquals(1, database.playerDao().getPlayersForGame(game.gameId).size)
    }

    @Test
    fun inspectRejectsBrokenReferentialIntegrityEvenWithValidChecksum() {
        val canonicalJson = Json { encodeDefaults = true; prettyPrint = false }
        val brokenPayload = BingoBackupPayload(
            games = listOf(
                BackupGameDto(
                    gameId = "g1",
                    gameCode = "ABC123",
                    title = "Integrity Test",
                    bingoFormat = BingoFormat.BALL_75.name,
                    maxCardsPerPlayer = 4,
                    status = "WAITING",
                    createdAt = 100L,
                    updatedAt = 100L
                )
            ),
            players = emptyList(),
            cards = listOf(
                BackupCardDto(
                    cardId = "c1",
                    gameId = "g1",
                    playerId = "nonexistent_player",
                    cardNumber = 1,
                    bingoFormat = BingoFormat.BALL_75.name,
                    cardNumbers = BingoCardSerializer.encodeGrid(Bingo75CardGenerator.generateCard(Random(1)).grid),
                    cardFingerprint = "fp1",
                    assignedAt = 100L,
                    cardStatus = "ACTIVE"
                )
            )
        )
        val validChecksum = TokenGenerator.sha256Hex(canonicalJson.encodeToString(brokenPayload))
        val archive = BingoBackupArchive(
            formatVersion = DatabaseBackupManager.CURRENT_FORMAT_VERSION,
            schemaVersion = DatabaseBackupManager.CURRENT_SCHEMA_VERSION,
            exportedAt = 200L,
            sha256Checksum = validChecksum,
            payload = brokenPayload
        )
        val raw = canonicalJson.encodeToString(archive)

        val result = backupManager.inspectBackupJson(raw)
        assertTrue("Orphan card must fail referential integrity check", result is BackupValidationResult.Invalid)
    }

    @Test
    fun faultRecovery_abruptRestartPreservesActiveGameStateAndResetsConnections() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "fault_recovery_test_${System.nanoTime()}.db"
        val dbFile: File = context.getDatabasePath(dbName)

        try {
            // Session 1: Create active game with connected players, cards, and calls, then abruptly close DB
            val db1 = Room.databaseBuilder(context, BingoServerDatabase::class.java, dbName)
                .allowMainThreadQueries()
                .build()
            val repo1 = BingoServerRepository(db1)
            val engine1 = BingoEngineRepository(db1)

            val game = (engine1.createGame("Mid-Game Crash Recovery", BingoFormat.BALL_75, 4) as EngineResult.Success).data
            val p1 = (repo1.joinOrReconnectPlayer("Maya", game.gameCode, null, "192.168.1.30") as JoinResult.Success).player
            repo1.markPlayerConnection(p1.playerId, ConnectionStatus.CONNECTED, "192.168.1.30")
            assertTrue(engine1.autoAssignCardsToPlayer(p1.playerId, 3) is EngineResult.Success)
            assertTrue(engine1.startOrResumeGame() is EngineResult.Success)
            assertTrue(engine1.callNumber(requestedNumber = 7, calledBy = CallSource.MANUAL) is EngineResult.Success)
            assertTrue(engine1.callNumber(requestedNumber = 22, calledBy = CallSource.MANUAL) is EngineResult.Success)
            assertTrue(engine1.callNumber(requestedNumber = 64, calledBy = CallSource.MANUAL) is EngineResult.Success)
            db1.close()

            // Session 2: Simulate process restart & recovery startup
            val db2 = Room.databaseBuilder(context, BingoServerDatabase::class.java, dbName)
                .allowMainThreadQueries()
                .build()
            val repo2 = BingoServerRepository(db2)
            val engine2 = BingoEngineRepository(db2)
            val backup2 = DatabaseBackupManager(db2)

            repo2.prepareServerStartup(recovered = true, port = 8080)

            val recoveredGame = repo2.ensureActiveLobbyGame()
            assertEquals(game.gameId, recoveredGame.gameId)
            assertEquals("ACTIVE", recoveredGame.status)

            val recoveredCalls = engine2.getCallsForGame(game.gameId)
            assertEquals(listOf(7, 22, 64), recoveredCalls.map { it.number })

            val recoveredCards = engine2.getCardsForGame(game.gameId)
            assertEquals(3, recoveredCards.size)

            val recoveredPlayers = repo2.getPlayersForCurrentGame()
            assertEquals(1, recoveredPlayers.size)
            assertEquals(ConnectionStatus.DISCONNECTED.name, recoveredPlayers.first().connectionStatus)

            val history = backup2.getGameHistory()
            assertEquals(1, history.size)
            assertEquals(3, history.first().calledCount)
            assertEquals(3, history.first().cardCount)

            val logs = db2.auditLogDao().getRecentLogs(10)
            assertTrue(logs.any { it.action == "SERVER_RECOVERED" })
            db2.close()
        } finally {
            dbFile.delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }
}
