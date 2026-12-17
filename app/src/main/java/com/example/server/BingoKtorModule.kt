package com.example.server

import android.content.Context
import com.example.data.backup.DatabaseBackupManager
import com.example.data.repository.AdminAuthResult
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.EngineResult
import com.example.data.repository.JoinResult
import com.example.data.repository.TvDisplaySettingsStore
import com.example.domain.model.ActorType
import com.example.domain.model.BingoFormat
import com.example.domain.model.CallSource
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.ServerEventType
import com.example.domain.model.SessionRole
import com.example.domain.model.TvDisplayMode
import com.example.domain.model.TvDisplaySettings
import com.example.domain.model.WinnerStatus
import com.example.engine.AutoCallerController
import com.example.engine.BingoCardSerializer
import com.example.engine.LiveMonitoringEngine
import com.example.engine.PatternMaskSerializer
import com.example.security.OriginValidator
import com.example.security.RateLimiter
import com.example.server.protocol.AdminAssignCardsRequest
import com.example.server.protocol.AdminAssignCardsResponse
import com.example.server.protocol.AdminAuthRequest
import com.example.server.protocol.AdminAuthResponse
import com.example.server.protocol.ApiErrorResponse
import com.example.server.protocol.AssignGamePatternsRequest
import com.example.server.protocol.BingoCardDto
import com.example.server.protocol.CallNumberRequest
import com.example.server.protocol.CallNumberResponse
import com.example.server.protocol.CalledNumberDto
import com.example.server.protocol.CardProgressDto
import com.example.server.protocol.ClientWsCommand
import com.example.server.protocol.CreateCustomPatternRequest
import com.example.server.protocol.CurrentGameResponse
import com.example.server.protocol.DatabaseSummaryResponse
import com.example.server.protocol.GameHistoryItemDto
import com.example.server.protocol.GameHistoryResponse
import com.example.server.protocol.GameHistoryWinnerDto
import com.example.server.protocol.GamePatternsResponse
import com.example.server.protocol.GameTransitionResponse
import com.example.server.protocol.HealthResponse
import com.example.server.protocol.JoinPlayerRequest
import com.example.server.protocol.JoinPlayerResponse
import com.example.server.protocol.LiveMonitoringResponse
import com.example.server.protocol.MyCardsResponse
import com.example.server.protocol.PlayerMonitoringDto
import com.example.server.protocol.PlayerSummaryDto
import com.example.server.protocol.PlayersListResponse
import com.example.server.protocol.RevokeSessionResponse
import com.example.server.BingoEventBroadcaster.toDto
import com.example.server.BingoEventBroadcaster.toJsonArray
import com.example.server.BingoEventBroadcaster.toJsonObject
import com.example.server.protocol.ServerInfoResponse
import com.example.server.protocol.TvDisplayStateResponse
import com.example.server.protocol.UpdateTvDisplaySettingsRequest
import com.example.server.protocol.WinnerOverrideRequest
import com.example.server.protocol.WinnerRecordDto
import com.example.server.protocol.WinnersListResponse
import com.example.server.protocol.WinningPatternDto
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveNullable
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

interface StaticWebAssetProvider {
    fun readAsset(fileName: String): Pair<String, ContentType>?
}

class AndroidWebAssetProvider(private val context: Context) : StaticWebAssetProvider {
    private val allowedAssets = mapOf(
        "index.html" to ContentType.Text.Html,
        "styles.css" to ContentType.Text.CSS,
        "app.js" to ContentType.Application.JavaScript,
        "tv.html" to ContentType.Text.Html,
        "tv.css" to ContentType.Text.CSS,
        "tv.js" to ContentType.Application.JavaScript
    )

    override fun readAsset(fileName: String): Pair<String, ContentType>? {
        val contentType = allowedAssets[fileName] ?: return null
        return runCatching {
            val content = context.assets.open("web/$fileName").bufferedReader().use { it.readText() }
            content to contentType
        }.getOrNull()
    }
}

val ServerJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = false
}

const val SERVER_CURRENT_PHASE = "PHASE_6_RELIABILITY_HARDENING"

/**
 * Configures the Ktor server routes, security checks, Phase 1 lobby/auth endpoints,
 * Phase 2 Bingo Engine endpoints, Phase 4 patterns/winners, Phase 5 live monitoring/TV,
 * Phase 6 backup summary & game history endpoints, and WebSocket channels.
 */
