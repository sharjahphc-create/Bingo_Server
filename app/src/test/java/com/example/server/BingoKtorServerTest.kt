package com.example.server

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.domain.model.ServerEventType
import com.example.security.RateLimiter
import com.example.server.protocol.AdminAssignCardsRequest
import com.example.server.protocol.AdminAssignCardsResponse
import com.example.server.protocol.AdminAuthRequest
import com.example.server.protocol.AdminAuthResponse
import com.example.server.protocol.AssignGamePatternsRequest
import com.example.server.protocol.CallNumberRequest
import com.example.server.protocol.CallNumberResponse
import com.example.server.protocol.CreateCustomPatternRequest
import com.example.server.protocol.CurrentGameResponse
import com.example.server.protocol.GamePatternsResponse
import com.example.server.protocol.GameTransitionResponse
import com.example.server.protocol.HealthResponse
import com.example.server.protocol.JoinPlayerRequest
import com.example.server.protocol.JoinPlayerResponse
import com.example.server.protocol.LiveMonitoringResponse
import com.example.server.protocol.MyCardsResponse
import com.example.server.protocol.PlayersListResponse
import com.example.server.protocol.ServerEventEnvelope
import com.example.data.repository.TvDisplaySettingsStore
import com.example.server.protocol.ServerInfoResponse
import com.example.server.protocol.TvDisplaySettingsDto
import com.example.server.protocol.TvDisplayStateResponse
import com.example.server.protocol.UpdateTvDisplaySettingsRequest
import com.example.server.protocol.WinnerOverrideRequest
import com.example.server.protocol.WinnerRecordDto
import com.example.server.protocol.WinnersListResponse
import com.example.server.protocol.WinningPatternDto
import com.example.engine.PatternPresets
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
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
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BingoKtorServerTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var repository: BingoServerRepository
    private lateinit var engineRepository: BingoEngineRepository
    private lateinit var webSocketHub: WebSocketHub
    private lateinit var rateLimiter: RateLimiter

    private val stubAssets = object : StaticWebAssetProvider {
        override fun readAsset(fileName: String): Pair<String, ContentType>? = when (fileName) {
            "index.html" -> "<!DOCTYPE html><html><body>Bingo Lobby</body></html>" to ContentType.Text.Html
            "styles.css" -> "body { margin: 0; }" to ContentType.Text.CSS
            "app.js" -> "console.log('ready');" to ContentType.Application.JavaScript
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
        webSocketHub = WebSocketHub(ServerJson)
        rateLimiter = RateLimiter()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun restEndpoints_andSecurityControls_workCorrectly() = testApplication {
        repository.configureInitialAdminPin("7391")
        repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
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

        // 1. Browser root and static assets with security headers + traversal protection
        val rootResp = client.get("/")
        assertEquals(HttpStatusCode.OK, rootResp.status)
        assertNotNull(rootResp.headers["Content-Security-Policy"])
        assertEquals("nosniff", rootResp.headers["X-Content-Type-Options"])

        val traversalResp = client.get("/assets/..%2F..%2Fsecret.txt")
        assertEquals(HttpStatusCode.NotFound, traversalResp.status)

        // 2. Public endpoints
        val health = client.get("/api/health").body<HealthResponse>()
        assertEquals("OK", health.status)

        val info = client.get("/api/server/info").body<ServerInfoResponse>()
        assertEquals(SERVER_CURRENT_PHASE, info.phase)

        val current = client.get("/api/game/current").body<CurrentGameResponse>()
        assertEquals(info.activeGameCode, current.gameCode)

        // 3. Unauthenticated /api/players rejected
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/players").status)

        // 4. Cross-origin join blocked
        val badOrigin = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Origin, "http://malicious.site")
            header(HttpHeaders.Host, "192.168.1.40:8080")
            setBody(JoinPlayerRequest(displayName = "Mallory"))
        }
        assertEquals(HttpStatusCode.Forbidden, badOrigin.status)

        // 5. Two separate players register cleanly
        val elena = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Elena", gameCode = current.gameCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        val marcus = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Marcus", gameCode = current.gameCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        // 6. Authenticated /api/players returns both registered players
        val playersList = client.get("/api/players") {
            header(HttpHeaders.Authorization, "Bearer ${elena.sessionToken}")
        }.body<PlayersListResponse>()
        assertEquals(2, playersList.totalRegistered)
        assertEquals(listOf("Elena", "Marcus"), playersList.players.map { it.displayName })

        // 7. Player token cannot invoke admin revocation endpoint
        val playerRevokeAttempt = client.post("/api/admin/sessions/${marcus.sessionId}/revoke") {
            header(HttpHeaders.Authorization, "Bearer ${elena.sessionToken}")
        }
        assertEquals(HttpStatusCode.Forbidden, playerRevokeAttempt.status)

        // 8. Admin PIN auth succeeds and can revoke player session
        val adminAuth = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "7391"))
        }.body<AdminAuthResponse>()

        val revokeResp = client.post("/api/admin/sessions/${elena.sessionId}/revoke") {
            header(HttpHeaders.Authorization, "Bearer ${adminAuth.sessionToken}")
        }
        assertEquals(HttpStatusCode.OK, revokeResp.status)

        assertEquals(
            HttpStatusCode.Unauthorized,
            client.get("/api/players") {
                header(HttpHeaders.Authorization, "Bearer ${elena.sessionToken}")
            }.status
        )

        // 9. Rate limiter triggers 429 on rapid failed admin PIN attempts
        repeat(4) {
            client.post("/api/admin/auth") {
                contentType(ContentType.Application.Json)
                setBody(AdminAuthRequest(pin = "0000"))
            }
        }
        val rateLimited = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "0000"))
        }
        assertEquals(HttpStatusCode.TooManyRequests, rateLimited.status)
    }

    @Test
    fun phase2Endpoints_cardsStartPauseAndIdempotentCall_workCorrectly() = testApplication {
        repository.configureInitialAdminPin("2468")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
        }

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Priya", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        // Assign 3 unique cards to Priya
        engineRepository.autoAssignCardsToPlayer(player.playerId, 3)

        // /api/cards/me rejects unauthenticated, returns all 3 cards for Priya
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/cards/me").status)
        val myCards = client.get("/api/cards/me") {
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
        }.body<MyCardsResponse>()
        assertEquals(3, myCards.assignedCount)
        assertEquals(listOf(1, 2, 3), myCards.cards.map { it.cardNumber })

        // Player cannot start game (403)
        val playerStart = client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
        }
        assertEquals(HttpStatusCode.Forbidden, playerStart.status)

        // Admin starts game
        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "2468"))
        }.body<AdminAuthResponse>()

        val started = client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<GameTransitionResponse>()
        assertEquals("ACTIVE", started.status)
        assertEquals("GAME_STARTED", started.eventType)

        // Admin calls number 12 with idempotency key
        val callResp1 = client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 12, idempotencyKey = "call-key-1"))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<CallNumberResponse>()
        assertEquals(12, callResp1.call.number)
        assertEquals("B-12", callResp1.call.callLabel)
        assertFalse(callResp1.idempotentReplay)

        // Idempotent retry returns same call with 200 OK
        val callReplay = client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 12, idempotencyKey = "call-key-1"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<CallNumberResponse>()
        assertTrue(callReplay.idempotentReplay)
        assertEquals(callResp1.call.callId, callReplay.call.callId)

        // /api/game/current exposes assigned cards & called history
        val currentGame = client.get("/api/game/current").body<CurrentGameResponse>()
        assertEquals(3, currentGame.totalAssignedCards)
        assertEquals(1, currentGame.calledCount)
        assertEquals(12, currentGame.lastCalledNumber)
        assertEquals("B-12", currentGame.lastCalledLabel)

        // Pause blocks subsequent number calls
        val paused = client.post("/api/game/pause") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.body<GameTransitionResponse>()
        assertEquals("PAUSED", paused.status)

        val callWhilePaused = client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 25))
        }
        assertEquals(HttpStatusCode.Conflict, callWhilePaused.status)
    }

    @Test
    fun webSockets_syncStateHeartbeatAndHandleDisconnect() = testApplication {
        repository.configureInitialAdminPin("1234")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val join = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Devon", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        client.webSocket("/ws/player?token=${join.sessionToken}") {
            val firstFrame = incoming.receive() as Frame.Text
            val syncEnvelope = ServerJson.decodeFromString<ServerEventEnvelope>(firstFrame.readText())
            assertEquals(ServerEventType.STATE_SYNC, syncEnvelope.eventType)
            assertEquals(game.gameId, syncEnvelope.gameId)

            send(Frame.Text("""{"type":"PING","clientTime":12345}"""))
            val secondFrame = incoming.receive() as Frame.Text
            val hbEnvelope = ServerJson.decodeFromString<ServerEventEnvelope>(secondFrame.readText())
            assertEquals(ServerEventType.HEARTBEAT, hbEnvelope.eventType)
        }

        delay(100)
        assertEquals(0, repository.countConnectedPlayers(game.gameId))
        assertEquals(1, repository.countRegisteredPlayers(game.gameId))

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "1234"))
        }.body<AdminAuthResponse>()

        var adminReceivedSync = false
        client.webSocket("/ws/admin?token=${admin.sessionToken}") {
            val frame = incoming.receive() as Frame.Text
            val envelope = ServerJson.decodeFromString<ServerEventEnvelope>(frame.readText())
            adminReceivedSync = envelope.eventType == ServerEventType.STATE_SYNC
        }
        assertTrue(adminReceivedSync)
    }

    @Test
    fun phase3PlayerExperience_liveCardPushNumberCallAndReconnectRecovery() = testApplication {
        repository.configureInitialAdminPin("8642")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "8642"))
        }.body<AdminAuthResponse>()

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Sora", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        // Player token is forbidden from invoking admin card assignment endpoint
        val unauthorizedAssign = client.post("/api/admin/cards/assign") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            setBody(AdminAssignCardsRequest(playerId = player.playerId, count = 2))
        }
        assertEquals(HttpStatusCode.Forbidden, unauthorizedAssign.status)

        var assignedCardIds = emptyList<String>()

        // Open player WebSocket and receive live card assignment, game start, and number call
        client.webSocket("/ws/player?token=${player.sessionToken}") {
            val initialSync = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.STATE_SYNC, initialSync.eventType)
            assertEquals(0, initialSync.payload["myAssignedCardCount"]?.jsonPrimitive?.int)

            // Admin assigns 3 unique cards while player is connected
            val assignResp = client.post("/api/admin/cards/assign") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(AdminAssignCardsRequest(playerId = player.playerId, count = 3))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<AdminAssignCardsResponse>()
            assertEquals(3, assignResp.newlyAssignedCount)
            assertEquals(3, assignResp.totalAssignedCount)

            val progressEvent = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.PLAYER_PROGRESS_UPDATED, progressEvent.eventType)
            assertEquals("CARDS_ASSIGNED", progressEvent.payload["reason"]?.jsonPrimitive?.content)
            assertEquals(3, progressEvent.payload["assignedCardCount"]?.jsonPrimitive?.int)

            // Player fetches all 3 assigned cards via /api/cards/me
            val cardsBeforeDisconnect = client.get("/api/cards/me") {
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            }.body<MyCardsResponse>()
            assertEquals(3, cardsBeforeDisconnect.assignedCount)
            assignedCardIds = cardsBeforeDisconnect.cards.map { it.cardId }

            // Admin starts game and calls number 14
            client.post("/api/game/start") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }

            val startedEvent = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.GAME_STARTED, startedEvent.eventType)

            client.post("/api/game/call") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(CallNumberRequest(number = 14, idempotencyKey = "p3-call-1"))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }

            val callEvent = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.NUMBER_CALLED, callEvent.eventType)
            assertEquals(14, callEvent.payload["number"]?.jsonPrimitive?.int)
            assertEquals("B-14", callEvent.payload["callLabel"]?.jsonPrimitive?.content)
        }

        // Player is now disconnected; admin calls number 47 while player is offline
        delay(80)
        client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 47, idempotencyKey = "p3-call-2"))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }

        // Player reconnects with existing reconnectToken and recovers all 3 cards + both called numbers
        val reconnected = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(reconnectToken = player.sessionToken))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<JoinPlayerResponse>()
        assertTrue(reconnected.reconnected)
        assertEquals(player.playerId, reconnected.playerId)

        client.webSocket("/ws/player?token=${reconnected.sessionToken}") {
            val recoverySync = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.STATE_SYNC, recoverySync.eventType)
            assertEquals("ACTIVE", recoverySync.payload["gameStatus"]?.jsonPrimitive?.content)
            assertEquals(3, recoverySync.payload["myAssignedCardCount"]?.jsonPrimitive?.int)
            assertEquals(2, recoverySync.payload["calledCount"]?.jsonPrimitive?.int)
            val syncedNumbers = recoverySync.payload["calledNumbers"]!!.jsonArray.map {
                it.jsonObject["number"]!!.jsonPrimitive.int
            }
            assertEquals(listOf(14, 47), syncedNumbers)
        }

        val recoveredCards = client.get("/api/cards/me") {
            header(HttpHeaders.Authorization, "Bearer ${reconnected.sessionToken}")
        }.body<MyCardsResponse>()
        assertEquals(3, recoveredCards.assignedCount)
        assertEquals(assignedCardIds, recoveredCards.cards.map { it.cardId })
    }

    @Test
    fun phase3BundledWebAssets_serveCleanlyAndRespectSecurityInvariants() = testApplication {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val realAssets = AndroidWebAssetProvider(context)

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = realAssets
            )
        }

        val client = createClient { }

        val htmlResp = client.get("/")
        assertEquals(HttpStatusCode.OK, htmlResp.status)
        val html = htmlResp.bodyAsText()
        assertTrue(html.contains("id=\"cards-stage\""))
        assertTrue(html.contains("id=\"card-selector-bar\""))
        assertTrue(html.contains("id=\"recent-calls-strip\""))
        assertTrue(html.contains("id=\"all-calls-drawer\""))
        assertTrue(html.contains("id=\"toast-stack\""))
        assertFalse("Offline bundle must not reference external HTTP URLs", html.contains("http://"))
        assertFalse("Offline bundle must not reference external HTTPS URLs", html.contains("https://"))

        val cssResp = client.get("/assets/styles.css")
        assertEquals(HttpStatusCode.OK, cssResp.status)
        assertTrue(cssResp.bodyAsText().contains(".grid-75-body"))
        assertTrue(cssResp.bodyAsText().contains(".grid-90-body"))

        val jsResp = client.get("/assets/app.js")
        assertEquals(HttpStatusCode.OK, jsResp.status)
        val js = jsResp.bodyAsText()
        assertFalse("Browser client must not use innerHTML", js.contains("innerHTML"))
        assertFalse("Browser client must not use outerHTML", js.contains("outerHTML"))
        assertFalse("Session tokens must never use localStorage", js.contains("localStorage"))
        assertFalse("Session tokens must never use sessionStorage", js.contains("sessionStorage"))
    }

    @Test
    fun phase4WinnerDetection_customPatternNearBingoAndAdminOverride() = testApplication {
        repository.configureInitialAdminPin("4321")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "4321"))
        }.body<AdminAuthResponse>()

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Taro", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        // Player token cannot create patterns or assign game patterns (403 Forbidden)
        val stampMask = List(5) { r -> List(5) { c -> if (r <= 1 && c <= 1) 1 else 0 } }
        val playerCreateAttempt = client.post("/api/admin/patterns") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            setBody(CreateCustomPatternRequest("Mini Stamp", "BALL_75", mask5x5 = stampMask))
        }
        assertEquals(HttpStatusCode.Forbidden, playerCreateAttempt.status)

        // Admin creates custom 75-Ball pattern and assigns BOTH Standard Line + custom pattern to game
        val customPattern = client.post("/api/admin/patterns") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CreateCustomPatternRequest("Mini Stamp", "BALL_75", mask5x5 = stampMask))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<WinningPatternDto>()
        assertFalse(customPattern.isPreset)

        val assignedPatterns = client.post("/api/admin/game/patterns") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(AssignGamePatternsRequest(listOf(PatternPresets.PRESET_75_ANY_LINE, customPattern.patternId)))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<GamePatternsResponse>()
        assertEquals(2, assignedPatterns.activePatternIds.size)

        // Assign deterministic card where top-left 2x2 is 1, 16, 2, 17
        val grid = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 65)
        )
        engineRepository.manualAssignCardToPlayer(player.playerId, 7, grid)

        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        var detectedWinnerId = ""
        client.webSocket("/ws/player?token=${player.sessionToken}") {
            // Initial STATE_SYNC includes activePatterns
            val sync = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.STATE_SYNC, sync.eventType)
            assertEquals(2, sync.payload["activePatterns"]!!.jsonArray.size)

            // Call 1, 16, 2 -> after 2, player is 1 away from Mini Stamp -> receives PLAYER_NEAR_BINGO
            for (n in listOf(1, 16, 2)) {
                client.post("/api/game/call") {
                    contentType(ContentType.Application.Json)
                    header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                    setBody(CallNumberRequest(number = n))
                }.also { assertEquals(HttpStatusCode.Created, it.status) }
                val callFrame = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                assertEquals(ServerEventType.NUMBER_CALLED, callFrame.eventType)
            }
            val nearFrame = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.PLAYER_NEAR_BINGO, nearFrame.eventType)
            assertEquals(17, nearFrame.payload["missingNumber"]?.jsonPrimitive?.int)
            assertEquals("Mini Stamp", nearFrame.payload["patternName"]?.jsonPrimitive?.content)

            // Call 17 -> completes Mini Stamp -> NUMBER_CALLED then BINGO_DETECTED
            client.post("/api/game/call") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(CallNumberRequest(number = 17))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }

            val call4 = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.NUMBER_CALLED, call4.eventType)
            val bingoFrame = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.BINGO_DETECTED, bingoFrame.eventType)
            assertEquals(7, bingoFrame.payload["cardNumber"]?.jsonPrimitive?.int)
            assertEquals("Mini Stamp", bingoFrame.payload["patternName"]?.jsonPrimitive?.content)
            detectedWinnerId = bingoFrame.payload["winnerId"]!!.jsonPrimitive.content

            // Player token forbidden from confirming winner
            val playerConfirmAttempt = client.post("/api/admin/winners/$detectedWinnerId/confirm") {
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            }
            assertEquals(HttpStatusCode.Forbidden, playerConfirmAttempt.status)

            // Admin confirms winner -> WINNER_DECLARED broadcast
            val confirmed = client.post("/api/admin/winners/$detectedWinnerId/confirm") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<WinnerRecordDto>()
            assertEquals("CONFIRMED", confirmed.status)
            assertEquals(4, confirmed.matchedCells.size)

            val declaredFrame = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.WINNER_DECLARED, declaredFrame.eventType)
            assertEquals("CONFIRMED", declaredFrame.payload["status"]?.jsonPrimitive?.content)

            // Admin disputes with mandatory reason -> WINNER_DISPUTED broadcast
            val disputed = client.post("/api/admin/winners/$detectedWinnerId/override") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(WinnerOverrideRequest(status = "DISPUTED", reason = "Rechecking card ticket"))
            }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<WinnerRecordDto>()
            assertEquals("DISPUTED", disputed.status)
            assertEquals("Rechecking card ticket", disputed.overrideReason)

            val disputedFrame = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.WINNER_DISPUTED, disputedFrame.eventType)
            assertEquals("DISPUTED", disputedFrame.payload["status"]?.jsonPrimitive?.content)
        }

        // GET /api/winners returns durable winner record
        val winnersResp = client.get("/api/winners").body<WinnersListResponse>()
        assertEquals(1, winnersResp.winners.size)
        assertEquals(detectedWinnerId, winnersResp.winners.first().winnerId)
        assertEquals("DISPUTED", winnersResp.winners.first().status)
    }

    @Test
    fun phase5LiveMonitoringAndTvDisplay_enforcesAdminRbacAndStreamsPublicTvEvents() = testApplication {
        repository.configureInitialAdminPin("5678")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest(pin = "5678"))
        }.body<AdminAuthResponse>()

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Elena", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        // Unauthenticated and player-role requests to /api/admin/monitoring are rejected
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/admin/monitoring").status)
        val playerMonitorAttempt = client.get("/api/admin/monitoring") {
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
        }
        assertEquals(HttpStatusCode.Forbidden, playerMonitorAttempt.status)

        // Set Four Corners pattern & assign 2 deterministic cards to Elena
        client.post("/api/admin/game/patterns") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(AssignGamePatternsRequest(listOf(PatternPresets.PRESET_75_FOUR_CORNERS)))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        val gridCard1 = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 65)
        ) // corners: 1, 61, 5, 65
        val gridCard2 = listOf(
            listOf(6, 21, 36, 51, 66),
            listOf(7, 22, 37, 52, 67),
            listOf(8, 23, 0, 53, 68),
            listOf(9, 24, 38, 54, 69),
            listOf(10, 25, 39, 55, 70)
        )
        engineRepository.manualAssignCardToPlayer(player.playerId, 1, gridCard1)
        engineRepository.manualAssignCardToPlayer(player.playerId, 2, gridCard2)

        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        // Open public read-only TV display WebSocket (/ws/tv)
        client.webSocket("/ws/tv") {
            val tvSync = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.STATE_SYNC, tvSync.eventType)
            assertEquals(2, tvSync.payload["totalAssignedCards"]?.jsonPrimitive?.int)
            assertEquals(1, tvSync.payload["registeredPlayers"]?.jsonPrimitive?.int)
            assertEquals("ACTIVE", tvSync.payload["gameStatus"]?.jsonPrimitive?.content)

            // Call 1, 61, 5 -> Card #1 becomes 1 away (needs 65)
            for (num in listOf(1, 61, 5)) {
                client.post("/api/game/call") {
                    contentType(ContentType.Application.Json)
                    header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                    setBody(CallNumberRequest(number = num))
                }.also { assertEquals(HttpStatusCode.Created, it.status) }

                val callEnv = ServerJson.decodeFromString<ServerEventEnvelope>(
                    (incoming.receive() as Frame.Text).readText()
                )
                assertEquals(ServerEventType.NUMBER_CALLED, callEnv.eventType)
                val tvNearEnv = ServerJson.decodeFromString<ServerEventEnvelope>(
                    (incoming.receive() as Frame.Text).readText()
                )
                assertEquals(ServerEventType.PLAYER_NEAR_BINGO, tvNearEnv.eventType)
                // TV payload must be privacy-safe aggregate count only (no missingNumber or playerDisplayName)
                assertTrue(tvNearEnv.payload["missingNumber"] == null)
                assertTrue(tvNearEnv.payload["playerDisplayName"] == null)
                if (num == 5) {
                    assertEquals(1, tvNearEnv.payload["nearBingoCount"]?.jsonPrimitive?.int)
                }
            }

            // Admin monitoring endpoint returns rich per-card telemetry for Elena
            val monitoring = client.get("/api/admin/monitoring") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<LiveMonitoringResponse>()

            assertEquals(1, monitoring.registeredPlayers)
            assertEquals(2, monitoring.assignedCards)
            assertEquals(1, monitoring.nearBingoCardCount)
            assertEquals(1, monitoring.players.size)
            val elenaSummary = monitoring.players.first()
            assertEquals(2, elenaSummary.cards.size)
            assertEquals(1, elenaSummary.cards[0].cardNumber)
            assertTrue(elenaSummary.cards[0].isNearBingo)
            assertEquals(listOf(65), elenaSummary.cards[0].missingNumbers)
            assertEquals(3, elenaSummary.cards[0].markedCount)
            assertEquals(2, elenaSummary.cards[1].cardNumber)
            assertEquals(4, elenaSummary.cards[1].remainingToWin)

            // Call 65 -> TV receives NUMBER_CALLED, BINGO_DETECTED, and updated nearBingoCount (0)
            client.post("/api/game/call") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(CallNumberRequest(number = 65))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }

            val call4 = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.NUMBER_CALLED, call4.eventType)
            val bingoEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.BINGO_DETECTED, bingoEnv.eventType)
            assertEquals("Elena", bingoEnv.payload["playerDisplayName"]?.jsonPrimitive?.content)
            val afterNear = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.PLAYER_NEAR_BINGO, afterNear.eventType)
            assertEquals(0, afterNear.payload["nearBingoCount"]?.jsonPrimitive?.int)
        }

        // Public TV HTTP state snapshot reflects all 4 calls and detected winner
        val tvState = client.get("/api/tv/state")
            .also { assertEquals(HttpStatusCode.OK, it.status) }
            .body<TvDisplayStateResponse>()
        assertEquals(4, tvState.calledCount)
        assertEquals("O-65", tvState.lastCalledLabel)
        assertEquals(1, tvState.winners.size)
        assertEquals("Elena", tvState.winners.first().playerDisplayName)
    }

    @Test
    fun phase5TvBundledWebAssets_serveCleanlyAndRespectSecurityInvariants() = testApplication {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val realAssets = AndroidWebAssetProvider(context)

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = realAssets
            )
        }

        val client = createClient { }

        val tvHtmlResp = client.get("/tv")
        assertEquals(HttpStatusCode.OK, tvHtmlResp.status)
        assertTrue(tvHtmlResp.headers["Content-Security-Policy"]?.contains("default-src 'self'") == true)
        val html = tvHtmlResp.bodyAsText()
        assertTrue(html.contains("id=\"tv-current-ball\""))
        assertTrue(html.contains("id=\"tv-master-board\""))
        assertTrue(html.contains("id=\"tv-winners-list\""))
        assertTrue(html.contains("id=\"tv-machine-canvas\""))
        assertTrue(html.contains("id=\"tv-tracker-list\""))
        assertTrue(html.contains("id=\"tv-celebration-overlay\""))
        assertTrue(html.contains("id=\"tv-one-away-banner\""))
        assertFalse("TV bundle must not reference external HTTP URLs", html.contains("http://"))
        assertFalse("TV bundle must not reference external HTTPS URLs", html.contains("https://"))

        val cssResp = client.get("/assets/tv.css")
        assertEquals(HttpStatusCode.OK, cssResp.status)
        assertTrue(cssResp.bodyAsText().contains(".tv-master-board"))

        val jsResp = client.get("/assets/tv.js")
        assertEquals(HttpStatusCode.OK, jsResp.status)
        val js = jsResp.bodyAsText()
        assertFalse("TV script must not use innerHTML", js.contains("innerHTML"))
        assertFalse("TV script must not use outerHTML", js.contains("outerHTML"))
        assertFalse("TV script must not use localStorage", js.contains("localStorage"))
        assertFalse("TV script must not use sessionStorage", js.contains("sessionStorage"))
        assertTrue("TV script should include continuous blower swirl", js.contains("tv-chute-shooting"))
        assertTrue("TV script should handle TV_SETTINGS_UPDATED", js.contains("TV_SETTINGS_UPDATED"))
        assertTrue("TV script should handle TV_TEST_EVENT", js.contains("TV_TEST_EVENT"))
        assertTrue("TV script should separate 90-ball formatting", js.contains("BALL_90"))
    }

    @Test
    fun persistentRoomCode_livePlayerSocketReceivesNewGameSyncAndStaysConnected() = testApplication {
        repository.configureInitialAdminPin("1357")
        val game1 = repository.ensureActiveLobbyGame()
        val roomCode = game1.gameCode

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Maya", gameCode = roomCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        engineRepository.autoAssignCardsToPlayer(player.playerId, 1)

        client.webSocket("/ws/player?token=${player.sessionToken}") {
            val initialSync = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.STATE_SYNC, initialSync.eventType)
            assertEquals(game1.gameId, initialSync.gameId)
            assertEquals(1, initialSync.payload["myAssignedCardCount"]?.jsonPrimitive?.int)

            // Host creates Round 2 while keeping the same room code
            val game2 = (engineRepository.createGame("Round 2", com.example.domain.model.BingoFormat.BALL_75, 4)
                as com.example.data.repository.EngineResult.Success).data
            assertEquals(roomCode, game2.gameCode)

            BingoEventBroadcaster.broadcastNewGameSync(
                webSocketHub = webSocketHub,
                repository = repository,
                engineRepository = engineRepository,
                newGame = game2
            )

            val rolloverSync = ServerJson.decodeFromString<ServerEventEnvelope>(
                (incoming.receive() as Frame.Text).readText()
            )
            assertEquals(ServerEventType.STATE_SYNC, rolloverSync.eventType)
            assertEquals(game2.gameId, rolloverSync.gameId)
            assertEquals(roomCode, rolloverSync.payload["gameCode"]?.jsonPrimitive?.content)
            assertEquals(0, rolloverSync.payload["myAssignedCardCount"]?.jsonPrimitive?.int)

            // Assign a card in Game 2 to carried-over player and verify /api/cards/me works with original token
            val newPlayerId = rolloverSync.payload["selfPlayerId"]!!.jsonPrimitive.content
            engineRepository.autoAssignCardsToPlayer(newPlayerId, 2)
            val cardsGame2 = client.get("/api/cards/me") {
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<MyCardsResponse>()
            assertEquals(2, cardsGame2.assignedCount)
        }
    }

    @Test
    fun showtimeTvSettings_rbacValidationAndMidGameUpdatesPreserveGameState() = testApplication {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("bingo_tv_display_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val settingsStore = TvDisplaySettingsStore(context)

        repository.configureInitialAdminPin("2468")
        val game = repository.ensureActiveLobbyGame()

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<AdminAuthResponse>()

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Aria", gameCode = game.gameCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        // Unauthenticated and player roles must be rejected
        client.get("/api/admin/tv/settings").also { assertEquals(HttpStatusCode.Unauthorized, it.status) }
        client.post("/api/admin/tv/settings") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            setBody(UpdateTvDisplaySettingsRequest(mode = "CLASSIC"))
        }.also { assertEquals(HttpStatusCode.Forbidden, it.status) }

        // Invalid display mode must fail validation
        client.post("/api/admin/tv/settings") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(UpdateTvDisplaySettingsRequest(mode = "TURBO_FAKE_MODE"))
        }.also { assertEquals(HttpStatusCode.BadRequest, it.status) }

        // Start game and call 1 number before switching display mode mid-game
        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }
        client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 14))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }

        client.webSocket("/ws/tv") {
            val sync = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.STATE_SYNC, sync.eventType)

            val updated = client.post("/api/admin/tv/settings") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(
                    UpdateTvDisplaySettingsRequest(
                        mode = "CLASSIC",
                        animationDurationMs = 2500,
                        backgroundMusicEnabled = true,
                        maxRemainingThreshold = 2
                    )
                )
            }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<TvDisplaySettingsDto>()

            assertEquals("CLASSIC", updated.mode)
            assertEquals(2500, updated.animationDurationMs)
            assertTrue(updated.backgroundMusicEnabled)
            assertEquals(2, updated.maxRemainingThreshold)

            val settingsEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.TV_SETTINGS_UPDATED, settingsEnv.eventType)
            assertEquals("CLASSIC", settingsEnv.payload["mode"]?.jsonPrimitive?.content)

            val progressEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.PLAYER_PROGRESS_UPDATED, progressEnv.eventType)
        }

        // Switching mode mid-game must preserve active game status and called numbers
        val tvState = client.get("/api/tv/state")
            .also { assertEquals(HttpStatusCode.OK, it.status) }
            .body<TvDisplayStateResponse>()
        assertEquals("ACTIVE", tvState.gameStatus)
        assertEquals(1, tvState.calledCount)
        assertEquals(14, tvState.lastCalledNumber)
        assertEquals("CLASSIC", tvState.displaySettings.mode)
        assertTrue(tvState.displaySettings.backgroundMusicEnabled)
    }

    @Test
    fun showtimeTestEventsAndMultipleWinners_streamAccuratelyWithoutMutatingGameState() = testApplication {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("bingo_tv_display_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val settingsStore = TvDisplaySettingsStore(context)

        repository.configureInitialAdminPin("2468")
        val game = repository.ensureActiveLobbyGame()
        engineRepository.setGamePatterns(listOf(PatternPresets.PRESET_75_FOUR_CORNERS))

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<AdminAuthResponse>()

        val p1 = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "John", gameCode = game.gameCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        val p2 = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Maria", gameCode = game.gameCode))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<JoinPlayerResponse>()

        val gridJohn = listOf(
            listOf(1, 16, 31, 46, 61),
            listOf(2, 17, 32, 47, 62),
            listOf(3, 18, 0, 48, 63),
            listOf(4, 19, 34, 49, 64),
            listOf(5, 20, 35, 50, 71)
        )
        val gridMaria = listOf(
            listOf(1, 21, 36, 51, 61),
            listOf(6, 22, 37, 52, 66),
            listOf(7, 23, 0, 53, 67),
            listOf(8, 24, 38, 54, 68),
            listOf(5, 25, 39, 55, 71)
        )
        engineRepository.manualAssignCardToPlayer(p1.playerId, 3, gridJohn)
        engineRepository.manualAssignCardToPlayer(p2.playerId, 8, gridMaria)

        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        client.webSocket("/ws/tv") {
            ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText()) // STATE_SYNC

            // Test animation & announcement MUST broadcast preview events without mutating called numbers
            client.post("/api/admin/tv/test-animation") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }
            val testAnimEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.TV_TEST_EVENT, testAnimEnv.eventType)
            assertEquals("TEST_ANIMATION", testAnimEnv.payload["kind"]?.jsonPrimitive?.content)

            client.post("/api/admin/tv/test-announcement") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }
            val testAudioEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.TV_TEST_EVENT, testAudioEnv.eventType)
            assertEquals("TEST_ANNOUNCEMENT", testAudioEnv.payload["kind"]?.jsonPrimitive?.content)

            val preCallState = client.get("/api/tv/state").body<TvDisplayStateResponse>()
            assertEquals(0, preCallState.calledCount)
            assertTrue(preCallState.winners.isEmpty())

            // Call 1, 61, 5 -> both John #003 and Maria #008 become 1 away needing O-71
            for (n in listOf(1, 61, 5)) {
                client.post("/api/game/call") {
                    contentType(ContentType.Application.Json)
                    header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                    setBody(CallNumberRequest(number = n))
                }.also { assertEquals(HttpStatusCode.Created, it.status) }

                val numEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                assertEquals(ServerEventType.NUMBER_CALLED, numEnv.eventType)
                if (n == 5) {
                    val tracker = numEnv.payload["trackerEntries"]?.jsonArray
                    assertNotNull(tracker)
                    assertEquals(2, tracker!!.size)
                    assertTrue(tracker.all { it.jsonObject["isOneAway"]?.jsonPrimitive?.content == "true" })
                    assertTrue(tracker.all { it.jsonObject["neededLabels"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content == "O-71" })
                }
                val nearEnv = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                assertEquals(ServerEventType.PLAYER_NEAR_BINGO, nearEnv.eventType)
            }

            // Call O-71 -> simultaneous multi-winner detection!
            client.post("/api/game/call") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(CallNumberRequest(number = 71))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }

            val finalCall = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.NUMBER_CALLED, finalCall.eventType)

            val win1 = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            val win2 = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.BINGO_DETECTED, win1.eventType)
            assertEquals(ServerEventType.BINGO_DETECTED, win2.eventType)
            val winnerNames = setOf(
                win1.payload["playerDisplayName"]?.jsonPrimitive?.content,
                win2.payload["playerDisplayName"]?.jsonPrimitive?.content
            )
            assertEquals(setOf("John", "Maria"), winnerNames)

            val finalNear = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.PLAYER_NEAR_BINGO, finalNear.eventType)
            assertEquals(0, finalNear.payload["nearBingoCount"]?.jsonPrimitive?.int)
        }

        val finalState = client.get("/api/tv/state").body<TvDisplayStateResponse>()
        assertEquals(2, finalState.winners.size)
        assertEquals("O-71", finalState.lastCalledLabel)
    }
}

