package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class TvDisplayMode(val label: String) {
    CLASSIC("Classic"),
    ROULETTE("Roulette"),
    SHOWTIME("Showtime");

    companion object {
        fun fromStored(value: String?): TvDisplayMode =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: SHOWTIME
    }
}

/**
 * Persisted presentation configuration for the Bingo Showtime TV display.
 * Strictly visual/audio presentation only — never influences authoritative card generation,
 * random draws, or server-side winner detection.
 */
@Serializable
data class TvDisplaySettings(
    val mode: TvDisplayMode = TvDisplayMode.SHOWTIME,
    val animationDurationMs: Int = 4500,
    val globeAnimationEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val voiceAnnouncementsEnabled: Boolean = true,
    val volumeLevel: Float = 0.85f,
    val nearWinAnimationsEnabled: Boolean = true,
    val nearWinBannerDurationMs: Int = 5000,
    val winnerConfettiEnabled: Boolean = true,
    val winnerCelebrationDurationMs: Int = 8000,
    val showRecentNumbers: Boolean = true,
    val showNumbersNeededToWin: Boolean = true,
    val maxNearWinEntriesShown: Int = 8,
    val maxRemainingThreshold: Int = 3,
    val backgroundMusicEnabled: Boolean = false,
    val lowPerformanceMode: Boolean = false
) {
    fun normalized(): TvDisplaySettings = copy(
        animationDurationMs = animationDurationMs.coerceIn(1500, 8000),
        volumeLevel = volumeLevel.coerceIn(0f, 1f),
        nearWinBannerDurationMs = nearWinBannerDurationMs.coerceIn(2000, 12000),
        winnerCelebrationDurationMs = winnerCelebrationDurationMs.coerceIn(3000, 20000),
        maxNearWinEntriesShown = maxNearWinEntriesShown.coerceIn(1, 20),
        maxRemainingThreshold = maxRemainingThreshold.coerceIn(1, 5)
    )
}

/**
 * Privacy-safe public tracker entry for the TV "Numbers Needed to Win" panel.
 * Deliberately excludes internal IDs, IPs, tokens, and uncalled private grids.
 */
@Serializable
data class TvTrackerEntry(
    val playerDisplayName: String,
    val cardNumber: Int,
    val patternId: String,
    val patternName: String,
    val remainingCount: Int,
    val neededLabels: List<String>,
    val isOneAway: Boolean
)