fun Application.configureBingoServer(
    repository: BingoServerRepository,
    engineRepository: BingoEngineRepository,
    webSocketHub: WebSocketHub,
    rateLimiter: RateLimiter,
    assetProvider: StaticWebAssetProvider,
    backupManager: DatabaseBackupManager? = null,
    autoCallerController: AutoCallerController? = null,
    serverStartedAt: Long = System.currentTimeMillis(),
    clock: () -> Long = System::currentTimeMillis,
    tvSettingsStore: TvDisplaySettingsStore? = null
) {
    val fallbackTvSettings = MutableStateFlow(TvDisplaySettings())
    fun currentTvSettings(): TvDisplaySettings = tvSettingsStore?.current() ?: fallbackTvSettings.value
    fun updateTvSettings(transform: (TvDisplaySettings) -> TvDisplaySettings): TvDisplaySettings {
        return if (tvSettingsStore != null) {
            tvSettingsStore.update(transform)
        } else {
            val updated = transform(fallbackTvSettings.value).normalized()
            fallbackTvSettings.value = updated
            updated
        }
    }

    install(ContentNegotiation) {
        json(ServerJson)
    }

    install(WebSockets) {
        pingPeriod = 20.seconds
        timeout = 30.seconds
        maxFrameSize = 64 * 1024L
        masking = false
    }

    install(StatusPages) {
        exception<BadRequestException> { call, _ ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiErrorResponse("BAD_REQUEST", "Malformed request payload.", clock())
            )
        }
        exception<IllegalArgumentException> { call, cause ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiErrorResponse("INVALID_INPUT", cause.message ?: "Invalid input.", clock())
            )
        }
        exception<Throwable> { call, _ ->
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiErrorResponse("INTERNAL_ERROR", "An internal server error occurred.", clock())
            )
        }
    }

    routing {
        // Offline Browser Joining Page (static bundled assets, zero external CDNs)
        get("/") {
            val asset = assetProvider.readAsset("index.html")
            if (asset == null) {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse("ASSET_MISSING", "Browser client bundle not found.", clock())
                )
                return@get
            }
            call.applySecurityHeaders(isHtml = true)
            call.respondText(asset.first, asset.second)
        }

        get("/tv") {
            val asset = assetProvider.readAsset("tv.html")
            if (asset == null) {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse("ASSET_MISSING", "TV display bundle not found.", clock())
                )
                return@get
            }
            call.applySecurityHeaders(isHtml = true)
            call.respondText(asset.first, asset.second)
        }

        get("/assets/{file}") {
            val file = call.parameters["file"].orEmpty()
            val asset = assetProvider.readAsset(file)
            if (asset == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            call.applySecurityHeaders(isHtml = false)
            call.respondText(asset.first, asset.second)
        }

        // Public Health & Server Metadata Endpoints
        get("/api/health") {
            call.applySecurityHeaders(isHtml = false)
            val now = clock()
            call.respond(
                HealthResponse(
                    status = "OK",
                    phase = SERVER_CURRENT_PHASE,
                    serverTime = now,
                    uptimeMs = (now - serverStartedAt).coerceAtLeast(0L)
                )
            )
        }

        get("/api/server/info") {
            call.applySecurityHeaders(isHtml = false)
            val settings = repository.getOrCreateSettings()
            val game = repository.ensureActiveLobbyGame()
            val registered = repository.countRegisteredPlayers(game.gameId)
            val connected = repository.countConnectedPlayers(game.gameId)
            val assignedCards = engineRepository.countAssignedCardsForGame(game.gameId)
            val calls = engineRepository.getCallsForGame(game.gameId)
            call.respond(
                ServerInfoResponse(
                    serverName = settings.serverName,
                    phase = SERVER_CURRENT_PHASE,
                    protocolVersion = "1.1",
                    port = settings.port,
                    activeGameId = game.gameId,
                    activeGameCode = game.gameCode,
                    gameStatus = game.status,
                    bingoFormat = game.bingoFormat,
                    maxCardsPerPlayer = game.maxCardsPerPlayer,
                    registeredPlayers = registered,
                    connectedPlayers = connected,
                    totalAssignedCards = assignedCards,
                    calledCount = calls.size
                )
            )
        }

        get("/api/game/current") {
            call.applySecurityHeaders(isHtml = false)
            val game = repository.ensureActiveLobbyGame()
            val format = BingoFormat.fromStored(game.bingoFormat)
            val registered = repository.countRegisteredPlayers(game.gameId)
            val connected = repository.countConnectedPlayers(game.gameId)
            val assignedCards = engineRepository.countAssignedCardsForGame(game.gameId)
            val calls = engineRepository.getCallsForGame(game.gameId)
            val lastCall = calls.lastOrNull()
            call.respond(
                CurrentGameResponse(
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    title = game.title,
                    bingoFormat = game.bingoFormat,
                    maxCardsPerPlayer = game.maxCardsPerPlayer,
                    status = game.status,
                    registeredPlayers = registered,
                    connectedPlayers = connected,
                    createdAt = game.createdAt,
                    totalAssignedCards = assignedCards,
                    calledCount = calls.size,
                    remainingCount = (format.maxNumber - calls.size).coerceAtLeast(0),
                    lastCalledNumber = lastCall?.number,
                    lastCalledLabel = lastCall?.callLabel,
                    calledNumbers = calls.map { c ->
                        CalledNumberDto(
                            callId = c.callId,
                            callOrder = c.callOrder,
                            number = c.number,
                            callLabel = c.callLabel,
                            calledBy = c.calledBy,
                            calledAt = c.calledAt
                        )
                    }
                )
            )
        }

        // Authenticated Player Roster Endpoint (Player or Admin session token required)
        get("/api/players") {
            call.applySecurityHeaders(isHtml = false)
            val auth = repository.authenticateToken(call.extractBearerToken())
            if (auth == null) {
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiErrorResponse("UNAUTHORIZED", "Valid session token is required.", clock())
                )
                return@get
            }
            val game = repository.ensureActiveLobbyGame()
            val players = repository.getPlayersForCurrentGame().filterNot { it.isRevoked }
            val summaries = players.map { p ->
                val playerCards = engineRepository.getCardsForPlayer(game.gameId, p.playerId)
                PlayerSummaryDto(
                    playerId = p.playerId,
                    displayName = p.displayName,
                    connectionStatus = p.connectionStatus,
                    joinedAt = p.joinedAt,
                    lastSeenAt = p.lastSeenAt,
                    assignedCardCount = playerCards.size
                )
            }
            call.respond(
                PlayersListResponse(
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    totalRegistered = summaries.size,
                    totalConnected = summaries.count { it.connectionStatus == ConnectionStatus.CONNECTED.name },
                    players = summaries
                )
            )
        }

        // Phase 2: Authenticated Player's Assigned Cards (one-to-many per player)
        get("/api/cards/me") {
            call.applySecurityHeaders(isHtml = false)
            val auth = repository.authenticateToken(
                rawToken = call.extractBearerToken(),
                requiredRole = SessionRole.PLAYER
            )
            val player = auth?.player
            if (auth == null || player == null) {
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiErrorResponse("UNAUTHORIZED", "Valid player session token is required.", clock())
                )
                return@get
            }
            val game = repository.ensureActiveLobbyGame()
            if (player.gameId != game.gameId) {
                call.respond(
                    HttpStatusCode.Conflict,
                    ApiErrorResponse("GAME_MISMATCH", "Your registration belongs to a previous game.", clock())
                )
                return@get
            }
            val cards = engineRepository.getCardsForPlayer(game.gameId, player.playerId)
            call.respond(
                MyCardsResponse(
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    playerId = player.playerId,
                    displayName = player.displayName,
                    maxCardsPerPlayer = game.maxCardsPerPlayer,
                    assignedCount = cards.size,
                    cards = cards.map { card ->
                        BingoCardDto(
                            cardId = card.cardId,
                            cardNumber = card.cardNumber,
                            bingoFormat = card.bingoFormat,
                            grid = BingoCardSerializer.decodeGrid(card.cardNumbers),
                            cardStatus = card.cardStatus,
                            assignedAt = card.assignedAt
                        )
                    }
                )
            )
        }

        // Player Registration / Session Reconnection Endpoint
        post("/api/players/join") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val limit = rateLimiter.checkAndConsume(
                bucket = "player_join",
                clientKey = clientIp,
                maxRequests = 12,
                windowMillis = 60_000L
            )
            if (!limit.allowed) {
                repository.recordAudit(
                    actorType = ActorType.SYSTEM,
                    action = "RATE_LIMIT_EXCEEDED",
                    targetType = "ENDPOINT",
                    targetId = "/api/players/join",
                    details = "Rate limit exceeded on player join endpoint.",
                    clientIp = clientIp
                )
                call.response.header(HttpHeaders.RetryAfter, limit.retryAfterSeconds.toString())
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse("RATE_LIMITED", "Too many join requests. Please wait a moment.", clock())
                )
                return@post
            }

            val request = call.receive<JoinPlayerRequest>()
            when (
                val result = repository.joinOrReconnectPlayer(
                    displayNameRaw = request.displayName,
                    gameCodeRaw = request.gameCode,
                    reconnectToken = request.reconnectToken,
                    clientIp = clientIp
                )
            ) {
                is JoinResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(result.code),
                        ApiErrorResponse(result.errorCode, result.message, clock())
                    )
                }

                is JoinResult.Success -> {
                    webSocketHub.broadcast(
                        eventType = ServerEventType.PLAYER_JOINED,
                        gameId = result.game.gameId,
                        payload = buildJsonObject {
                            put("playerId", result.player.playerId)
                            put("displayName", result.player.displayName)
                            put("connectionStatus", result.player.connectionStatus)
                            put("reconnected", result.reconnected)
                        }
                    )
                    call.respond(
                        if (result.reconnected) HttpStatusCode.OK else HttpStatusCode.Created,
                        JoinPlayerResponse(
                            playerId = result.player.playerId,
                            displayName = result.player.displayName,
                            gameId = result.game.gameId,
                            gameCode = result.game.gameCode,
                            bingoFormat = result.game.bingoFormat,
                            maxCardsPerPlayer = result.game.maxCardsPerPlayer,
                            sessionId = result.sessionId,
                            sessionToken = result.rawSessionToken,
                            expiresAt = result.expiresAt,
                            reconnected = result.reconnected
                        )
                    )
                }
            }
        }

        // Administrator PIN Authentication Endpoint (Strictly rate-limited)
        post("/api/admin/auth") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val limit = rateLimiter.checkAndConsume(
                bucket = "admin_auth",
                clientKey = clientIp,
                maxRequests = 5,
                windowMillis = 60_000L
            )
            if (!limit.allowed) {
                repository.recordAudit(
                    actorType = ActorType.SYSTEM,
                    action = "RATE_LIMIT_EXCEEDED",
                    targetType = "ENDPOINT",
                    targetId = "/api/admin/auth",
                    details = "Rate limit exceeded on admin PIN authentication endpoint.",
                    clientIp = clientIp
                )
                call.response.header(HttpHeaders.RetryAfter, limit.retryAfterSeconds.toString())
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ApiErrorResponse("RATE_LIMITED", "Too many PIN attempts. Try again shortly.", clock())
                )
                return@post
            }

            val request = call.receive<AdminAuthRequest>()
            when (val result = repository.authenticateAdminPin(request.pin, clientIp)) {
                is AdminAuthResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(result.code),
                        ApiErrorResponse(result.errorCode, result.message, clock())
                    )
                }

                is AdminAuthResult.Success -> {
                    call.respond(
                        HttpStatusCode.OK,
                        AdminAuthResponse(
                            sessionId = result.sessionId,
                            sessionToken = result.rawSessionToken,
                            expiresAt = result.expiresAt
                        )
                    )
                }
            }
        }

        // Phase 2 Admin Game Control: Start / Resume Game
        post("/api/game/start") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            when (val outcome = engineRepository.startOrResumeGame(ActorType.ADMIN)) {
                is EngineResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(outcome.httpCode),
                        ApiErrorResponse(outcome.errorCode, outcome.message, clock())
                    )
                }

                is EngineResult.Success -> {
                    val data = outcome.data
                    webSocketHub.broadcast(
                        eventType = data.eventType,
                        gameId = data.game.gameId,
                        payload = buildJsonObject {
                            put("gameCode", data.game.gameCode)
                            put("status", data.game.status)
                            put("bingoFormat", data.game.bingoFormat)
                        }
                    )
                    call.respond(
                        HttpStatusCode.OK,
                        GameTransitionResponse(
                            gameId = data.game.gameId,
                            gameCode = data.game.gameCode,
                            status = data.game.status,
                            eventType = data.eventType.name,
                            updatedAt = data.game.updatedAt
                        )
                    )
                }
            }
        }

        // Phase 2 Admin Game Control: Pause Game
        post("/api/game/pause") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            autoCallerController?.stop()
            when (val outcome = engineRepository.pauseGame(ActorType.ADMIN)) {
                is EngineResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(outcome.httpCode),
                        ApiErrorResponse(outcome.errorCode, outcome.message, clock())
                    )
                }

                is EngineResult.Success -> {
                    val data = outcome.data
                    webSocketHub.broadcast(
                        eventType = data.eventType,
                        gameId = data.game.gameId,
                        payload = buildJsonObject {
                            put("gameCode", data.game.gameCode)
                            put("status", data.game.status)
                        }
                    )
                    call.respond(
                        HttpStatusCode.OK,
                        GameTransitionResponse(
                            gameId = data.game.gameId,
                            gameCode = data.game.gameCode,
                            status = data.game.status,
                            eventType = data.eventType.name,
                            updatedAt = data.game.updatedAt
                        )
                    )
                }
            }
        }

        // Phase 2 Admin Game Control: Idempotent Number Call
        post("/api/game/call") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val request = call.receiveNullable<CallNumberRequest>() ?: CallNumberRequest()
            val headerKey = call.request.header("Idempotency-Key")
            val effectiveKey = request.idempotencyKey?.takeIf { it.isNotBlank() } ?: headerKey

            when (
                val outcome = engineRepository.callNumber(
                    requestedNumber = request.number,
                    calledBy = CallSource.MANUAL,
                    idempotencyKey = effectiveKey,
                    actorType = ActorType.ADMIN,
                    clientIp = clientIp
                )
            ) {
                is EngineResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(outcome.httpCode),
                        ApiErrorResponse(outcome.errorCode, outcome.message, clock())
                    )
                }

                is EngineResult.Success -> {
                    val data = outcome.data
                    val tvSettings = currentTvSettings()
                    val trackerEntries = engineRepository.computeTvTrackerEntriesForGame(
                        gameId = data.game.gameId,
                        maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                        maxEntries = tvSettings.maxNearWinEntriesShown
                    )
                    BingoEventBroadcaster.broadcastNumberCallOutcome(webSocketHub, data, trackerEntries)
                    if (data.detectedWinners.isNotEmpty()) {
                        autoCallerController?.stop()
                    }
                    call.respond(
                        if (data.idempotentReplay) HttpStatusCode.OK else HttpStatusCode.Created,
                        CallNumberResponse(
                            gameId = data.game.gameId,
                            call = CalledNumberDto(
                                callId = data.calledNumber.callId,
                                callOrder = data.calledNumber.callOrder,
                                number = data.calledNumber.number,
                                callLabel = data.calledNumber.callLabel,
                                calledBy = data.calledNumber.calledBy,
                                calledAt = data.calledNumber.calledAt
                            ),
                            totalCalled = data.totalCalled,
                            remainingCount = data.remainingCount,
                            idempotentReplay = data.idempotentReplay
                        )
                    )
                }
            }
        }

        // Administrator-Only Session Revocation Endpoint
        post("/api/admin/sessions/{sessionId}/revoke") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(
                rawToken = call.extractBearerToken(),
                requiredRole = SessionRole.ADMIN
            )
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val sessionId = call.parameters["sessionId"].orEmpty()
            if (sessionId.isBlank()) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ApiErrorResponse("INVALID_SESSION_ID", "Session ID is required.", clock())
                )
                return@post
            }

            val revoked = repository.revokeSessionById(sessionId, clientIp)
            if (revoked == null) {
                call.respond(
                    HttpStatusCode.NotFound,
                    ApiErrorResponse("SESSION_NOT_FOUND", "Session was not found.", clock())
                )
                return@post
            }

            val game = repository.ensureActiveLobbyGame()
            webSocketHub.disconnectSession(sessionId, game.gameId, "Session revoked by administrator")
            call.respond(RevokeSessionResponse(sessionId = sessionId, revoked = true))
        }

        // Administrator-Only Live Card Assignment Endpoint (pushes real-time update to player WS)
        post("/api/admin/cards/assign") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(
                rawToken = call.extractBearerToken(),
                requiredRole = SessionRole.ADMIN
            )
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val request = call.receive<AdminAssignCardsRequest>()
            when (val res = engineRepository.autoAssignCardsToPlayer(request.playerId, request.count)) {
                is EngineResult.Failure -> {
                    call.respond(
                        HttpStatusCode.fromValue(res.httpCode),
                        ApiErrorResponse(res.errorCode, res.message, clock())
                    )
                }

                is EngineResult.Success -> {
                    val assigned = res.data
                    val game = repository.ensureActiveLobbyGame()
                    val allPlayerCards = engineRepository.getCardsForPlayer(game.gameId, request.playerId)
                    webSocketHub.sendToPlayer(
                        playerId = request.playerId,
                        eventType = ServerEventType.PLAYER_PROGRESS_UPDATED,
                        gameId = game.gameId,
                        payload = buildJsonObject {
                            put("reason", "CARDS_ASSIGNED")
                            put("playerId", request.playerId)
                            put("newlyAssignedCount", assigned.size)
                            put("assignedCardCount", allPlayerCards.size)
                            put(
                                "cardNumbers",
                                buildJsonArray { assigned.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.cardNumber)) } }
                            )
                        }
                    )
                    val tvSettings = currentTvSettings()
                    val trackerEntries = engineRepository.computeTvTrackerEntriesForGame(
                        gameId = game.gameId,
                        maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                        maxEntries = tvSettings.maxNearWinEntriesShown
                    )
                    BingoEventBroadcaster.broadcastTvProgressUpdate(
                        webSocketHub = webSocketHub,
                        gameId = game.gameId,
                        nearBingoCount = trackerEntries.count { it.isOneAway },
                        trackerEntries = trackerEntries,
                        reason = "CARDS_ASSIGNED"
                    )
                    call.respond(
                        HttpStatusCode.Created,
                        AdminAssignCardsResponse(
                            gameId = game.gameId,
                            playerId = request.playerId,
                            newlyAssignedCount = assigned.size,
                            totalAssignedCount = allPlayerCards.size,
                            cardNumbers = assigned.map { it.cardNumber }
                        )
                    )
                }
            }
        }

        // Phase 4: Winning Patterns (read available & active patterns for current game)
        get("/api/patterns") {
            call.applySecurityHeaders(isHtml = false)
            val game = repository.ensureActiveLobbyGame()
            val format = BingoFormat.fromStored(game.bingoFormat)
            val active = engineRepository.getActivePatternsForGame(game.gameId)
            val available = engineRepository.getPatternsForFormat(format)
            call.respond(
                GamePatternsResponse(
                    gameId = game.gameId,
                    bingoFormat = game.bingoFormat,
                    activePatternIds = active.map { it.patternId },
                    activePatterns = active.map { p ->
                        WinningPatternDto(p.patternId, p.name, p.bingoFormat, p.ruleType, p.patternMask, p.isPreset)
                    },
                    availablePatterns = available.map { p ->
                        WinningPatternDto(p.patternId, p.name, p.bingoFormat, p.ruleType, p.patternMask, p.isPreset)
                    }
                )
            )
        }

        // Phase 4: Admin Custom Pattern Creation
        post("/api/admin/patterns") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val req = call.receive<CreateCustomPatternRequest>()
            val format = BingoFormat.fromStored(req.bingoFormat)
            val outcome = when (format) {
                BingoFormat.BALL_75 -> {
                    val mask = req.mask5x5
                        ?: return@post call.respond(
                            HttpStatusCode.BadRequest,
                            ApiErrorResponse("INVALID_PATTERN_MASK", "mask5x5 is required for 75-Ball custom patterns.", clock())
                        )
                    engineRepository.createCustom75Pattern(req.name, mask, ActorType.ADMIN, clientIp)
                }
                BingoFormat.BALL_90 -> {
                    val rows = req.requiredRows90
                        ?: return@post call.respond(
                            HttpStatusCode.BadRequest,
                            ApiErrorResponse("INVALID_PATTERN_ROWS", "requiredRows90 is required for 90-Ball custom patterns.", clock())
                        )
                    engineRepository.createCustom90Pattern(req.name, rows, ActorType.ADMIN, clientIp)
                }
            }
            when (outcome) {
                is EngineResult.Failure -> call.respond(
                    HttpStatusCode.fromValue(outcome.httpCode),
                    ApiErrorResponse(outcome.errorCode, outcome.message, clock())
                )
                is EngineResult.Success -> {
                    val p = outcome.data
                    call.respond(
                        HttpStatusCode.Created,
                        WinningPatternDto(p.patternId, p.name, p.bingoFormat, p.ruleType, p.patternMask, p.isPreset)
                    )
                }
            }
        }

        // Phase 4: Admin Assign Active Patterns to Current Game (multiple patterns supported)
        post("/api/admin/game/patterns") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val req = call.receive<AssignGamePatternsRequest>()
            when (val res = engineRepository.setGamePatterns(req.patternIds, ActorType.ADMIN, clientIp)) {
                is EngineResult.Failure -> call.respond(
                    HttpStatusCode.fromValue(res.httpCode),
                    ApiErrorResponse(res.errorCode, res.message, clock())
                )
                is EngineResult.Success -> {
                    val game = repository.ensureActiveLobbyGame()
                    val available = engineRepository.getPatternsForFormat(BingoFormat.fromStored(game.bingoFormat))
                    val syncPayload = buildStateSyncPayload(repository, engineRepository, game.gameId, null)
                    webSocketHub.broadcast(
                        eventType = ServerEventType.STATE_SYNC,
                        gameId = game.gameId,
                        roles = setOf(SessionRole.PLAYER, SessionRole.ADMIN),
                        payload = syncPayload
                    )
                    val tvSyncPayload = buildTvStateSyncPayload(
                        repository = repository,
                        engineRepository = engineRepository,
                        gameId = game.gameId,
                        tvSettings = currentTvSettings()
                    )
                    webSocketHub.broadcast(
                        eventType = ServerEventType.STATE_SYNC,
                        gameId = game.gameId,
                        roles = setOf(SessionRole.TV),
                        payload = tvSyncPayload
                    )
                    call.respond(
                        HttpStatusCode.OK,
                        GamePatternsResponse(
                            gameId = game.gameId,
                            bingoFormat = game.bingoFormat,
                            activePatternIds = res.data.map { it.patternId },
                            activePatterns = res.data.map { p ->
                                WinningPatternDto(p.patternId, p.name, p.bingoFormat, p.ruleType, p.patternMask, p.isPreset)
                            },
                            availablePatterns = available.map { p ->
                                WinningPatternDto(p.patternId, p.name, p.bingoFormat, p.ruleType, p.patternMask, p.isPreset)
                            }
                        )
                    )
                }
            }
        }

        // Phase 4: Current Game Winner Records
        get("/api/winners") {
            call.applySecurityHeaders(isHtml = false)
            val game = repository.ensureActiveLobbyGame()
            val winners = engineRepository.getWinnersForGame(game.gameId)
            call.respond(
                WinnersListResponse(
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    winners = winners.map { w ->
                        WinnerRecordDto(
                            winnerId = w.winnerId,
                            gameId = w.gameId,
                            playerId = w.playerId,
                            playerDisplayName = w.playerDisplayName,
                            cardId = w.cardId,
                            cardNumber = w.cardNumber,
                            patternId = w.patternId,
                            patternName = w.patternName,
                            winningNumber = w.winningNumber,
                            winningCallOrder = w.winningCallOrder,
                            matchedCells = PatternMaskSerializer.decodeMatchedCells(w.matchedCellsJson)
                                .map { (r, c) -> listOf(r, c) },
                            status = w.status,
                            detectedAt = w.detectedAt,
                            reviewedAt = w.reviewedAt,
                            overrideReason = w.overrideReason
                        )
                    }
                )
            )
        }

        // Phase 4: Admin Confirm Winner
        post("/api/admin/winners/{winnerId}/confirm") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val winnerId = call.parameters["winnerId"].orEmpty()
            when (
                val res = engineRepository.reviewWinner(
                    winnerId = winnerId,
                    targetStatus = WinnerStatus.CONFIRMED,
                    reasonRaw = null,
                    actorType = ActorType.ADMIN,
                    clientIp = clientIp
                )
            ) {
                is EngineResult.Failure -> call.respond(
                    HttpStatusCode.fromValue(res.httpCode),
                    ApiErrorResponse(res.errorCode, res.message, clock())
                )
                is EngineResult.Success -> {
                    val w = res.data.winner
                    BingoEventBroadcaster.broadcastWinnerReview(webSocketHub, w, res.data.eventType)
                    call.respond(
                        HttpStatusCode.OK,
                        WinnerRecordDto(
                            winnerId = w.winnerId,
                            gameId = w.gameId,
                            playerId = w.playerId,
                            playerDisplayName = w.playerDisplayName,
                            cardId = w.cardId,
                            cardNumber = w.cardNumber,
                            patternId = w.patternId,
                            patternName = w.patternName,
                            winningNumber = w.winningNumber,
                            winningCallOrder = w.winningCallOrder,
                            matchedCells = PatternMaskSerializer.decodeMatchedCells(w.matchedCellsJson)
                                .map { (r, c) -> listOf(r, c) },
                            status = w.status,
                            detectedAt = w.detectedAt,
                            reviewedAt = w.reviewedAt,
                            overrideReason = w.overrideReason
                        )
                    )
                }
            }
        }

        // Phase 4: Admin Dispute or Disqualify Winner (with mandatory recorded reason)
        post("/api/admin/winners/{winnerId}/override") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val adminAuth = repository.authenticateToken(call.extractBearerToken(), SessionRole.ADMIN)
            if (adminAuth == null) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ApiErrorResponse("ADMIN_REQUIRED", "Valid administrator session token is required.", clock())
                )
                return@post
            }

            val winnerId = call.parameters["winnerId"].orEmpty()
            val req = call.receive<WinnerOverrideRequest>()
            val targetStatus = when (req.status.uppercase()) {
                WinnerStatus.DISPUTED.name -> WinnerStatus.DISPUTED
                WinnerStatus.DISQUALIFIED.name -> WinnerStatus.DISQUALIFIED
                else -> {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        ApiErrorResponse("INVALID_OVERRIDE_STATUS", "Override status must be DISPUTED or DISQUALIFIED.", clock())
                    )
                    return@post
                }
            }

            when (
                val res = engineRepository.reviewWinner(
                    winnerId = winnerId,
                    targetStatus = targetStatus,
                    reasonRaw = req.reason,
                    actorType = ActorType.ADMIN,
                    clientIp = clientIp
                )
            ) {
                is EngineResult.Failure -> call.respond(
                    HttpStatusCode.fromValue(res.httpCode),
                    ApiErrorResponse(res.errorCode, res.message, clock())
                )
                is EngineResult.Success -> {
                    val w = res.data.winner
                    BingoEventBroadcaster.broadcastWinnerReview(webSocketHub, w, res.data.eventType)
                    val tvSettings = currentTvSettings()
                    val trackerEntries = engineRepository.computeTvTrackerEntriesForGame(
                        gameId = w.gameId,
                        maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                        maxEntries = tvSettings.maxNearWinEntriesShown
                    )
                    BingoEventBroadcaster.broadcastTvProgressUpdate(
                        webSocketHub = webSocketHub,
                        gameId = w.gameId,
                        nearBingoCount = trackerEntries.count { it.isOneAway },
                        trackerEntries = trackerEntries,
                        reason = "WINNER_REVIEWED"
                    )
                    call.respond(
                        HttpStatusCode.OK,
                        WinnerRecordDto(
                            winnerId = w.winnerId,
                            gameId = w.gameId,
                            playerId = w.playerId,
                            playerDisplayName = w.playerDisplayName,
                            cardId = w.cardId,
                            cardNumber = w.cardNumber,
                            patternId = w.patternId,
                            patternName = w.patternName,
                            winningNumber = w.winningNumber,
                            winningCallOrder = w.winningCallOrder,
                            matchedCells = PatternMaskSerializer.decodeMatchedCells(w.matchedCellsJson)
                                .map { (r, c) -> listOf(r, c) },
                            status = w.status,
                            detectedAt = w.detectedAt,
                            reviewedAt = w.reviewedAt,
                            overrideReason = w.overrideReason
                        )
                    )
                }
            }
        }

        // Phase 5: Public Read-Only TV / Large-Screen Display State (LAN spectator board)
        get("/api/tv/state") {
            call.applySecurityHeaders(isHtml = false)
            val settings = repository.getOrCreateSettings()
            val game = repository.ensureActiveLobbyGame()
            val format = BingoFormat.fromStored(game.bingoFormat)
            val players = repository.getPlayersForCurrentGame()
            val cards = engineRepository.getCardsForGame(game.gameId)
            val calls = engineRepository.getCallsForGame(game.gameId)
            val activePatterns = engineRepository.getActivePatternsForGame(game.gameId)
            val winners = engineRepository.getWinnersForGame(game.gameId)
            val calledSet = calls.mapTo(HashSet()) { it.number }
            val snapshot = LiveMonitoringEngine.computeSnapshot(
                players = players,
                cards = cards,
                calledNumbers = calledSet,
                activePatterns = activePatterns,
                winners = winners
            )
            val tvSettings = currentTvSettings()
            val trackerEntries = LiveMonitoringEngine.computeTvTrackerEntries(
                players = players,
                cards = cards,
                calledNumbers = calledSet,
                activePatterns = activePatterns,
                winners = winners,
                format = format,
                maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                maxEntries = tvSettings.maxNearWinEntriesShown
            )
            val lastCall = calls.lastOrNull()
            call.respond(
                TvDisplayStateResponse(
                    serverName = settings.serverName,
                    phase = SERVER_CURRENT_PHASE,
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    title = game.title,
                    bingoFormat = game.bingoFormat,
                    gameStatus = game.status,
                    registeredPlayers = snapshot.registeredPlayers,
                    connectedPlayers = snapshot.connectedPlayers,
                    totalAssignedCards = snapshot.assignedCards,
                    calledCount = calls.size,
                    remainingCount = (format.maxNumber - calls.size).coerceAtLeast(0),
                    lastCalledNumber = lastCall?.number,
                    lastCalledLabel = lastCall?.callLabel,
                    nearBingoCount = snapshot.nearBingoCardCount,
                    activePatterns = activePatterns.map { p ->
                        WinningPatternDto(
                            patternId = p.patternId,
                            name = p.name,
                            bingoFormat = p.bingoFormat,
                            ruleType = p.ruleType,
                            patternMask = p.patternMask,
                            isPreset = p.isPreset
                        )
                    },
                    winners = winners.filter {
                        it.status == WinnerStatus.CONFIRMED.name || it.status == WinnerStatus.DETECTED.name
                    }.map { w ->
                        WinnerRecordDto(
                            winnerId = w.winnerId,
                            gameId = w.gameId,
                            playerId = w.playerId,
                            playerDisplayName = w.playerDisplayName,
                            cardId = w.cardId,
                            cardNumber = w.cardNumber,
                            patternId = w.patternId,
                            patternName = w.patternName,
                            winningNumber = w.winningNumber,
                            winningCallOrder = w.winningCallOrder,
                            matchedCells = PatternMaskSerializer.decodeMatchedCells(w.matchedCellsJson)
                                .map { (r, c) -> listOf(r, c) },
                            status = w.status,
                            detectedAt = w.detectedAt,
                            reviewedAt = w.reviewedAt,
                            overrideReason = null
                        )
                    },
                    calledNumbers = calls.map { c ->
                        CalledNumberDto(
                            callId = c.callId,
                            callOrder = c.callOrder,
                            number = c.number,
                            callLabel = c.callLabel,
                            calledBy = c.calledBy,
                            calledAt = c.calledAt
                        )
                    },
                    displaySettings = tvSettings.toDto(),
                    trackerEntries = trackerEntries.map { it.toDto() }
                )
            )
        }

        // Bingo Showtime: Admin-Only TV Display Settings & Test Controls
        get("/api/admin/tv/settings") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@get

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required for TV display settings.",
                        timestamp = clock()
                    )
                )
                return@get
            }

            call.respond(currentTvSettings().toDto())
        }

        post("/api/admin/tv/settings") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required to update TV display settings.",
                        timestamp = clock()
                    )
                )
                return@post
            }

            val req = call.receive<UpdateTvDisplaySettingsRequest>()
            val parsedMode = req.mode?.let { raw ->
                TvDisplayMode.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                    ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ApiErrorResponse(
                            errorCode = "INVALID_TV_MODE",
                            message = "TV mode must be CLASSIC, ROULETTE, or SHOWTIME.",
                            timestamp = clock()
                        )
                    )
            }

            val previous = currentTvSettings()
            val updated = updateTvSettings { s ->
                s.copy(
                    mode = parsedMode ?: s.mode,
                    animationDurationMs = req.animationDurationMs ?: s.animationDurationMs,
                    globeAnimationEnabled = req.globeAnimationEnabled ?: s.globeAnimationEnabled,
                    soundEffectsEnabled = req.soundEffectsEnabled ?: s.soundEffectsEnabled,
                    voiceAnnouncementsEnabled = req.voiceAnnouncementsEnabled ?: s.voiceAnnouncementsEnabled,
                    volumeLevel = req.volumeLevel ?: s.volumeLevel,
                    nearWinAnimationsEnabled = req.nearWinAnimationsEnabled ?: s.nearWinAnimationsEnabled,
                    nearWinBannerDurationMs = req.nearWinBannerDurationMs ?: s.nearWinBannerDurationMs,
                    winnerConfettiEnabled = req.winnerConfettiEnabled ?: s.winnerConfettiEnabled,
                    winnerCelebrationDurationMs = req.winnerCelebrationDurationMs ?: s.winnerCelebrationDurationMs,
                    showRecentNumbers = req.showRecentNumbers ?: s.showRecentNumbers,
                    showNumbersNeededToWin = req.showNumbersNeededToWin ?: s.showNumbersNeededToWin,
                    maxNearWinEntriesShown = req.maxNearWinEntriesShown ?: s.maxNearWinEntriesShown,
                    maxRemainingThreshold = req.maxRemainingThreshold ?: s.maxRemainingThreshold,
                    backgroundMusicEnabled = req.backgroundMusicEnabled ?: s.backgroundMusicEnabled,
                    lowPerformanceMode = req.lowPerformanceMode ?: s.lowPerformanceMode
                )
            }

            repository.recordAudit(
                actorType = ActorType.ADMIN,
                action = "TV_DISPLAY_SETTINGS_UPDATED",
                targetType = "TV_DISPLAY",
                targetId = "tv_settings",
                details = "mode=${updated.mode.name}, duration=${updated.animationDurationMs}ms, globe=${updated.globeAnimationEnabled}, sfx=${updated.soundEffectsEnabled}, voice=${updated.voiceAnnouncementsEnabled}, bgm=${updated.backgroundMusicEnabled}",
                clientIp = clientIp
            )

            val game = repository.ensureActiveLobbyGame()
            BingoEventBroadcaster.broadcastTvSettingsUpdated(webSocketHub, game.gameId, updated)
            if (updated.maxRemainingThreshold != previous.maxRemainingThreshold ||
                updated.maxNearWinEntriesShown != previous.maxNearWinEntriesShown
            ) {
                val trackerEntries = engineRepository.computeTvTrackerEntriesForGame(
                    gameId = game.gameId,
                    maxRemainingThreshold = updated.maxRemainingThreshold,
                    maxEntries = updated.maxNearWinEntriesShown
                )
                BingoEventBroadcaster.broadcastTvProgressUpdate(
                    webSocketHub = webSocketHub,
                    gameId = game.gameId,
                    nearBingoCount = trackerEntries.count { it.isOneAway },
                    trackerEntries = trackerEntries,
                    reason = "TV_SETTINGS_UPDATED"
                )
            }
            call.respond(HttpStatusCode.OK, updated.toDto())
        }

        post("/api/admin/tv/test-animation") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required to trigger TV test animation.",
                        timestamp = clock()
                    )
                )
                return@post
            }

            val game = repository.ensureActiveLobbyGame()
            BingoEventBroadcaster.broadcastTvTestEvent(webSocketHub, game.gameId, "TEST_ANIMATION")
            call.respond(
                HttpStatusCode.OK,
                buildJsonObject {
                    put("triggered", true)
                    put("kind", "TEST_ANIMATION")
                    put("gameId", game.gameId)
                }
            )
        }

        post("/api/admin/tv/test-announcement") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@post

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required to trigger TV test announcement.",
                        timestamp = clock()
                    )
                )
                return@post
            }

            val game = repository.ensureActiveLobbyGame()
            BingoEventBroadcaster.broadcastTvTestEvent(webSocketHub, game.gameId, "TEST_ANNOUNCEMENT")
            call.respond(
                HttpStatusCode.OK,
                buildJsonObject {
                    put("triggered", true)
                    put("kind", "TEST_ANNOUNCEMENT")
                    put("gameId", game.gameId)
                }
            )
        }

        // Phase 5: Admin-Only Live Monitoring Telemetry Endpoint (Per-Player & Per-Card Breakdown)
        get("/api/admin/monitoring") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@get

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required for live monitoring.",
                        timestamp = clock()
                    )
                )
                return@get
            }

            val game = repository.ensureActiveLobbyGame()
            val format = BingoFormat.fromStored(game.bingoFormat)
            val players = repository.getPlayersForCurrentGame()
            val cards = engineRepository.getCardsForGame(game.gameId)
            val calls = engineRepository.getCallsForGame(game.gameId)
            val activePatterns = engineRepository.getActivePatternsForGame(game.gameId)
            val winners = engineRepository.getWinnersForGame(game.gameId)
            val calledSet = calls.mapTo(HashSet()) { it.number }

            val snapshot = LiveMonitoringEngine.computeSnapshot(
                players = players,
                cards = cards,
                calledNumbers = calledSet,
                activePatterns = activePatterns,
                winners = winners
            )

            call.respond(
                LiveMonitoringResponse(
                    gameId = game.gameId,
                    gameCode = game.gameCode,
                    title = game.title,
                    bingoFormat = game.bingoFormat,
                    gameStatus = game.status,
                    calledCount = calls.size,
                    remainingCount = (format.maxNumber - calls.size).coerceAtLeast(0),
                    registeredPlayers = snapshot.registeredPlayers,
                    connectedPlayers = snapshot.connectedPlayers,
                    disconnectedPlayers = snapshot.disconnectedPlayers,
                    assignedCards = snapshot.assignedCards,
                    activeCards = snapshot.activeCards,
                    winningCards = snapshot.winningCards,
                    nearBingoCardCount = snapshot.nearBingoCardCount,
                    pendingWinnerCount = snapshot.pendingWinnerCount,
                    confirmedWinnerCount = snapshot.confirmedWinnerCount,
                    disputedWinnerCount = snapshot.disputedWinnerCount,
                    activePatterns = activePatterns.map { p ->
                        WinningPatternDto(
                            patternId = p.patternId,
                            name = p.name,
                            bingoFormat = p.bingoFormat,
                            ruleType = p.ruleType,
                            patternMask = p.patternMask,
                            isPreset = p.isPreset
                        )
                    },
                    players = snapshot.playerSummaries.map { summary ->
                        PlayerMonitoringDto(
                            playerId = summary.playerId,
                            displayName = summary.displayName,
                            connectionStatus = summary.connectionStatus.name,
                            lastSeenAt = summary.lastSeenAt,
                            assignedCardCount = summary.assignedCardCount,
                            activeCardCount = summary.activeCardCount,
                            winningCardCount = summary.winningCardCount,
                            nearBingoCardCount = summary.nearBingoCardCount,
                            bestRemainingToWin = summary.bestRemainingToWin,
                            bestPatternName = summary.bestPatternName,
                            cards = summary.cards.map { c ->
                                CardProgressDto(
                                    cardId = c.cardId,
                                    cardNumber = c.cardNumber,
                                    playerId = c.playerId,
                                    playerDisplayName = c.playerDisplayName,
                                    bingoFormat = c.bingoFormat.name,
                                    cardStatus = c.cardStatus.name,
                                    markedCount = c.markedCount,
                                    totalNumbers = c.totalNumbers,
                                    closestPatternName = c.closestPatternName,
                                    remainingToWin = c.remainingToWin,
                                    missingNumbers = c.missingNumbers,
                                    isNearBingo = c.isNearBingo,
                                    winStatus = c.winStatus?.name,
                                    winningPatternName = c.winningPatternName
                                )
                            }
                        )
                    }
                )
            )
        }

        // Phase 6: Admin-Only Database Health & Backup Summary Endpoint
        get("/api/admin/backup/summary") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@get

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required to inspect database health.",
                        timestamp = clock()
                    )
                )
                return@get
            }

            val mgr = backupManager
            if (mgr == null) {
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ApiErrorResponse("BACKUP_UNAVAILABLE", "Backup manager is not initialized.", clock())
                )
                return@get
            }

            val summary = mgr.getDatabaseSummary()
            call.respond(
                DatabaseSummaryResponse(
                    schemaVersion = summary.schemaVersion,
                    phase = SERVER_CURRENT_PHASE,
                    uptimeMs = (clock() - serverStartedAt).coerceAtLeast(0L),
                    gameCount = summary.gameCount,
                    playerCount = summary.playerCount,
                    cardCount = summary.cardCount,
                    callCount = summary.callCount,
                    customPatternCount = summary.customPatternCount,
                    winnerCount = summary.winnerCount,
                    auditLogCount = summary.auditLogCount
                )
            )
        }

        // Phase 6: Admin-Only Game History & Winner Records Endpoint
        get("/api/admin/games/history") {
            call.applySecurityHeaders(isHtml = false)
            val clientIp = call.clientAddress()
            if (!call.verifyOrigin(repository, clientIp)) return@get

            val token = call.extractBearerToken()
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                val playerAuth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                val status = if (playerAuth != null) HttpStatusCode.Forbidden else HttpStatusCode.Unauthorized
                call.respond(
                    status,
                    ApiErrorResponse(
                        errorCode = if (status == HttpStatusCode.Forbidden) "ADMIN_REQUIRED" else "UNAUTHORIZED",
                        message = "Administrator authentication is required to view game history.",
                        timestamp = clock()
                    )
                )
                return@get
            }

            val mgr = backupManager
            if (mgr == null) {
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ApiErrorResponse("HISTORY_UNAVAILABLE", "Backup and history manager is not initialized.", clock())
                )
                return@get
            }

            val history = mgr.getGameHistory()
            call.respond(
                GameHistoryResponse(
                    totalGames = history.size,
                    games = history.map { record ->
                        GameHistoryItemDto(
                            gameId = record.gameId,
                            gameCode = record.gameCode,
                            title = record.title,
                            bingoFormat = record.bingoFormat,
                            status = record.status,
                            maxCardsPerPlayer = record.maxCardsPerPlayer,
                            playerCount = record.playerCount,
                            cardCount = record.cardCount,
                            calledCount = record.calledCount,
                            createdAt = record.createdAt,
                            updatedAt = record.updatedAt,
                            winners = record.winners.map { w ->
                                GameHistoryWinnerDto(
                                    winnerId = w.winnerId,
                                    playerDisplayName = w.playerDisplayName,
                                    cardNumber = w.cardNumber,
                                    patternName = w.patternName,
                                    status = w.status,
                                    winningNumber = w.winningNumber,
                                    detectedAt = w.detectedAt
                                )
                            }
                        )
                    }
                )
            )
        }

        // Real-Time Player WebSocket Channel (/ws/player)
        webSocket("/ws/player") {
            val clientIp = call.clientAddress()
            if (!OriginValidator.isAllowedOrigin(
                    call.request.header(HttpHeaders.Origin),
                    call.request.header(HttpHeaders.Host)
                )
            ) {
                repository.recordAudit(
                    actorType = ActorType.SYSTEM,
                    action = "INVALID_ORIGIN_BLOCKED",
                    targetType = "WEBSOCKET",
                    targetId = "/ws/player",
                    details = "Rejected WebSocket upgrade with invalid Origin header.",
                    clientIp = clientIp
                )
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid Origin"))
                return@webSocket
            }

            val token = call.extractBearerToken() ?: call.request.queryParameters["token"]
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
            val player = auth?.player
            if (auth == null || player == null) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid or expired player token"))
                return@webSocket
            }

            val game = repository.ensureActiveLobbyGame()
            val wasConnected = player.connectionStatus == ConnectionStatus.CONNECTED.name
            val updatedPlayer = repository.markPlayerConnection(player.playerId, ConnectionStatus.CONNECTED, clientIp)
                ?: player
            val conn = webSocketHub.register(
                sessionId = auth.session.sessionId,
                role = SessionRole.PLAYER,
                playerId = player.playerId,
                socket = this
            )

            try {
                val syncPayload = buildStateSyncPayload(
                    repository = repository,
                    engineRepository = engineRepository,
                    gameId = game.gameId,
                    selfPlayerId = player.playerId
                )
                webSocketHub.sendToConnection(
                    conn,
                    webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, game.gameId, syncPayload)
                )

                if (!wasConnected) {
                    webSocketHub.broadcast(
                        eventType = ServerEventType.PLAYER_JOINED,
                        gameId = game.gameId,
                        payload = buildJsonObject {
                            put("playerId", updatedPlayer.playerId)
                            put("displayName", updatedPlayer.displayName)
                            put("connectionStatus", ConnectionStatus.CONNECTED.name)
                            put("reconnected", true)
                        }
                    )
                }

                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        val command = runCatching {
                            ServerJson.decodeFromString<ClientWsCommand>(frame.readText())
                        }.getOrNull() ?: continue

                        val stillValid = repository.authenticateToken(token, requiredRole = SessionRole.PLAYER)
                        if (stillValid == null) {
                            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Session expired or revoked"))
                            break
                        }

                        when (command.type.uppercase()) {
                            "PING" -> {
                                val current = repository.ensureActiveLobbyGame()
                                webSocketHub.sendToConnection(
                                    conn,
                                    webSocketHub.createEnvelope(
                                        ServerEventType.HEARTBEAT,
                                        current.gameId,
                                        buildJsonObject {
                                            put("serverTime", clock())
                                            command.clientTime?.let { put("echoClientTime", it) }
                                        }
                                    )
                                )
                            }

                            "REQUEST_SYNC" -> {
                                val current = repository.ensureActiveLobbyGame()
                                val currentPlayerId = stillValid.player?.playerId ?: player.playerId
                                webSocketHub.updatePlayerId(conn.connectionId, currentPlayerId)
                                val payload = buildStateSyncPayload(
                                    repository = repository,
                                    engineRepository = engineRepository,
                                    gameId = current.gameId,
                                    selfPlayerId = currentPlayerId
                                )
                                webSocketHub.sendToConnection(
                                    conn,
                                    webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, current.gameId, payload)
                                )
                            }
                        }
                    }
                }
            } finally {
                val activePlayerId = conn.playerId ?: player.playerId
                webSocketHub.unregister(conn.connectionId)
                if (!webSocketHub.hasActiveSocketForPlayer(activePlayerId)) {
                    val current = repository.ensureActiveLobbyGame()
                    repository.markPlayerConnection(activePlayerId, ConnectionStatus.DISCONNECTED, clientIp)
                    webSocketHub.broadcast(
                        eventType = ServerEventType.PLAYER_DISCONNECTED,
                        gameId = current.gameId,
                        payload = buildJsonObject {
                            put("playerId", activePlayerId)
                            put("displayName", player.displayName)
                            put("connectionStatus", ConnectionStatus.DISCONNECTED.name)
                        }
                    )
                }
            }
        }

        // Real-Time Administrator WebSocket Channel (/ws/admin)
        webSocket("/ws/admin") {
            val clientIp = call.clientAddress()
            if (!OriginValidator.isAllowedOrigin(
                    call.request.header(HttpHeaders.Origin),
                    call.request.header(HttpHeaders.Host)
                )
            ) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid Origin"))
                return@webSocket
            }

            val token = call.extractBearerToken() ?: call.request.queryParameters["token"]
            val auth = repository.authenticateToken(token, requiredRole = SessionRole.ADMIN)
            if (auth == null) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Admin authentication required"))
                return@webSocket
            }

            val game = repository.ensureActiveLobbyGame()
            val conn = webSocketHub.register(
                sessionId = auth.session.sessionId,
                role = SessionRole.ADMIN,
                playerId = null,
                socket = this
            )
            try {
                val syncPayload = buildStateSyncPayload(
                    repository = repository,
                    engineRepository = engineRepository,
                    gameId = game.gameId,
                    selfPlayerId = null
                )
                webSocketHub.sendToConnection(
                    conn,
                    webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, game.gameId, syncPayload)
                )

                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        val command = runCatching {
                            ServerJson.decodeFromString<ClientWsCommand>(frame.readText())
                        }.getOrNull() ?: continue
                        if (command.type.uppercase() == "REQUEST_SYNC") {
                            val current = repository.ensureActiveLobbyGame()
                            val payload = buildStateSyncPayload(
                                repository = repository,
                                engineRepository = engineRepository,
                                gameId = current.gameId,
                                selfPlayerId = null
                            )
                            webSocketHub.sendToConnection(
                                conn,
                                webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, current.gameId, payload)
                            )
                        }
                    }
                }
            } finally {
                webSocketHub.unregister(conn.connectionId)
            }
        }

        // Phase 5: Public Read-Only TV / Large-Screen Spectator WebSocket (/ws/tv)
        webSocket("/ws/tv") {
            if (!OriginValidator.isAllowedOrigin(
                    call.request.header(HttpHeaders.Origin),
                    call.request.header(HttpHeaders.Host)
                )
            ) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Invalid Origin"))
                return@webSocket
            }

            val game = repository.ensureActiveLobbyGame()
            val conn = webSocketHub.register(
                sessionId = "tv_${java.util.UUID.randomUUID()}",
                role = SessionRole.TV,
                playerId = null,
                socket = this
            )
            try {
                val tvSyncPayload = buildTvStateSyncPayload(
                    repository = repository,
                    engineRepository = engineRepository,
                    gameId = game.gameId,
                    tvSettings = currentTvSettings()
                )
                webSocketHub.sendToConnection(
                    conn,
                    webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, game.gameId, tvSyncPayload)
                )

                for (frame in incoming) {
                    if (frame is Frame.Text) {
                        val command = runCatching {
                            ServerJson.decodeFromString<ClientWsCommand>(frame.readText())
                        }.getOrNull() ?: continue
                        when (command.type.uppercase()) {
                            "PING" -> {
                                webSocketHub.sendToConnection(
                                    conn,
                                    webSocketHub.createEnvelope(
                                        ServerEventType.HEARTBEAT,
                                        game.gameId,
                                        buildJsonObject { put("serverTime", clock()) }
                                    )
                                )
                            }
                            "REQUEST_SYNC" -> {
                                val current = repository.ensureActiveLobbyGame()
                                val payload = buildTvStateSyncPayload(
                                    repository = repository,
                                    engineRepository = engineRepository,
                                    gameId = current.gameId,
                                    tvSettings = currentTvSettings()
                                )
                                webSocketHub.sendToConnection(
                                    conn,
                                    webSocketHub.createEnvelope(ServerEventType.STATE_SYNC, current.gameId, payload)
                                )
                            }
                        }
                    }
                }
            } finally {
                webSocketHub.unregister(conn.connectionId)
            }
        }
    }
}

