package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BingoServerDatabase
import com.example.data.repository.AdminAuthResult
import com.example.data.repository.BingoServerRepository
import com.example.data.repository.JoinResult
import com.example.domain.model.ConnectionStatus
import com.example.domain.model.SessionRole
import com.example.network.QrCodeGenerator
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BingoServerRepositoryTest {

    private lateinit var database: BingoServerDatabase
    private var currentTime = 1_700_000_000_000L
    private lateinit var repository: BingoServerRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, BingoServerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BingoServerRepository(database, clock = { currentTime })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun adminPinConfiguration_hashesPinAndAuthenticatesSession() = runTest {
        val pinSetup = repository.configureInitialAdminPin("4826")
        assertTrue(pinSetup.isSuccess)

        val settings = repository.getOrCreateSettings()
        assertTrue(settings.isAdminPinConfigured)
        assertFalse("PIN must not be stored in plaintext", settings.adminPinHash == "4826")

        val badAuth = repository.authenticateAdminPin("0000", "192.168.1.5")
        assertTrue(badAuth is AdminAuthResult.Failure)

        val goodAuth = repository.authenticateAdminPin("4826", "192.168.1.5")
        assertTrue(goodAuth is AdminAuthResult.Success)
        val token = (goodAuth as AdminAuthResult.Success).rawSessionToken

        val verified = repository.authenticateToken(token, SessionRole.ADMIN)
        assertNotNull(verified)
        assertEquals(SessionRole.ADMIN.name, verified?.session?.role)
    }

    @Test
    fun playerJoinReconnectRevokeAndServerRecovery_workEndToEnd() = runTest {
        val game = repository.prepareServerStartup(recovered = false, port = 8080)

        // Two distinct players register
        val join1 = repository.joinOrReconnectPlayer("Alice", game.gameCode, null, "192.168.1.10")
        assertTrue(join1 is JoinResult.Success)
        val alice = join1 as JoinResult.Success

        val join2 = repository.joinOrReconnectPlayer("Bob", game.gameCode, null, "192.168.1.11")
        assertTrue(join2 is JoinResult.Success)

        // Duplicate name rejected (case-insensitive)
        val duplicate = repository.joinOrReconnectPlayer("alice", game.gameCode, null, "192.168.1.12")
        assertTrue(duplicate is JoinResult.Failure)
        assertEquals(409, (duplicate as JoinResult.Failure).code)

        assertEquals(2, repository.countRegisteredPlayers(game.gameId))
        assertEquals(2, repository.countConnectedPlayers(game.gameId))

        // Simulate server crash & restart recovery: connected flags reset, players & tokens preserved
        currentTime += 5_000L
        repository.prepareServerStartup(recovered = true, port = 8080)
        assertEquals(2, repository.countRegisteredPlayers(game.gameId))
        assertEquals(0, repository.countConnectedPlayers(game.gameId))

        // Alice reconnects seamlessly with her original token
        val reconnect = repository.joinOrReconnectPlayer(null, null, alice.rawSessionToken, "192.168.1.10")
        assertTrue(reconnect is JoinResult.Success)
        assertTrue((reconnect as JoinResult.Success).reconnected)
        assertEquals(ConnectionStatus.CONNECTED.name, reconnect.player.connectionStatus)
        assertEquals(1, repository.countConnectedPlayers(game.gameId))

        // Revoking Alice invalidates her session token immediately
        assertTrue(repository.revokePlayerSession(alice.player.playerId))
        assertNull(repository.authenticateToken(alice.rawSessionToken, SessionRole.PLAYER))

        val reconnectAfterRevoke =
            repository.joinOrReconnectPlayer(null, null, alice.rawSessionToken, "192.168.1.10")
        assertTrue(reconnectAfterRevoke is JoinResult.Failure)
        assertEquals(401, (reconnectAfterRevoke as JoinResult.Failure).code)

        // Audit logs recorded the full lifecycle
        val logs = database.auditLogDao().getRecentLogs(50)
        assertTrue(logs.any { it.action == "SERVER_STARTED" })
        assertTrue(logs.any { it.action == "SERVER_RECOVERED" })
        assertTrue(logs.any { it.action == "PLAYER_JOINED" })
        assertTrue(logs.any { it.action == "PLAYER_RECONNECTED" })
        assertTrue(logs.any { it.action == "SESSION_REVOKED" })
    }

    @Test
    fun sessionExpiration_blocksExpiredTokens() = runTest {
        val game = repository.ensureActiveLobbyGame()
        val join = repository.joinOrReconnectPlayer("Charlie", game.gameCode, null, "192.168.1.20")
            as JoinResult.Success

        assertNotNull(repository.authenticateToken(join.rawSessionToken, SessionRole.PLAYER))

        // Advance time beyond expiry
        currentTime = join.expiresAt + 1_000L
        assertNull(repository.authenticateToken(join.rawSessionToken, SessionRole.PLAYER))
    }

    @Test
    fun qrCodeGenerator_createsValidBitmap() {
        val bitmap = QrCodeGenerator.generate("http://192.168.1.42:8080/?code=ABC123", sizePx = 256)
        assertNotNull(bitmap)
        assertEquals(256, bitmap?.width)
        assertEquals(256, bitmap?.height)
    }
}
