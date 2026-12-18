package com.example.di

import android.content.Context
import androidx.core.content.ContextCompat
import com.example.data.backup.DatabaseBackupManager
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.DisplayManagementRepository
import com.example.data.repository.TvDisplaySettingsStore
import com.example.engine.AutoCallerController
import com.example.engine.BingoVoiceAnnouncer
import com.example.domain.model.BingoFormat
import com.example.network.LocalNetworkMonitor
import com.example.security.RateLimiter
import com.example.server.AndroidWebAssetProvider
import com.example.server.BingoServerService
import com.example.server.EmbeddedBingoServer
import com.example.server.ServerJson
import com.example.server.WebSocketHub

/**
 * Application-scoped dependency container using constructor injection.
 */
class AppContainer(private val appContext: Context) {
    val database: BingoServerDatabase = BingoServerDatabase.create(appContext)
    val repository: BingoServerRepository = BingoServerRepository(database)
    val engineRepository: BingoEngineRepository = BingoEngineRepository(database)
    val displayRepository: DisplayManagementRepository = DisplayManagementRepository(database)
    val backupManager: DatabaseBackupManager = DatabaseBackupManager(database)
    val rateLimiter: RateLimiter = RateLimiter()
    val webSocketHub: WebSocketHub = WebSocketHub(ServerJson)
    val tvDisplaySettingsStore: TvDisplaySettingsStore = TvDisplaySettingsStore(appContext)
    val voiceAnnouncer: BingoVoiceAnnouncer = BingoVoiceAnnouncer(appContext)
    val autoCallerController: AutoCallerController = AutoCallerController(
        engineRepository = engineRepository,
        webSocketHub = webSocketHub,
        tvSettingsStore = tvDisplaySettingsStore,
        onCallCommitted = { outcome ->
            val format = BingoFormat.fromStored(outcome.game.bingoFormat)
            voiceAnnouncer.announceNumberCall(outcome.calledNumber, format)
            if (outcome.detectedWinners.isNotEmpty()) {
                voiceAnnouncer.announceDetectedWinners(outcome.detectedWinners)
            }
        }
    )
    val networkMonitor: LocalNetworkMonitor = LocalNetworkMonitor(appContext)
    val embeddedServer: EmbeddedBingoServer = EmbeddedBingoServer(
        repository = repository,
        engineRepository = engineRepository,
        backupManager = backupManager,
        webSocketHub = webSocketHub,
        rateLimiter = rateLimiter,
        assetProvider = AndroidWebAssetProvider(appContext),
        autoCallerController = autoCallerController,
        tvSettingsStore = tvDisplaySettingsStore,
        displayRepository = displayRepository
    )

    fun startServerService(port: Int) {
        val intent = BingoServerService.startServiceIntent(appContext, port)
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (t: Throwable) {
            embeddedServer.reportStartupError(
                port = port,
                message = t.localizedMessage ?: "Unable to start foreground server service."
            )
        }
    }

    fun stopServerService() {
        val intent = BingoServerService.stopServiceIntent(appContext)
        runCatching { appContext.startService(intent) }
    }
}
