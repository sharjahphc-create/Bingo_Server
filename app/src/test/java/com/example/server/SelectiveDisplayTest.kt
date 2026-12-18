package com.example.server

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.DisplayManagementRepository
import com.example.data.repository.TvDisplaySettingsStore
import com.example.domain.model.BingoFormat
import com.example.domain.model.BuiltInDisplayLayouts
import com.example.domain.model.DisplayDeviceType
import com.example.domain.model.SelectiveDisplayMode
import com.example.domain.model.ServerEventType
import com.example.engine.PatternPresets
import com.example.security.RateLimiter
import com.example.server.protocol.AdminAuthRequest
import com.example.server.protocol.AdminAuthResponse
import com.example.server.protocol.CallNumberRequest
import com.example.server.protocol.CreatePreconfiguredDisplayRequest
import com.example.server.protocol.CustomLayoutConfigDto
import com.example.server.protocol.DisplayComponentConfigDto
import com.example.server.protocol.DisplayDeviceDto
import com.example.server.protocol.DisplayHeartbeatRequest
import com.example.server.protocol.DisplayLayoutDto
import com.example.server.protocol.DisplayLayoutsListResponse
import com.example.server.protocol.DisplaysListResponse
import com.example.server.protocol.JoinPlayerRequest
import com.example.server.protocol.JoinPlayerResponse
import com.example.server.protocol.RegisterDisplayRequest
import com.example.server.protocol.RegisterDisplayResponse
import com.example.server.protocol.SaveDisplayLayoutRequest
import com.example.server.protocol.SelectiveDisplayStateResponse
import com.example.server.protocol.ServerEventEnvelope
import com.example.server.protocol.UpdateDisplayLayoutRequest
import com.example.server.protocol.UpdateDisplayModeRequest
import com.example.server.protocol.UpdatePerDisplaySettingsRequest
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SelectiveDisplayTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var repository: BingoServerRepository
    private lateinit var engineRepository: BingoEngineRepository
    private lateinit var displayRepository: DisplayManagementRepository
    private lateinit var webSocketHub: WebSocketHub
    private lateinit var rateLimiter: RateLimiter

    private val stubAssets = object : StaticWebAssetProvider {
        override fun readAsset(fileName: String): Pair<String, ContentType>? = when (fileName) {
            "index.html" -> "<!DOCTYPE html><html><body>Lobby</body></html>" to ContentType.Text.Html
            "styles.css" -> "body{margin:0}" to ContentType.Text.CSS
            "app.js" -> "console.log('app');" to ContentType.Application.JavaScript
            else -> null
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("bingo_tv_display_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BingoServerRepository(database)
        engineRepository = BingoEngineRepository(database)
        displayRepository = DisplayManagementRepository(database)
        webSocketHub = WebSocketHub(ServerJson)
        rateLimiter = RateLimiter()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun multiTvIndependentModes_and90BallTrackerSorting_workSimultaneously() = testApplication {
        repository.configureInitialAdminPin("2468")
        val game = repository.ensureActiveLobbyGame()
        val settingsStore = TvDisplaySettingsStore(ApplicationProvider.getApplicationContext())

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore,
                displayRepository = displayRepository
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<AdminAuthResponse>()

        // Register 4 displays independently
        val tv1 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "TV 1", preferredMode = "BINGO_SHOWTIME"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<RegisterDisplayResponse>()

        val tv2 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "TV 2", preferredMode = "BINGO_NUMBER_BOARD"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<RegisterDisplayResponse>()

        val tv3 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "TV 3", preferredMode = "NUMBERS_NEEDED_TO_WIN"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<RegisterDisplayResponse>()

        val tv4 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "TV 4", preferredMode = "WINNER_DISPLAY"))
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<RegisterDisplayResponse>()

        assertEquals("BINGO_SHOWTIME", tv1.selectedMode)
        assertEquals("BINGO_NUMBER_BOARD", tv2.selectedMode)
        assertEquals("NUMBERS_NEEDED_TO_WIN", tv3.selectedMode)
        assertEquals("WINNER_DISPLAY", tv4.selectedMode)

        // Create a 90-ball game with 2 players to test tracker sorting and 90-ball format rendering payload
        val game90 = (engineRepository.createGame(
            titleRaw = "90-Ball Championship",
            bingoFormat = BingoFormat.BALL_90,
            maxCardsPerPlayer = 4
        ) as com.example.data.repository.EngineResult.Success).data
        engineRepository.setGamePatterns(listOf(PatternPresets.PRESET_90_LINE_1))

        val p1 = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Carlos", gameCode = game90.gameCode))
        }.body<JoinPlayerResponse>()
        val p2 = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Nina", gameCode = game90.gameCode))
        }.body<JoinPlayerResponse>()

        // Row 0 on Carlos #1: 5, 12, 33, 52, 81 (valid ascending columns)
        val gridCarlos = listOf(
            listOf(5, 12, 0, 33, 0, 52, 0, 0, 81),
            listOf(0, 18, 24, 0, 41, 0, 63, 74, 0),
            listOf(8, 0, 29, 39, 0, 58, 0, 79, 0)
        )
        // Row 0 on Nina #2: 5, 12, 44, 66, 88 (valid ascending columns)
        val gridNina = listOf(
            listOf(5, 12, 0, 0, 44, 0, 66, 0, 88),
            listOf(0, 19, 21, 35, 0, 55, 0, 72, 0),
            listOf(9, 0, 26, 38, 0, 59, 0, 78, 0)
        )
        assertTrue(
            engineRepository.manualAssignCardToPlayer(p1.playerId, 1, gridCarlos)
                is com.example.data.repository.EngineResult.Success
        )
        assertTrue(
            engineRepository.manualAssignCardToPlayer(p2.playerId, 2, gridNina)
                is com.example.data.repository.EngineResult.Success
        )

        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        // Call 5, 12, 33, 52 -> Carlos is 1 away (needs 81), Nina is 3 away (needs 44, 66, 88)
        for (n in listOf(5, 12, 33, 52)) {
            client.post("/api/game/call") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                setBody(CallNumberRequest(number = n))
            }.also { assertEquals(HttpStatusCode.Created, it.status) }
        }

        val stateTv3 = client.get("/api/displays/${tv3.displayId}/state")
            .also { assertEquals(HttpStatusCode.OK, it.status) }
            .body<SelectiveDisplayStateResponse>()

        assertEquals("NUMBERS_NEEDED_TO_WIN", stateTv3.selectedMode)
        assertEquals("BALL_90", stateTv3.bingoFormat)
        assertEquals(4, stateTv3.calledCount)
        assertEquals(2, stateTv3.trackerEntries.size)
        // Sorted ascending by remainingCount
        assertEquals("Carlos", stateTv3.trackerEntries[0].playerDisplayName)
        assertEquals(1, stateTv3.trackerEntries[0].remainingCount)
        assertEquals(listOf("81"), stateTv3.trackerEntries[0].neededLabels)
        assertTrue(stateTv3.trackerEntries[0].isOneAway)
        assertEquals("Nina", stateTv3.trackerEntries[1].playerDisplayName)
        assertEquals(3, stateTv3.trackerEntries[1].remainingCount)

        // Call 81 -> Carlos wins 1 Line; verify TV 4 (Winner Display) sees winner while TV 1 & TV 2 stay independent
        client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 81))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }

        val stateTv4 = client.get("/api/displays/${tv4.displayId}/state").body<SelectiveDisplayStateResponse>()
        assertEquals("WINNER_DISPLAY", stateTv4.selectedMode)
        assertEquals(1, stateTv4.winners.size)
        assertEquals("Carlos", stateTv4.winners[0].playerDisplayName)
        assertEquals(81, stateTv4.winners[0].winningNumber)

        val listResp = client.get("/api/displays") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.body<DisplaysListResponse>()
        assertEquals(4, listResp.displays.size)
        assertEquals(
            setOf("BINGO_SHOWTIME", "BINGO_NUMBER_BOARD", "NUMBERS_NEEDED_TO_WIN", "WINNER_DISPLAY"),
            listResp.displays.map { it.selectedMode }.toSet()
        )
        assertEquals(game.gameCode, game90.gameCode)
    }

    @Test
    fun dynamicMidGameModeSwitch_targetsOnlySelectedTvAndPreservesGameState() = testApplication {
        repository.configureInitialAdminPin("2468")
        repository.ensureActiveLobbyGame()
        val settingsStore = TvDisplaySettingsStore(ApplicationProvider.getApplicationContext())

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore,
                displayRepository = displayRepository
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.body<AdminAuthResponse>()

        val tv1 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "Front TV", preferredMode = "BINGO_SHOWTIME"))
        }.body<RegisterDisplayResponse>()

        val tv2 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "Side TV", preferredMode = "BINGO_NUMBER_BOARD"))
        }.body<RegisterDisplayResponse>()

        client.post("/api/game/start") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        client.post("/api/game/call") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(CallNumberRequest(number = 14))
        }.also { assertEquals(HttpStatusCode.Created, it.status) }

        coroutineScope {
            val tv1Job = async {
                val received = mutableListOf<ServerEventEnvelope>()
                client.webSocket("/ws/tv?displayId=${tv1.displayId}&displayToken=${tv1.displayToken}") {
                    // Initial STATE_SYNC
                    received += ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                    // Switch TV 1 mid-game + update TV 1 settings
                    client.put("/api/displays/${tv1.displayId}/mode") {
                        contentType(ContentType.Application.Json)
                        header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                        setBody(UpdateDisplayModeRequest(mode = "RECENT_NUMBERS"))
                    }.also { assertEquals(HttpStatusCode.OK, it.status) }

                    client.put("/api/displays/${tv1.displayId}/settings") {
                        contentType(ContentType.Application.Json)
                        header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
                        setBody(UpdatePerDisplaySettingsRequest(recentNumbersCount = 5, backgroundMusicEnabled = true))
                    }.also { assertEquals(HttpStatusCode.OK, it.status) }

                    withTimeout(4000) {
                        repeat(4) {
                            received += ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                        }
                    }
                }
                received
            }

            val tv2Job = async {
                val received = mutableListOf<ServerEventEnvelope>()
                client.webSocket("/ws/tv?displayId=${tv2.displayId}&displayToken=${tv2.displayToken}") {
                    // Initial STATE_SYNC only; send PING after short wait to flush & close cleanly
                    received += ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                    kotlinx.coroutines.delay(500)
                    send(Frame.Text("""{"type":"PING"}"""))
                    val pong = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
                    received += pong
                }
                received
            }

            val tv1Events = tv1Job.await()
            val tv2Events = tv2Job.await()

            assertTrue(tv1Events.any { it.eventType == ServerEventType.DISPLAY_MODE_CHANGED })
            assertTrue(tv1Events.any { it.eventType == ServerEventType.DISPLAY_SETTINGS_UPDATED })
            assertFalse(tv2Events.any { it.eventType == ServerEventType.DISPLAY_MODE_CHANGED })
            assertFalse(tv2Events.any { it.eventType == ServerEventType.DISPLAY_SETTINGS_UPDATED })
        }

        val tv1State = client.get("/api/displays/${tv1.displayId}/state").body<SelectiveDisplayStateResponse>()
        val tv2State = client.get("/api/displays/${tv2.displayId}/state").body<SelectiveDisplayStateResponse>()
        assertEquals("RECENT_NUMBERS", tv1State.selectedMode)
        assertEquals(5, tv1State.perDisplaySettings.recentNumbersCount)
        assertTrue(tv1State.perDisplaySettings.backgroundMusicEnabled)
        assertEquals("BINGO_NUMBER_BOARD", tv2State.selectedMode)
        assertEquals(1, tv1State.calledCount)
        assertEquals(14, tv1State.lastCalledNumber)
        assertEquals("ACTIVE", tv1State.gameStatus)
    }

    @Test
    fun customLayoutLifecycle_createEditAssignAndSafeDeleteFallback() = testApplication {
        repository.configureInitialAdminPin("2468")
        repository.ensureActiveLobbyGame()
        val settingsStore = TvDisplaySettingsStore(ApplicationProvider.getApplicationContext())

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore,
                displayRepository = displayRepository
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.body<AdminAuthResponse>()

        val layouts = client.get("/api/display-layouts") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<DisplayLayoutsListResponse>()

        assertEquals(4, layouts.layouts.size)
        assertTrue(layouts.layouts.any { it.layoutId == BuiltInDisplayLayouts.LAYOUT_COMPLETE_EVENT && it.isBuiltIn })

        // Built-in templates cannot be overwritten or deleted
        client.delete("/api/display-layouts/${BuiltInDisplayLayouts.LAYOUT_ENTERTAINMENT}") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.BadRequest, it.status) }

        client.put("/api/display-layouts/${BuiltInDisplayLayouts.LAYOUT_ENTERTAINMENT}") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(
                SaveDisplayLayoutRequest(
                    layoutName = "Hacked",
                    config = CustomLayoutConfigDto(
                        layoutType = "GRID",
                        columns = 1,
                        components = listOf(DisplayComponentConfigDto("CURRENT_NUMBER", true, "FEATURED", 1, 0))
                    )
                )
            )
        }.also { assertEquals(HttpStatusCode.BadRequest, it.status) }

        // Create a custom layout and assign to preconfigured display
        val customLayout = client.post("/api/display-layouts") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(
                SaveDisplayLayoutRequest(
                    layoutName = "Stage Combo",
                    templateKey = "CUSTOM",
                    config = CustomLayoutConfigDto(
                        layoutType = "GRID",
                        columns = 2,
                        components = listOf(
                            DisplayComponentConfigDto("SHOWTIME_GLOBE", true, "FEATURED", 1, 0),
                            DisplayComponentConfigDto("NUMBERS_NEEDED_TO_WIN", true, "FEATURED", 1, 1),
                            DisplayComponentConfigDto("RECENT_CALLS", true, "STANDARD", 2, 2)
                        )
                    )
                )
            )
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<DisplayLayoutDto>()

        val slot = client.post("/api/displays") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(
                CreatePreconfiguredDisplayRequest(
                    deviceName = "Lobby Display",
                    deviceType = DisplayDeviceType.ANDROID_TV.name,
                    mode = "CUSTOM",
                    layoutId = customLayout.layoutId
                )
            )
        }.also { assertEquals(HttpStatusCode.Created, it.status) }.body<DisplayDeviceDto>()

        assertEquals("CUSTOM", slot.selectedMode)
        assertEquals(customLayout.layoutId, slot.assignedLayoutId)

        // Update custom layout -> reflects on assigned display
        val updatedLayout = client.put("/api/display-layouts/${customLayout.layoutId}") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(
                SaveDisplayLayoutRequest(
                    layoutName = "Stage Combo V2",
                    templateKey = "CUSTOM",
                    config = CustomLayoutConfigDto(
                        layoutType = "SPLIT",
                        columns = 2,
                        components = listOf(
                            DisplayComponentConfigDto("CURRENT_NUMBER", true, "FEATURED", 1, 0),
                            DisplayComponentConfigDto("WINNER_NOTIFICATIONS", true, "FEATURED", 1, 1)
                        )
                    )
                )
            )
        }.also { assertEquals(HttpStatusCode.OK, it.status) }.body<DisplayLayoutDto>()
        assertEquals("SPLIT", updatedLayout.layoutType)

        // Delete custom layout -> affected display safely falls back to FULL_BINGO_SCREEN
        client.delete("/api/display-layouts/${customLayout.layoutId}") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.also { assertEquals(HttpStatusCode.OK, it.status) }

        val afterDelete = client.get("/api/displays/${slot.displayId}") {
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
        }.body<DisplayDeviceDto>()
        assertEquals("FULL_BINGO_SCREEN", afterDelete.selectedMode)
        assertNull(afterDelete.assignedLayoutId)
    }

    @Test
    fun disconnectSingleTvAndReconnect_preservesModeAcrossRepositoryRestart() = testApplication {
        repository.configureInitialAdminPin("2468")
        repository.ensureActiveLobbyGame()
        val settingsStore = TvDisplaySettingsStore(ApplicationProvider.getApplicationContext())

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = stubAssets,
                tvSettingsStore = settingsStore,
                displayRepository = displayRepository
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
            install(ClientWebSockets)
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.body<AdminAuthResponse>()

        val tv1 = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "Stage Left", preferredMode = "NUMBERS_NEEDED_TO_WIN"))
        }.body<RegisterDisplayResponse>()

        client.webSocket("/ws/tv?displayId=${tv1.displayId}&displayToken=${tv1.displayToken}") {
            ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText()) // STATE_SYNC

            // Disconnect only (preserve saved slot + mode)
            client.delete("/api/displays/${tv1.displayId}?disconnectOnly=true") {
                header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            }.also { assertEquals(HttpStatusCode.OK, it.status) }

            val revoked = ServerJson.decodeFromString<ServerEventEnvelope>((incoming.receive() as Frame.Text).readText())
            assertEquals(ServerEventType.SESSION_REVOKED, revoked.eventType)
        }

        // Simulate repository restart using a brand new DisplayManagementRepository instance against same DB
        val restartedDisplayRepo = DisplayManagementRepository(database)
        val restored = restartedDisplayRepo.registerOrReconnectDisplay(
            requestedDisplayId = tv1.displayId,
            providedToken = tv1.displayToken
        )
        assertTrue(restored.reconnected)
        assertEquals(SelectiveDisplayMode.NUMBERS_NEEDED_TO_WIN, restored.resolved.mode)
        assertEquals("Stage Left", restored.resolved.device.deviceName)
    }

    @Test
    fun selectiveDisplayRbac_heartbeatAuth_andBundledTvSecurityInvariants() = testApplication {
        repository.configureInitialAdminPin("2468")
        val game = repository.ensureActiveLobbyGame()
        val settingsStore = TvDisplaySettingsStore(ApplicationProvider.getApplicationContext())
        val realAssets = AndroidWebAssetProvider(ApplicationProvider.getApplicationContext())

        application {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = realAssets,
                tvSettingsStore = settingsStore,
                displayRepository = displayRepository
            )
        }

        val client = createClient {
            install(ClientContentNegotiation) { json(ServerJson) }
        }

        val admin = client.post("/api/admin/auth") {
            contentType(ContentType.Application.Json)
            setBody(AdminAuthRequest("2468"))
        }.body<AdminAuthResponse>()

        val player = client.post("/api/players/join") {
            contentType(ContentType.Application.Json)
            setBody(JoinPlayerRequest(displayName = "Alex", gameCode = game.gameCode))
        }.body<JoinPlayerResponse>()

        val tv = client.post("/api/displays/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterDisplayRequest(deviceName = "Hall TV"))
        }.body<RegisterDisplayResponse>()

        // Unauthenticated requests to admin display APIs -> 401
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/displays").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/display-layouts").status)
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.put("/api/displays/${tv.displayId}/mode") {
                contentType(ContentType.Application.Json)
                setBody(UpdateDisplayModeRequest("WINNER_DISPLAY"))
            }.status
        )

        // Player role cannot manage displays or custom layouts -> 403
        assertEquals(
            HttpStatusCode.Forbidden,
            client.get("/api/displays") {
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
            }.status
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            client.put("/api/displays/${tv.displayId}/mode") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
                setBody(UpdateDisplayModeRequest("WINNER_DISPLAY"))
            }.status
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            client.post("/api/display-layouts") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer ${player.sessionToken}")
                setBody(SaveDisplayLayoutRequest("Fake", null, CustomLayoutConfigDto()))
            }.status
        )

        // Heartbeat rejects bad display token, accepts valid token
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/api/displays/${tv.displayId}/heartbeat") {
                contentType(ContentType.Application.Json)
                setBody(DisplayHeartbeatRequest("wrong-token"))
            }.status
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/displays/${tv.displayId}/heartbeat") {
                contentType(ContentType.Application.Json)
                setBody(DisplayHeartbeatRequest(tv.displayToken))
            }.status
        )

        // Public selective display state must not expose private player sessionId, token, or admin PIN
        val stateText = client.get("/api/displays/${tv.displayId}/state")
            .also { assertEquals(HttpStatusCode.OK, it.status) }
            .bodyAsText()
        assertFalse(stateText.contains(player.sessionId))
        assertFalse(stateText.contains(player.sessionToken))
        assertFalse(stateText.contains(admin.sessionToken))
        assertFalse(stateText.contains("2468"))

        // Bundled TV web assets preserve CSP & security invariants plus selective display markers
        val tvHtml = client.get("/tv").also {
            assertEquals(HttpStatusCode.OK, it.status)
            assertNotNull(it.headers["Content-Security-Policy"])
        }.bodyAsText()
        val tvJs = client.get("/assets/tv.js").bodyAsText()
        val tvCss = client.get("/assets/tv.css").bodyAsText()

        listOf(tvHtml, tvJs, tvCss).forEach { asset ->
            assertFalse(asset.contains("innerHTML"))
            assertFalse(asset.contains("outerHTML"))
            assertFalse(asset.contains("localStorage"))
            assertFalse(asset.contains("sessionStorage"))
            assertFalse(asset.contains("http://"))
            assertFalse(asset.contains("https://"))
        }

        assertTrue(tvHtml.contains("tv-custom-grid"))
        assertTrue(tvHtml.contains("tv-revoked-overlay"))
        assertTrue(tvHtml.contains("tv-inline-recent-calls"))
        assertTrue(tvHtml.contains("tv-showtime-card-label"))
        assertTrue(tvJs.contains("DISPLAY_MODE_CHANGED"))
        assertTrue(tvJs.contains("DISPLAY_LAYOUT_UPDATED"))
        assertTrue(tvJs.contains("DISPLAY_SETTINGS_UPDATED"))
        assertTrue(tvJs.contains("BINGO_NUMBER_BOARD"))
        assertTrue(tvJs.contains("BINGO_LIVE"))
        assertTrue(tvCss.contains("tv-sel-bingo_showtime"))
        assertTrue(tvCss.contains("tv-sel-bingo_live"))

        // Admin can switch display to BINGO_LIVE mode
        val liveResp = client.put("/api/displays/${tv.displayId}/mode") {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer ${admin.sessionToken}")
            setBody(UpdateDisplayModeRequest("BINGO_LIVE"))
        }
        assertEquals(HttpStatusCode.OK, liveResp.status)
        val liveDto = liveResp.body<DisplayDeviceDto>()
        assertEquals("BINGO_LIVE", liveDto.selectedMode)
    }

    @Test
    fun migration3To4_preservesV3DataAndCreatesDisplayTables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File.createTempFile("bingo_v3_migration_test", ".db", context.cacheDir)
        dbFile.deleteOnExit()

        // Create a schema v3 database with representative Phase 1–6 rows
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `server_settings` (
                `id` INTEGER NOT NULL,
                `serverName` TEXT NOT NULL,
                `port` INTEGER NOT NULL,
                `defaultBingoFormat` TEXT NOT NULL,
                `defaultMaxCardsPerPlayer` INTEGER NOT NULL,
                `tokenExpiryMinutes` INTEGER NOT NULL,
                `adminPinHash` TEXT,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `games` (
                `gameId` TEXT NOT NULL,
                `gameCode` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `bingoFormat` TEXT NOT NULL,
                `maxCardsPerPlayer` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `autoCallEnabled` INTEGER NOT NULL,
                `autoCallIntervalSec` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`gameId`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO server_settings VALUES (1, 'Migrated Bingo Hall', 8080, 'BALL_75', 4, 1440, 'hash123', 1000)"
        )
        sqlite.execSQL(
            "INSERT INTO games VALUES ('g_v3', 'ABC123', 'V3 Active Round', 'BALL_75', 4, 'ACTIVE', 0, 12, 1000, 1000)"
        )
        sqlite.execSQL("PRAGMA user_version = 3")
        sqlite.close()

        // Open with Room v4 + MIGRATION_3_4
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                    override fun onUpgrade(
                        db: androidx.sqlite.db.SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) {
                        if (oldVersion == 3 && newVersion == 4) {
                            BingoServerDatabase.MIGRATION_3_4.migrate(db)
                        }
                    }
                })
                .build()
        )

        val writable = supportDb.writableDatabase
        // Verify v3 rows intact
        writable.query("SELECT serverName FROM server_settings WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Migrated Bingo Hall", c.getString(0))
        }
        writable.query("SELECT gameCode, title FROM games WHERE gameId = 'g_v3'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("ABC123", c.getString(0))
            assertEquals("V3 Active Round", c.getString(1))
        }

        // Verify v4 tables and foreign keys work cleanly
        val expectedTables = setOf("display_layouts", "display_devices", "display_settings")
        val foundTables = mutableSetOf<String>()
        writable.query("SELECT name FROM sqlite_master WHERE type='table'").use { c ->
            while (c.moveToNext()) {
                foundTables += c.getString(0)
            }
        }
        assertTrue(foundTables.containsAll(expectedTables))

        writable.execSQL(
            "INSERT INTO display_layouts VALUES ('l1', 'Hall Grid', 'CUSTOM', 'GRID', 0, '{}', 1000, 1000)"
        )
        writable.execSQL(
            "INSERT INTO display_devices VALUES ('tv_m1', 'Migrated TV', 'ANDROID_TV', 'WEBSOCKET', 'CONNECTED', 'CUSTOM', 'l1', '192.168.1.9', 'tok', 1000, 1000, 1000)"
        )
        writable.execSQL(
            "INSERT INTO display_settings VALUES ('tv_m1', 1, 1, 0, 0.85, 1, 4500, 1, 1, 10, 8, 3, 0, 1000)"
        )
        writable.query("SELECT selectedMode, assignedLayoutId FROM display_devices WHERE displayId = 'tv_m1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("CUSTOM", c.getString(0))
            assertEquals("l1", c.getString(1))
        }
        supportDb.close()
        dbFile.delete()
    }
}
