package com.example.server

import com.example.data.backup.DatabaseBackupManager
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.DisplayManagementRepository
import com.example.data.repository.TvDisplaySettingsStore
import com.example.domain.model.ServerLifecycleStatus
import com.example.domain.model.ServerRuntimeState
import com.example.engine.AutoCallerController
import com.example.security.RateLimiter
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * Lifecycle manager for the embedded Ktor CIO server running on the Android host device.
 */
class EmbeddedBingoServer(
    private val repository: BingoServerRepository,
    private val engineRepository: BingoEngineRepository,
    private val backupManager: DatabaseBackupManager,
    val webSocketHub: WebSocketHub,
    private val rateLimiter: RateLimiter,
    private val assetProvider: StaticWebAssetProvider,
    private val autoCallerController: AutoCallerController,
    private val tvSettingsStore: TvDisplaySettingsStore? = null,
    private val displayRepository: DisplayManagementRepository? = null
) {
    private val lifecycleMutex = Mutex()
    private var serverEngine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    private val _runtimeState = MutableStateFlow(ServerRuntimeState())
    val runtimeState: StateFlow<ServerRuntimeState> = _runtimeState.asStateFlow()

    /**
     * Creates the Ktor CIO engine outside any CoroutineScope receiver so Kotlin resolves
     * the top-level `embeddedServer` (independent lifecycle) instead of `CoroutineScope.embeddedServer`,
     * which would otherwise attach the long-lived server jobs to `withContext` and block startup forever.
     */
    private fun createEngine(
        port: Int,
        startedAt: Long
    ): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration> {
        return embeddedServer(CIO, host = "0.0.0.0", port = port) {
            configureBingoServer(
                repository = repository,
                engineRepository = engineRepository,
                backupManager = backupManager,
                webSocketHub = webSocketHub,
                rateLimiter = rateLimiter,
                assetProvider = assetProvider,
                autoCallerController = autoCallerController,
                tvSettingsStore = tvSettingsStore,
                displayRepository = displayRepository,
                serverStartedAt = startedAt
            )
        }
    }

    suspend fun start(port: Int, recovered: Boolean = false): Result<Unit> = lifecycleMutex.withLock {
        if (serverEngine != null && _runtimeState.value.status == ServerLifecycleStatus.RUNNING) {
            return Result.success(Unit)
        }
        _runtimeState.value = ServerRuntimeState(
            status = ServerLifecycleStatus.STARTING,
            port = port,
            errorMessage = null
        )
        var startedEngine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
        return try {
            withTimeout(STARTUP_TIMEOUT_MS) {
                val startedAt = System.currentTimeMillis()
                repository.prepareServerStartup(recovered = recovered, port = port)
                displayRepository?.markAllDisplaysDisconnectedOnRestart()
                val engine = withContext(Dispatchers.IO) {
                    verifyPortAvailable(port)
                    val created = createEngine(port = port, startedAt = startedAt)
                    created.start(wait = false)
                    created
                }
                startedEngine = engine
                repository.setServerDesiredRunning(true)
                serverEngine = engine
                _runtimeState.value = ServerRuntimeState(
                    status = ServerLifecycleStatus.RUNNING,
                    port = port,
                    startedAt = startedAt,
                    errorMessage = null
                )
            }
            Result.success(Unit)
        } catch (e: TimeoutCancellationException) {
            cleanupFailedEngine(startedEngine)
            serverEngine = null
            _runtimeState.value = ServerRuntimeState(
                status = ServerLifecycleStatus.ERROR,
                port = port,
                errorMessage = "Server startup timed out on port $port. Please try again or choose another port in Settings."
            )
            Result.failure(e)
        } catch (e: CancellationException) {
            cleanupFailedEngine(startedEngine)
            serverEngine = null
            if (!currentCoroutineContext().isActive && !hasBindException(e)) {
                _runtimeState.value = ServerRuntimeState(
                    status = ServerLifecycleStatus.STOPPED,
                    port = port,
                    startedAt = null,
                    errorMessage = null
                )
                throw e
            }
            val message = buildStartupErrorMessage(port, e)
            _runtimeState.value = ServerRuntimeState(
                status = ServerLifecycleStatus.ERROR,
                port = port,
                errorMessage = message
            )
            Result.failure(e)
        } catch (t: Throwable) {
            cleanupFailedEngine(startedEngine)
            serverEngine = null
            val message = buildStartupErrorMessage(port, t)
            _runtimeState.value = ServerRuntimeState(
                status = ServerLifecycleStatus.ERROR,
                port = port,
                errorMessage = message
            )
            Result.failure(t)
        }
    }

    fun reportStartupError(port: Int, message: String) {
        if (_runtimeState.value.status != ServerLifecycleStatus.RUNNING) {
            _runtimeState.value = ServerRuntimeState(
                status = ServerLifecycleStatus.ERROR,
                port = port,
                startedAt = null,
                errorMessage = message
            )
        }
    }

    suspend fun stop(reason: String = "Stopped by administrator"): Unit = lifecycleMutex.withLock {
        autoCallerController.stop()
        val engine = serverEngine
        serverEngine = null
        val activeGame = runCatching { repository.ensureActiveLobbyGame() }.getOrNull()
        if (activeGame != null) {
            webSocketHub.disconnectAll(activeGame.gameId, reason)
        }
        if (engine != null) {
            withContext(Dispatchers.IO) {
                runCatching { engine.stop(gracePeriodMillis = 500, timeoutMillis = 1500) }
            }
        }
        runCatching {
            repository.setServerDesiredRunning(false)
            repository.recordServerStopped(reason)
            displayRepository?.markAllDisplaysDisconnectedOnRestart()
        }
        _runtimeState.value = ServerRuntimeState(
            status = ServerLifecycleStatus.STOPPED,
            port = _runtimeState.value.port,
            startedAt = null,
            errorMessage = null
        )
    }

    suspend fun revokePlayerAndDisconnect(playerId: String): Boolean {
        val game = repository.ensureActiveLobbyGame()
        val ok = repository.revokePlayerSession(playerId)
        if (ok) {
            webSocketHub.disconnectPlayer(playerId, game.gameId, "Session revoked by host")
        }
        return ok
    }

    suspend fun revokeAllAndDisconnect(): Int {
        val game = repository.ensureActiveLobbyGame()
        val count = repository.revokeAllActiveSessions()
        webSocketHub.disconnectAll(game.gameId, "All sessions revoked by host")
        return count
    }

    private fun cleanupFailedEngine(
        engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>?
    ) {
        if (engine != null) {
            runCatching { engine.stop(gracePeriodMillis = 100, timeoutMillis = 500) }
        }
    }

    private fun verifyPortAvailable(port: Int) {
        ServerSocket().use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress("0.0.0.0", port))
        }
    }

    private fun buildStartupErrorMessage(port: Int, throwable: Throwable): String = when {
        hasBindException(throwable) ->
            "Port $port is already in use on this device. Change the port in Settings."
        else -> throwable.localizedMessage ?: "Failed to start server on port $port"
    }

    private fun hasBindException(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        while (current != null) {
            if (current is BindException) return true
            current = current.cause
        }
        return false
    }

    companion object {
        private const val STARTUP_TIMEOUT_MS = 15_000L
    }
}
