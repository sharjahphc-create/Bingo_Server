package com.example.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.BingoServerApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the embedded Ktor Bingo Server active while the host
 * device runs in the background, and supports automatic START_STICKY recovery.
 */
class BingoServerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationUpdateJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as BingoServerApp).container
        val action = intent?.action

        if (action == ACTION_STOP) {
            notificationUpdateJob?.cancel()
            serviceScope.launch {
                container.embeddedServer.stop("Stopped from notification")
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val isSystemRecovery = intent == null
        val requestedPort = intent?.getIntExtra(EXTRA_PORT, -1) ?: -1

        val initialNotification = buildNotification(
            urlText = "Starting local server...",
            connectedPlayers = 0
        )
        runCatching { startForegroundSafely(initialNotification) }

        serviceScope.launch {
            var resolvedPort = if (requestedPort in 1024..65535) requestedPort else 8080
            try {
                val settings = container.repository.getOrCreateSettings()
                if (isSystemRecovery && !settings.serverDesiredRunning) {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                    return@launch
                }
                resolvedPort = if (requestedPort in 1024..65535) requestedPort else settings.port
                container.networkMonitor.refresh()
                val result = container.embeddedServer.start(port = resolvedPort, recovered = isSystemRecovery)
                if (result.isFailure) {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                    return@launch
                }
                observeNotificationUpdates(resolvedPort)
            } catch (t: Throwable) {
                container.embeddedServer.reportStartupError(
                    port = resolvedPort,
                    message = t.localizedMessage ?: "Failed to start server service."
                )
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }

        return START_STICKY
    }

    private fun observeNotificationUpdates(port: Int) {
        notificationUpdateJob?.cancel()
        val container = (application as BingoServerApp).container
        notificationUpdateJob = serviceScope.launch {
            combine(
                container.networkMonitor.networkInfo,
                container.repository.currentGamePlayersFlow
            ) { networkInfo, players ->
                val url = networkInfo.buildUrl(port) ?: "Port $port (No local Wi-Fi/Hotspot IP)"
                val connected = players.count { !it.isRevoked && it.connectionStatus == "CONNECTED" }
                url to connected
            }.collect { (urlText, connectedCount) ->
                runCatching {
                    val notification = buildNotification(urlText, connectedCount)
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.notify(NOTIFICATION_ID, notification)
                }
            }
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(urlText: String, connectedPlayers: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, BingoServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bingo_server)
            .setContentTitle(getString(R.string.notif_title_running))
            .setContentText("$urlText • $connectedPlayers connected")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notif_action_stop),
                stopPending
            )
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        notificationUpdateJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "bingo_server_status_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.example.server.ACTION_START"
        const val ACTION_STOP = "com.example.server.ACTION_STOP"
        const val EXTRA_PORT = "extra_port"

        fun startServiceIntent(context: Context, port: Int): Intent =
            Intent(context, BingoServerService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PORT, port)
            }

        fun stopServiceIntent(context: Context): Intent =
            Intent(context, BingoServerService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
