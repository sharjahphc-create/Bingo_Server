package com.example.server

import com.example.domain.model.DisplaySubscriptionCategory
import com.example.domain.model.ServerEventType
import com.example.domain.model.SessionRole
import com.example.server.protocol.ServerEventEnvelope
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized real-time WebSocket hub managing authenticated player, admin, and selective TV sockets
 * and dispatching structured ServerEventEnvelope broadcasts.
 */
class WebSocketHub(
    private val json: Json,
    private val clock: () -> Long = System::currentTimeMillis
) {
    data class ClientConnection(
        val connectionId: String,
        val sessionId: String,
        val role: SessionRole,
        @Volatile var playerId: String?,
        val socket: WebSocketSession,
        @Volatile var displayId: String? = null,
        @Volatile var subscriptionCategories: Set<DisplaySubscriptionCategory> = DisplaySubscriptionCategory.entries.toSet()
    )

    private val connections = ConcurrentHashMap<String, ClientConnection>()
    private val _activeConnectionCount = MutableStateFlow(0)
    val activeConnectionCount: StateFlow<Int> = _activeConnectionCount.asStateFlow()

    fun register(
        sessionId: String,
        role: SessionRole,
        playerId: String?,
        socket: WebSocketSession,
        displayId: String? = null,
        subscriptionCategories: Set<DisplaySubscriptionCategory> = DisplaySubscriptionCategory.entries.toSet()
    ): ClientConnection {
        val connection = ClientConnection(
            connectionId = UUID.randomUUID().toString(),
            sessionId = sessionId,
            role = role,
            playerId = playerId,
            socket = socket,
            displayId = displayId,
            subscriptionCategories = subscriptionCategories
        )
        connections[connection.connectionId] = connection
        _activeConnectionCount.value = connections.size
        return connection
    }

    fun unregister(connectionId: String) {
        connections.remove(connectionId)
        _activeConnectionCount.value = connections.size
    }

    fun listConnections(): List<ClientConnection> = connections.values.toList()

    fun updatePlayerId(connectionId: String, newPlayerId: String?) {
        connections[connectionId]?.playerId = newPlayerId
    }

    fun updateDisplaySubscriptions(displayId: String, subscriptions: Set<DisplaySubscriptionCategory>) {
        connections.values
            .filter { it.role == SessionRole.TV && it.displayId == displayId }
            .forEach { it.subscriptionCategories = subscriptions }
    }

    fun hasActiveSocketForPlayer(playerId: String): Boolean =
        connections.values.any { it.playerId == playerId }

    fun hasActiveSocketForDisplay(displayId: String): Boolean =
        connections.values.any { it.role == SessionRole.TV && it.displayId == displayId }

    fun createEnvelope(
        eventType: ServerEventType,
        gameId: String,
        payload: JsonObject
    ): ServerEventEnvelope = ServerEventEnvelope(
        eventId = UUID.randomUUID().toString(),
        eventType = eventType,
        gameId = gameId,
        timestamp = clock(),
        payload = payload
    )

    suspend fun sendToConnection(connection: ClientConnection, envelope: ServerEventEnvelope) {
        val encoded = json.encodeToString(envelope)
        runCatching {
            connection.socket.send(Frame.Text(encoded))
        }.onFailure {
            unregister(connection.connectionId)
        }
    }

    suspend fun broadcast(
        eventType: ServerEventType,
        gameId: String,
        payload: JsonObject,
        roles: Set<SessionRole> = setOf(SessionRole.PLAYER, SessionRole.ADMIN, SessionRole.TV)
    ) {
        val envelope = createEnvelope(eventType, gameId, payload)
        val encoded = json.encodeToString(envelope)
        val targets = connections.values.filter { it.role in roles }
        for (client in targets) {
            runCatching {
                client.socket.send(Frame.Text(encoded))
            }.onFailure {
                unregister(client.connectionId)
            }
        }
    }

    suspend fun sendToPlayer(
        playerId: String,
        eventType: ServerEventType,
        gameId: String,
        payload: JsonObject
    ) {
        val envelope = createEnvelope(eventType, gameId, payload)
        val encoded = json.encodeToString(envelope)
        val targets = connections.values.filter { it.role == SessionRole.PLAYER && it.playerId == playerId }
        for (client in targets) {
            runCatching {
                client.socket.send(Frame.Text(encoded))
            }.onFailure {
                unregister(client.connectionId)
            }
        }
    }

    suspend fun sendToDisplay(
        displayId: String,
        eventType: ServerEventType,
        gameId: String,
        payload: JsonObject
    ) {
        val envelope = createEnvelope(eventType, gameId, payload)
        val encoded = json.encodeToString(envelope)
        val targets = connections.values.filter { it.role == SessionRole.TV && it.displayId == displayId }
        for (client in targets) {
            runCatching {
                client.socket.send(Frame.Text(encoded))
            }.onFailure {
                unregister(client.connectionId)
            }
        }
    }

    suspend fun broadcastToTvDisplays(
        eventType: ServerEventType,
        gameId: String,
        requiredCategory: DisplaySubscriptionCategory? = null,
        payloadForConnection: (ClientConnection) -> JsonObject
    ) {
        val targets = connections.values.filter { conn ->
            conn.role == SessionRole.TV && (
                requiredCategory == null ||
                    conn.displayId == null ||
                    requiredCategory in conn.subscriptionCategories
                )
        }
        for (client in targets) {
            val payload = payloadForConnection(client)
            val envelope = createEnvelope(eventType, gameId, payload)
            val encoded = json.encodeToString(envelope)
            runCatching {
                client.socket.send(Frame.Text(encoded))
            }.onFailure {
                unregister(client.connectionId)
            }
        }
    }

    suspend fun disconnectPlayer(playerId: String, gameId: String, reason: String) {
        val targets = connections.values.filter { it.playerId == playerId }
        closeTargets(targets, gameId, reason)
    }

    suspend fun disconnectDisplay(displayId: String, gameId: String, reason: String) {
        val targets = connections.values.filter { it.role == SessionRole.TV && it.displayId == displayId }
        closeTargets(targets, gameId, reason)
    }

    suspend fun disconnectSession(sessionId: String, gameId: String, reason: String) {
        val targets = connections.values.filter { it.sessionId == sessionId }
        closeTargets(targets, gameId, reason)
    }

    suspend fun disconnectPlayerSockets(gameId: String, reason: String) {
        val targets = connections.values.filter { it.role == SessionRole.PLAYER }
        closeTargets(targets, gameId, reason)
    }

    suspend fun disconnectAll(gameId: String, reason: String) {
        val targets = connections.values.toList()
        closeTargets(targets, gameId, reason)
    }

    private suspend fun closeTargets(
        targets: List<ClientConnection>,
        gameId: String,
        reason: String
    ) {
        if (targets.isEmpty()) return
        val envelope = createEnvelope(
            eventType = ServerEventType.SESSION_REVOKED,
            gameId = gameId,
            payload = buildJsonObject { put("reason", reason) }
        )
        val encoded = json.encodeToString(envelope)
        for (client in targets) {
            runCatching {
                client.socket.send(Frame.Text(encoded))
                client.socket.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, reason))
            }
            unregister(client.connectionId)
        }
    }
}
