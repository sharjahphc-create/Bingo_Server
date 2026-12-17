package com.example.data.repository

import android.content.Context
import com.example.domain.model.TvDisplayMode
import com.example.domain.model.TvDisplaySettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe persistent store for Bingo Showtime TV display preferences.
 * Stored independently from the Room game database so visual changes take effect
 * mid-game without interrupting active lobbies, calls, or backups.
 */
class TvDisplaySettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readFromPrefs())
    val settings: StateFlow<TvDisplaySettings> = _settings.asStateFlow()

    fun current(): TvDisplaySettings = _settings.value

    fun update(transform: (TvDisplaySettings) -> TvDisplaySettings): TvDisplaySettings {
        val updated = transform(_settings.value).normalized()
        writeToPrefs(updated)
        _settings.value = updated
        return updated
    }

    fun replace(newSettings: TvDisplaySettings): TvDisplaySettings {
        val normalized = newSettings.normalized()
        writeToPrefs(normalized)
        _settings.value = normalized
        return normalized
    }

    private fun readFromPrefs(): TvDisplaySettings {
        return TvDisplaySettings(
            mode = TvDisplayMode.fromStored(prefs.getString(KEY_MODE, TvDisplayMode.SHOWTIME.name)),
            animationDurationMs = prefs.getInt(KEY_ANIM_DURATION_MS, 4500),
            globeAnimationEnabled = prefs.getBoolean(KEY_GLOBE_ANIM, true),
            soundEffectsEnabled = prefs.getBoolean(KEY_SFX, true),
            voiceAnnouncementsEnabled = prefs.getBoolean(KEY_VOICE, true),
            volumeLevel = prefs.getFloat(KEY_VOLUME, 0.85f),
            nearWinAnimationsEnabled = prefs.getBoolean(KEY_NEAR_WIN_ANIM, true),
            nearWinBannerDurationMs = prefs.getInt(KEY_NEAR_WIN_DURATION_MS, 5000),
            winnerConfettiEnabled = prefs.getBoolean(KEY_CONFETTI, true),
            winnerCelebrationDurationMs = prefs.getInt(KEY_CELEBRATION_DURATION_MS, 8000),
            showRecentNumbers = prefs.getBoolean(KEY_RECENT_NUMBERS, true),
            showNumbersNeededToWin = prefs.getBoolean(KEY_SHOW_NEEDED, true),
            maxNearWinEntriesShown = prefs.getInt(KEY_MAX_TRACKER_ENTRIES, 8),
            maxRemainingThreshold = prefs.getInt(KEY_MAX_REMAINING_THRESHOLD, 3),
            backgroundMusicEnabled = prefs.getBoolean(KEY_BGM, false),
            lowPerformanceMode = prefs.getBoolean(KEY_LOW_PERF, false)
        ).normalized()
    }

    private fun writeToPrefs(s: TvDisplaySettings) {
        prefs.edit()
            .putString(KEY_MODE, s.mode.name)
            .putInt(KEY_ANIM_DURATION_MS, s.animationDurationMs)
            .putBoolean(KEY_GLOBE_ANIM, s.globeAnimationEnabled)
            .putBoolean(KEY_SFX, s.soundEffectsEnabled)
            .putBoolean(KEY_VOICE, s.voiceAnnouncementsEnabled)
            .putFloat(KEY_VOLUME, s.volumeLevel)
            .putBoolean(KEY_NEAR_WIN_ANIM, s.nearWinAnimationsEnabled)
            .putInt(KEY_NEAR_WIN_DURATION_MS, s.nearWinBannerDurationMs)
            .putBoolean(KEY_CONFETTI, s.winnerConfettiEnabled)
            .putInt(KEY_CELEBRATION_DURATION_MS, s.winnerCelebrationDurationMs)
            .putBoolean(KEY_RECENT_NUMBERS, s.showRecentNumbers)
            .putBoolean(KEY_SHOW_NEEDED, s.showNumbersNeededToWin)
            .putInt(KEY_MAX_TRACKER_ENTRIES, s.maxNearWinEntriesShown)
            .putInt(KEY_MAX_REMAINING_THRESHOLD, s.maxRemainingThreshold)
            .putBoolean(KEY_BGM, s.backgroundMusicEnabled)
            .putBoolean(KEY_LOW_PERF, s.lowPerformanceMode)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "bingo_tv_display_prefs"
        private const val KEY_MODE = "tv_mode"
        private const val KEY_ANIM_DURATION_MS = "tv_anim_duration_ms"
        private const val KEY_GLOBE_ANIM = "tv_globe_anim"
        private const val KEY_SFX = "tv_sfx"
        private const val KEY_VOICE = "tv_voice"
        private const val KEY_VOLUME = "tv_volume"
        private const val KEY_NEAR_WIN_ANIM = "tv_near_win_anim"
        private const val KEY_NEAR_WIN_DURATION_MS = "tv_near_win_duration_ms"
        private const val KEY_CONFETTI = "tv_confetti"
        private const val KEY_CELEBRATION_DURATION_MS = "tv_celebration_duration_ms"
        private const val KEY_RECENT_NUMBERS = "tv_recent_numbers"
        private const val KEY_SHOW_NEEDED = "tv_show_needed"
        private const val KEY_MAX_TRACKER_ENTRIES = "tv_max_tracker_entries"
        private const val KEY_MAX_REMAINING_THRESHOLD = "tv_max_remaining_threshold"
        private const val KEY_BGM = "tv_bgm"
        private const val KEY_LOW_PERF = "tv_low_perf"
    }
}