internal suspend fun buildTvStateSyncPayload(
    repository: BingoServerRepository,
    engineRepository: BingoEngineRepository,
    gameId: String,
    tvSettings: TvDisplaySettings = TvDisplaySettings()
): JsonObject {
    val settings = repository.getOrCreateSettings()
    val game = repository.ensureActiveLobbyGame()
    val format = BingoFormat.fromStored(game.bingoFormat)
    val players = repository.getPlayersForCurrentGame()
    val cards = engineRepository.getCardsForGame(game.gameId)
    val calls = engineRepository.getCallsForGame(game.gameId)
    val activePatterns = engineRepository.getActivePatternsForGame(game.gameId)
    val winners = engineRepository.getWinnersForGame(game.gameId)
    val calledSet = calls.mapTo(HashSet()) { it.number }
    val snapshot = LiveMonitoringEngine.computeSnapshot(
        players = players,
        cards = cards,
        calledNumbers = calledSet,
        activePatterns = activePatterns,
        winners = winners
    )
    val trackerEntries = LiveMonitoringEngine.computeTvTrackerEntries(
        players = players,
        cards = cards,
        calledNumbers = calledSet,
        activePatterns = activePatterns,
        winners = winners,
        format = format,
        maxRemainingThreshold = tvSettings.maxRemainingThreshold,
        maxEntries = tvSettings.maxNearWinEntriesShown
    )
    val lastCall = calls.lastOrNull()

    return buildJsonObject {
        put("serverName", settings.serverName)
        put("phase", SERVER_CURRENT_PHASE)
        put("gameId", gameId)
        put("gameCode", game.gameCode)
        put("title", game.title)
        put("gameStatus", game.status)
        put("bingoFormat", game.bingoFormat)
        put("registeredPlayers", snapshot.registeredPlayers)
        put("connectedPlayers", snapshot.connectedPlayers)
        put("totalAssignedCards", snapshot.assignedCards)
        put("calledCount", calls.size)
        put("remainingCount", (format.maxNumber - calls.size).coerceAtLeast(0))
        put("nearBingoCount", snapshot.nearBingoCardCount)
        if (lastCall != null) {
            put("lastCalledNumber", lastCall.number)
            put("lastCalledLabel", lastCall.callLabel)
        }
        put(
            "activePatterns",
            buildJsonArray {
                activePatterns.forEach { p ->
                    add(
                        buildJsonObject {
                            put("patternId", p.patternId)
                            put("name", p.name)
                            put("ruleType", p.ruleType)
                        }
                    )
                }
            }
        )
        put(
            "winners",
            buildJsonArray {
                winners.filter {
                    it.status == WinnerStatus.CONFIRMED.name || it.status == WinnerStatus.DETECTED.name
                }.forEach { w ->
                    add(
                        buildJsonObject {
                            put("winnerId", w.winnerId)
                            put("playerDisplayName", w.playerDisplayName)
                            put("cardNumber", w.cardNumber)
                            put("patternName", w.patternName)
                            put("winningNumber", w.winningNumber)
                            put("status", w.status)
                        }
                    )
                }
            }
        )
        put(
            "calledNumbers",
            buildJsonArray {
                calls.forEach { c ->
                    add(
                        buildJsonObject {
                            put("callOrder", c.callOrder)
                            put("number", c.number)
                            put("callLabel", c.callLabel)
                            put("calledAt", c.calledAt)
                        }
                    )
                }
            }
        )
        put("displaySettings", tvSettings.toJsonObject())
        put("trackerEntries", trackerEntries.toJsonArray())
    }
}

