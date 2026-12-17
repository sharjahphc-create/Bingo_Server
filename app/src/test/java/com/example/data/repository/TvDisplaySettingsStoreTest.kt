package com.example.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.TvDisplayMode
import com.example.domain.model.TvDisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TvDisplaySettingsStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("bingo_tv_display_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun defaultsNormalizationAndPersistence_surviveStoreRecreation() {
        val store1 = TvDisplaySettingsStore(context)
        val defaults = store1.current()
        assertEquals(TvDisplayMode.SHOWTIME, defaults.mode)
        assertEquals(4500, defaults.animationDurationMs)
        assertTrue(defaults.globeAnimationEnabled)
        assertTrue(defaults.showNumbersNeededToWin)
        assertFalse(defaults.backgroundMusicEnabled)

        val updated = store1.replace(
            TvDisplaySettings(
                mode = TvDisplayMode.ROULETTE,
                animationDurationMs = 99999, // clamps to 8000
                globeAnimationEnabled = true,
                soundEffectsEnabled = false,
                voiceAnnouncementsEnabled = true,
                volumeLevel = 2.5f, // clamps to 1.0f
                nearWinAnimationsEnabled = false,
                nearWinBannerDurationMs = 100, // clamps to 2000
                winnerConfettiEnabled = false,
                winnerCelebrationDurationMs = 99000, // clamps to 20000
                showRecentNumbers = false,
                showNumbersNeededToWin = true,
                maxNearWinEntriesShown = 50, // clamps to 20
                maxRemainingThreshold = 99, // clamps to 5
                backgroundMusicEnabled = true,
                lowPerformanceMode = true
            )
        )

        assertEquals(TvDisplayMode.ROULETTE, updated.mode)
        assertEquals(8000, updated.animationDurationMs)
        assertEquals(1.0f, updated.volumeLevel, 0.001f)
        assertEquals(2000, updated.nearWinBannerDurationMs)
        assertEquals(20000, updated.winnerCelebrationDurationMs)
        assertEquals(20, updated.maxNearWinEntriesShown)
        assertEquals(5, updated.maxRemainingThreshold)

        // Recreate store from SharedPreferences to verify persistence
        val store2 = TvDisplaySettingsStore(context)
        val reloaded = store2.current()
        assertEquals(updated, reloaded)
    }
}
