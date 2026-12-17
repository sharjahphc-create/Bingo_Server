package com.example.security

import com.example.network.LocalNetworkMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityUnitTest {

    @Test
    fun pinHasher_usesUniqueSaltAndVerifiesCorrectly() {
        val hash1 = PinHasher.hashPin("2580")
        val hash2 = PinHasher.hashPin("2580")

        assertNotEquals("Salts must be unique per hash", hash1.saltBase64, hash2.saltBase64)
        assertNotEquals("Derived hashes must differ with unique salts", hash1.hashBase64, hash2.hashBase64)
        assertTrue(PinHasher.verifyPin("2580", hash1.hashBase64, hash1.saltBase64))
        assertTrue(PinHasher.verifyPin("2580", hash2.hashBase64, hash2.saltBase64))
        assertFalse(PinHasher.verifyPin("9999", hash1.hashBase64, hash1.saltBase64))
        assertFalse(PinHasher.verifyPin("2580", null, hash1.saltBase64))
    }

    @Test
    fun tokenGenerator_producesHighEntropyTokensAndDeterministicSha256() {
        val t1 = TokenGenerator.generateOpaqueToken()
        val t2 = TokenGenerator.generateOpaqueToken()
        assertNotEquals(t1, t2)
        assertTrue(t1.length >= 40)

        val digestA = TokenGenerator.sha256Hex(t1)
        val digestB = TokenGenerator.sha256Hex(t1)
        assertEquals(64, digestA.length)
        assertEquals(digestA, digestB)
        assertNotEquals(digestA, TokenGenerator.sha256Hex(t2))
    }

    @Test
    fun rateLimiter_enforcesSlidingWindowAndRecovers() {
        var now = 1_000L
        val limiter = RateLimiter(clock = { now })

        assertTrue(limiter.checkAndConsume("admin_auth", "192.168.1.10", 2, 10_000L).allowed)
        assertTrue(limiter.checkAndConsume("admin_auth", "192.168.1.10", 2, 10_000L).allowed)

        val blocked = limiter.checkAndConsume("admin_auth", "192.168.1.10", 2, 10_000L)
        assertFalse(blocked.allowed)
        assertTrue(blocked.retryAfterSeconds >= 1L)

        // Different IP is unaffected
        assertTrue(limiter.checkAndConsume("admin_auth", "192.168.1.11", 2, 10_000L).allowed)

        // Advance past window
        now += 10_001L
        assertTrue(limiter.checkAndConsume("admin_auth", "192.168.1.10", 2, 10_000L).allowed)
    }

    @Test
    fun originValidator_allowsSameOriginAndRejectsCrossOrigin() {
        assertTrue(OriginValidator.isAllowedOrigin(null, "192.168.1.50:8080"))
        assertTrue(OriginValidator.isAllowedOrigin("http://192.168.1.50:8080", "192.168.1.50:8080"))
        assertFalse(OriginValidator.isAllowedOrigin("http://evil.example.com", "192.168.1.50:8080"))
        assertFalse(OriginValidator.isAllowedOrigin("http://192.168.1.50:9090", "192.168.1.50:8080"))
        assertFalse(OriginValidator.isAllowedOrigin("javascript://192.168.1.50:8080", "192.168.1.50:8080"))
    }

    @Test
    fun inputValidator_validatesNamesCodesPinsAndPorts() {
        assertEquals("Jordan Lee", InputValidator.sanitizeDisplayName("  Jordan   Lee "))
        assertNull(InputValidator.sanitizeDisplayName("A"))
        assertNull(InputValidator.sanitizeDisplayName("<script>alert(1)</script>"))

        assertEquals("AB12CD", InputValidator.sanitizeGameCode(" ab12cd "))
        assertNull(InputValidator.sanitizeGameCode("bad!"))

        assertTrue(InputValidator.isValidPin("1234"))
        assertTrue(InputValidator.isValidPin("12345678"))
        assertFalse(InputValidator.isValidPin("123"))
        assertFalse(InputValidator.isValidPin("abcd"))

        assertTrue(InputValidator.isValidPort(8080))
        assertFalse(InputValidator.isValidPort(80))
        assertFalse(InputValidator.isValidPort(70000))
        assertNotNull(InputValidator.sanitizeServerName("Living Room Host"))
    }

    @Test
    fun localNetworkMonitor_prefersWifiAndHotspotOverCellular() {
        val wifiScore = LocalNetworkMonitor.scoreInterface("wlan0", "192.168.1.25")
        val hotspotScore = LocalNetworkMonitor.scoreInterface("ap0", "192.168.43.1")
        val cellScore = LocalNetworkMonitor.scoreInterface("rmnet_data0", "10.10.1.5")

        assertTrue(wifiScore > hotspotScore)
        assertTrue(hotspotScore > 0)
        assertEquals(0, cellScore)
        assertEquals("Android Hotspot", LocalNetworkMonitor.classifyTransport("ap0"))
        assertEquals("Wi-Fi LAN", LocalNetworkMonitor.classifyTransport("wlan0"))
        assertTrue(LocalNetworkMonitor.isPrivateLanIp("172.16.0.5"))
        assertFalse(LocalNetworkMonitor.isPrivateLanIp("8.8.8.8"))
    }
}
