package com.example.server

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.DatabaseBackupManager
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.BingoServerRepository
import com.example.domain.model.ServerLifecycleStatus
import com.example.engine.AutoCallerController
import com.example.security.RateLimiter
import io.ktor.http.ContentType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddedBingoServerTest {

    private lateinit var database: BingoServerDatabase
    private lateinit var server: EmbeddedBingoServer

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Omit allowMainThreadQueries() to exercise real Android Room background threading.
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java).build()
        val repo = BingoServerRepository(database)
        val engineRepo = BingoEngineRepository(database)
        val backupManager = DatabaseBackupManager(database)
        val hub = WebSocketHub(ServerJson)
        val autoCaller = AutoCallerController(engineRepo, hub)
        val assets = object : StaticWebAssetProvider {
            override fun readAsset(fileName: String): Pair<String, ContentType>? =
                if (fileName == "index.html") "<html>Bingo OK</html>" to ContentType.Text.Html else null
        }
        server = EmbeddedBingoServer(
            repository = repo,
            engineRepository = engineRepo,
            backupManager = backupManager,
            webSocketHub = hub,
            rateLimiter = RateLimiter(),
            assetProvider = assets,
            autoCallerController = autoCaller
        )
    }

    @After
    fun tearDown() {
        runBlocking { server.stop("test cleanup") }
        database.close()
    }

    @Test
    fun start_transitionsToRunningAndServesHealthAndPlayerPage() = runBlocking {
        val freePort = ServerSocket(0).use { it.localPort }

        val result = withTimeout(5_000L) {
            server.start(port = freePort, recovered = false)
        }

        assertTrue("Expected server start success, got: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(ServerLifecycleStatus.RUNNING, server.runtimeState.value.status)
        assertEquals(freePort, server.runtimeState.value.port)
        assertNotNull(server.runtimeState.value.startedAt)

        val healthConn = URL("http://127.0.0.1:$freePort/api/health").openConnection() as HttpURLConnection
        healthConn.connectTimeout = 3000
        healthConn.readTimeout = 3000
        assertEquals(200, healthConn.responseCode)
        val healthBody = healthConn.inputStream.bufferedReader().use { it.readText() }
        assertTrue(healthBody.contains("\"status\":\"OK\""))
        healthConn.disconnect()

        val rootConn = URL("http://127.0.0.1:$freePort/").openConnection() as HttpURLConnection
        rootConn.connectTimeout = 3000
        rootConn.readTimeout = 3000
        assertEquals(200, rootConn.responseCode)
        val rootBody = rootConn.inputStream.bufferedReader().use { it.readText() }
        assertTrue(rootBody.contains("Bingo OK"))
        rootConn.disconnect()
    }

    @Test
    fun stopAndRestart_releasesPortAndReturnsToRunning() = runBlocking {
        val freePort = ServerSocket(0).use { it.localPort }

        val firstStart = withTimeout(5_000L) { server.start(port = freePort) }
        assertTrue(firstStart.isSuccess)
        assertEquals(ServerLifecycleStatus.RUNNING, server.runtimeState.value.status)

        withTimeout(5_000L) { server.stop("test restart") }
        assertEquals(ServerLifecycleStatus.STOPPED, server.runtimeState.value.status)

        val secondStart = withTimeout(5_000L) { server.start(port = freePort) }
        assertTrue("Expected restart success, got: ${secondStart.exceptionOrNull()}", secondStart.isSuccess)
        assertEquals(ServerLifecycleStatus.RUNNING, server.runtimeState.value.status)
    }

    @Test
    fun start_onPortAlreadyInUse_transitionsToErrorInsteadOfSpinning() = runBlocking {
        ServerSocket(0).use { occupiedSocket ->
            val busyPort = occupiedSocket.localPort

            val result = withTimeout(5_000L) { server.start(port = busyPort) }

            assertTrue(result.isFailure)
            assertEquals(ServerLifecycleStatus.ERROR, server.runtimeState.value.status)
            assertTrue(
                server.runtimeState.value.errorMessage.orEmpty().contains("already in use", ignoreCase = true)
            )
        }
    }
}
