package com.example.server

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.DatabaseBackupManager
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.EngineResult
import com.example.data.repository.JoinResult
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.engine.LiveMonitoringEngine
import com.example.security.RateLimiter
import com.example.server.protocol.AdminAuthRequest
import com.example.server.protocol.AdminAuthResponse
import com.example.server.protocol.DatabaseSummaryResponse
import com.example.server.protocol.GameHistoryResponse
import com.example.server.protocol.JoinPlayerRequest
import com.example.server.protocol.JoinPlayerResponse
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoadAndHardeningTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var repository: BingoServerRepository
    private lateinit var engineRepository: BingoEngineRepository
    private lateinit var backupManager: DatabaseBackupManager
    private lateinit var webSocketHub: WebSocketHub
    private lateinit var rateLimiter: RateLimiter

    private val stubAssets = object : StaticWebAssetProvider {
        override fun readAsset(fileName: String): Pair<String, ContentType>? = when (fileName) {
            "index.html" -> "<!DOCTYPE html><html><body>Bingo</body></html>" to ContentType.Text.Html
            "styles.css" -> "body {}" to ContentType.Text.CSS
            "app.js" -> "console.log('ok');" to ContentType.Application.JavaScript
            else -> null
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BingoServerRepository(database)
        engineRepository = BingoEngineRepository(database)
        backupManager = DatabaseBackupManager(database)
        webSocketHub = WebSocketHub(ServerJson)
        rateLimiter = RateLimiter()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun loadTest_thirtyPlayersWithFiveCardsEach_evaluates150UniqueCardsAccuratelyAndFast() = runTest {
        val created = engineRepository.createGame("Community Hall Load Test", BingoFormat.BALL_75, maxCardsPerPlayer = 5)
        val game = (created as EngineResult.Success).data

        // Register 30 players and auto-assign 5 unique cards to each (150 total cards)
        val playerCount = 30
        val cardsPerPlayer = 5
        for (i in 1..playerCount) {
            val joinRes = repository.joinOrReconnectPlayer(
                displayNameRaw = "Player %02d".format(i),
                gameCodeRaw = game.gameCode,
                reconnectToken = null,
                clientIp = "192.168.1.${100 + i}"
            )
            assertTrue("Join failed for player $i: $joinRes", joinRes is JoinResult.Success)
        }

        val assignStartMs = System.currentTimeMillis()
        val bulkAssign = engineRepository.autoAssignCardsToAllPlayers(cardsPerPlayer)
        assertTrue(bulkAssign is EngineResult.Success)
        assertEquals(playerCount * cardsPerPlayer, (bulkAssign as EngineResult.Success).data)

        val allCards = engineRepository.getCardsForGame(game.gameId)
        assertEquals(150, allCards.size)
        assertEquals(150, allCards.map { it.cardNumber }.toSet().size)
        assertEquals(150, allCards.map { it.cardFingerprint }.toSet().size)

        assertTrue(engineRepository.startOrResumeGame() is EngineResult.Success)

        // Call 30 unique random numbers and compute live monitoring snapshot across all 150 cards
        val calledNumbers = mutableSetOf<Int>()
        val players = repository.getPlayersForCurrentGame()
        val activePatterns = engineRepository.getActivePatternsForGame(game.gameId)

        var totalWinsDetected = 0
        repeat(30) {
            val res = engineRepository.callNumber(requestedNumber = null, calledBy = CallSource.AUTO)
            assertTrue(res is EngineResult.Success)
            val outcome = (res as EngineResult.Success).data
            assertTrue("Duplicate called number detected!", calledNumbers.add(outcome.calledNumber.number))
            totalWinsDetected += outcome.detectedWinners.size
        }

        val winners = engineRepository.getWinnersForGame(game.gameId)
        assertEquals(totalWinsDetected, winners.size)

        val snapshot = LiveMonitoringEngine.computeSnapshot(
            players = players,
            cards = allCards,
            calledNumbers = calledNumbers,
            activePatterns = activePatterns,
            winners = winners
        )
        val elapsedMs = System.currentTimeMillis() - assignStartMs

        assertEquals(30, snapshot.registeredPlayers)
        assertEquals(150, snapshot.assignedCards)
        assertEquals(30, snapshot.playerSummaries.size)
        assertTrue("Each player must show 5 assigned cards", snapshot.playerSummaries.all { it.assignedCardCount == 5 })
        assertTrue("150-card assignment + 30 calls + monitoring should stay fast (was ${elapsedMs}ms)", elapsedMs < 15_000L)
    }

    @Test
    fun securityHardening_phase6AdminEndpointsEnforceAuthOriginAndRejectMalformedOrTraversalInputs() = testApplication {
        repository.configureInitialAdminPin("2468")
        val game = (engineRepository.createGame("Security Audit Game", BingoFormat.BALL_75, 4) as EngineResult.Success).data

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                backupManager = backupManager,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) {
                json(ServerJson)
            }
        }

        // 1. Unauthenticated requests to Phase 6 admin endpoints -> 401
        val unauthSummary = client.get("/api/admin/backup/summary")
        assertEquals(HttpStatusCode.Unauthorized, unauthSummary.status)
        assertEquals("nosniff", unauthSummary.headers["X-Content-Type-Options"])
        assertEquals("DENY", unauthSummary.headers["X-Frame-Options"])

        val unauthHistory = client.get("/api/admin/games/history")
        assertEquals(HttpStatusCode.Unauthorized, unauthHistory.status)

        // 2. Player token attempting Phase 6 admin endpoints -> 403 Forbidden
        val joinResp = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Regular Player", gameCode = game.gameCode))
        }
        assertEquals(HttpStatusCode.Created, joinResp.status)
        val playerSession = joinResp.body<JoinPlayerResponse>()

        val playerSummary = client.get("/api/admin/backup/summary") {
            header(HttpHeaders.Authorization, "Bearer ${playerSession.sessionToken}")
        }
        assertEquals(HttpStatusCode.Forbidden, playerSummary.status)

        val playerHistory = client.get("/api/admin/games/history") {
            header(HttpHeaders.Authorization, "Bearer ${playerSession.sessionToken}")
        }
        assertEquals(HttpStatusCode.Forbidden, playerHistory.status)

        // 3. Authenticate Admin and verify cross-origin rejection + valid 200 responses
        val adminResp = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "2468"))
        }
        assertEquals(HttpStatusCode.OK, adminResp.status)
        val adminToken = adminResp.body<AdminAuthResponse>().sessionToken

        val badOrigin = client.get("/api/admin/backup/summary") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
            header(HttpHeaders.Origin, "http://evil.attacker.invalid")
        }
        assertEquals(HttpStatusCode.Forbidden, badOrigin.status)

        val summaryResp = client.get("/api/admin/backup/summary") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
        }
        assertEquals(HttpStatusCode.OK, summaryResp.status)
        val summary = summaryResp.body<DatabaseSummaryResponse>()
        assertEquals(3, summary.schemaVersion)
        assertEquals(SERVER_CURRENT_PHASE, summary.phase)
        assertEquals(1, summary.gameCount)
        assertEquals(1, summary.playerCount)

        val historyResp = client.get("/api/admin/games/history") {
            header(HttpHeaders.Authorization, "Bearer $adminToken")
        }
        assertEquals(HttpStatusCode.OK, historyResp.status)
        val history = historyResp.body<GameHistoryResponse>()
        assertEquals(1, history.totalGames)
        assertEquals("Security Audit Game", history.games.first().title)
        assertEquals(1, history.games.first().playerCount)

        // 4. Malformed JSON payloads return 400 Bad Request cleanly
        val malformedJoin = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody("{ broken json")
        }
        assertEquals(HttpStatusCode.BadRequest, malformedJoin.status)

        val malformedAdmin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody("{ invalid")
        }
        assertEquals(HttpStatusCode.BadRequest, malformedAdmin.status)

        // 5. Path traversal & unknown static assets return 404
        assertEquals(HttpStatusCode.NotFound, client.get("/assets/..%2FAndroidManifest.xml").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/assets/secret.txt").status)
    }
}