internal suspend fun buildStateSyncPayload(
    repository: BingoServerRepository,
    engineRepository: BingoEngineRepository,
    gameId: String,
    selfPlayerId: String?
): JsonObject {
    val settings = repository.getOrCreateSettings()
    val game = repository.ensureActiveLobbyGame()
    val format = BingoFormat.fromStored(game.bingoFormat)
    val players = repository.getPlayersForCurrentGame().filterNot { it.isRevoked }
    val calls = engineRepository.getCallsForGame(game.gameId)
    val totalAssignedCards = engineRepository.countAssignedCardsForGame(game.gameId)
    val activePatterns = engineRepository.getActivePatternsForGame(game.gameId)
    val winners = engineRepository.getWinnersForGame(game.gameId)
    val lastCall = calls.lastOrNull()

    return buildJsonObject {
        put("serverName", settings.serverName)
        put("phase", SERVER_CURRENT_PHASE)
        put("gameId", gameId)
        put("gameCode", game.gameCode)
        put("gameStatus", game.status)
        put("bingoFormat", game.bingoFormat)
        put("maxCardsPerPlayer", game.maxCardsPerPlayer)
        put("totalAssignedCards", totalAssignedCards)
        put("calledCount", calls.size)
        put("remainingCount", (format.maxNumber - calls.size).coerceAtLeast(0))
        if (lastCall != null) {
            put("lastCalledNumber", lastCall.number)
            put("lastCalledLabel", lastCall.callLabel)
        }
        if (selfPlayerId != null) {
            put("selfPlayerId", selfPlayerId)
            put("myAssignedCardCount", engineRepository.getCardsForPlayer(game.gameId, selfPlayerId).size)
        }
        put("registeredPlayers", players.size)
        put("connectedPlayers", players.count { it.connectionStatus == ConnectionStatus.CONNECTED.name })
        put(
            "activePatterns",
            buildJsonArray {
                activePatterns.forEach { p ->
                    add(
                        buildJsonObject {
                            put("patternId", p.patternId)
                            put("name", p.name)
                            put("ruleType", p.ruleType)
                            put("patternMask", p.patternMask)
                        }
                    )
                }
            }
        )
        put(
            "winners",
            buildJsonArray {
                winners.forEach { w ->
                    add(
                        buildJsonObject {
                            put("winnerId", w.winnerId)
                            put("playerId", w.playerId)
                            put("playerDisplayName", w.playerDisplayName)
                            put("cardId", w.cardId)
                            put("cardNumber", w.cardNumber)
                            put("patternId", w.patternId)
                            put("patternName", w.patternName)
                            put("winningNumber", w.winningNumber)
                            put("matchedCells", buildJsonArray {
                                PatternMaskSerializer.decodeMatchedCells(w.matchedCellsJson).forEach { (r, c) ->
                                    add(buildJsonArray {
                                        add(kotlinx.serialization.json.JsonPrimitive(r))
                                        add(kotlinx.serialization.json.JsonPrimitive(c))
                                    })
                                }
                            })
                            put("status", w.status)
                            w.overrideReason?.let { put("overrideReason", it) }
                        }
                    )
                }
            }
        )
        put(
            "calledNumbers",
            buildJsonArray {
                calls.forEach { c ->
                    add(
                        buildJsonObject {
                            put("callOrder", c.callOrder)
                            put("number", c.number)
                            put("callLabel", c.callLabel)
                            put("calledAt", c.calledAt)
                        }
                    )
                }
            }
        )
        put(
            "players",
            buildJsonArray {
                players.forEach { p ->
                    add(
                        buildJsonObject {
                            put("playerId", p.playerId)
                            put("displayName", p.displayName)
                            put("connectionStatus", p.connectionStatus)
                            put("joinedAt", p.joinedAt)
                            put("lastSeenAt", p.lastSeenAt)
                        }
                    )
                }
            }
        )
    }
}

