package com.example.security

import java.net.URI
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe sliding-window rate limiter keyed by client IP and endpoint bucket.
 */
class RateLimiter(
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val buckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    data class Decision(
        val allowed: Boolean,
        val retryAfterSeconds: Long = 0L
    )

    fun checkAndConsume(
        bucket: String,
        clientKey: String,
        maxRequests: Int,
        windowMillis: Long
    ): Decision {
        val now = clock()
        val key = "$bucket:$clientKey"
        val deque = buckets.computeIfAbsent(key) { ArrayDeque() }
        synchronized(deque) {
            val cutoff = now - windowMillis
            while (true) {
                val head = deque.peekFirst() ?: break
                if (head <= cutoff) deque.removeFirst() else break
            }
            if (deque.size >= maxRequests) {
                val oldest = deque.peekFirst() ?: now
                val waitMillis = (oldest + windowMillis - now).coerceAtLeast(1000L)
                return Decision(
                    allowed = false,
                    retryAfterSeconds = (waitMillis + 999L) / 1000L
                )
            }
            deque.addLast(now)
            return Decision(allowed = true)
        }
    }

    fun clear() {
        buckets.clear()
    }
}

/**
 * Validates HTTP Origin headers for browser state-changing requests and WebSocket upgrades
 * to prevent cross-site request forgery and Cross-Site WebSocket Hijacking (CSWSH)
 * from malicious internet sites loaded in a player's browser.
 */
object OriginValidator {
    fun isAllowedOrigin(originHeader: String?, requestHostHeader: String?): Boolean {
        // Non-browser native clients or same-origin GETs may omit Origin;
        // if Origin is present, it MUST strictly match the target local Host.
        if (originHeader.isNullOrBlank()) return true
        if (requestHostHeader.isNullOrBlank()) return false

        return try {
            val uri = URI(originHeader.trim())
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return false
            val originHost = uri.host?.lowercase() ?: return false
            val originPort = uri.port

            val normalizedTarget = requestHostHeader.trim().lowercase()
            val (targetHost, targetPort) = parseHostAndPort(normalizedTarget)
            if (targetHost.isBlank()) return false

            if (originHost != targetHost) return false
            val effectiveOriginPort = if (originPort == -1) defaultPort(scheme) else originPort
            val effectiveTargetPort = targetPort ?: defaultPort(scheme)
            effectiveOriginPort == effectiveTargetPort
        } catch (_: Exception) {
            false
        }
    }

    private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

    private fun parseHostAndPort(hostHeader: String): Pair<String, Int?> {
        // IPv6 bracketed host or standard IPv4/hostname
        if (hostHeader.startsWith("[")) {
            val endBracket = hostHeader.indexOf(']')
            if (endBracket == -1) return "" to null
            val host = hostHeader.substring(1, endBracket)
            val portPart = hostHeader.substring(endBracket + 1)
            val port = if (portPart.startsWith(":")) portPart.drop(1).toIntOrNull() else null
            return host to port
        }
        val colonIndex = hostHeader.lastIndexOf(':')
        return if (colonIndex > 0) {
            val host = hostHeader.substring(0, colonIndex)
            val port = hostHeader.substring(colonIndex + 1).toIntOrNull()
            host to port
        } else {
            hostHeader to null
        }
    }
}

/**
 * Strict server-side input validation helpers.
 */
object InputValidator {
    private val displayNameRegex = Regex("^[\\p{L}\\p{N} ._'\\-]{2,32}$")
    private val gameCodeRegex = Regex("^[A-Z0-9]{4,10}$")
    private val pinRegex = Regex("^\\d{4,8}$")

    fun sanitizeDisplayName(raw: String?): String? {
        val trimmed = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        if (!displayNameRegex.matches(trimmed)) return null
        return trimmed
    }

    fun normalizeNameKey(displayName: String): String =
        displayName.trim().lowercase()

    fun sanitizeGameCode(raw: String?): String? {
        val trimmed = raw?.trim()?.uppercase() ?: return null
        return if (gameCodeRegex.matches(trimmed)) trimmed else null
    }

    fun isValidPin(pin: String?): Boolean =
        pin != null && pinRegex.matches(pin)

    fun isValidPort(port: Int): Boolean = port in 1024..65535

    fun isValidMaxCards(maxCards: Int): Boolean = maxCards in 1..20

    fun isValidTokenExpiryMinutes(minutes: Int): Boolean = minutes in 15..10080

    fun sanitizeServerName(raw: String?): String? {
        val trimmed = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        return if (trimmed.length in 2..40) trimmed else null
    }
}