private fun ApplicationCall.extractBearerToken(): String? {
    val authHeader = request.header(HttpHeaders.Authorization) ?: return null
    if (!authHeader.startsWith("Bearer ", ignoreCase = true)) return null
    return authHeader.substring(7).trim().takeIf { it.isNotEmpty() }
}

private fun ApplicationCall.clientAddress(): String =
    request.origin.remoteAddress.ifBlank { "unknown" }

private suspend fun ApplicationCall.verifyOrigin(
    repository: BingoServerRepository,
    clientIp: String
): Boolean {
    val origin = request.header(HttpHeaders.Origin)
    val host = request.header(HttpHeaders.Host)
    if (!OriginValidator.isAllowedOrigin(origin, host)) {
        repository.recordAudit(
            actorType = ActorType.SYSTEM,
            action = "INVALID_ORIGIN_BLOCKED",
            targetType = "HTTP",
            details = "Blocked cross-origin request from Origin='$origin' targeting Host='$host'.",
            clientIp = clientIp
        )
        respond(
            HttpStatusCode.Forbidden,
            ApiErrorResponse("INVALID_ORIGIN", "Cross-origin requests are not permitted.")
        )
        return false
    }
    return true
}

private fun ApplicationCall.applySecurityHeaders(isHtml: Boolean) {
    response.header("X-Content-Type-Options", "nosniff")
    response.header("X-Frame-Options", "DENY")
    response.header("Referrer-Policy", "no-referrer")
    response.header("Cache-Control", "no-store, no-cache, must-revalidate")
    response.header("Pragma", "no-cache")
    if (isHtml) {
        response.header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self' ws: wss:; img-src 'self' data:; object-src 'none'; frame-ancestors 'none';"
        )
    }
}
