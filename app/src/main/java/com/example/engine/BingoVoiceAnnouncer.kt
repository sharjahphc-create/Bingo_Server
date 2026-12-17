package com.example.engine

import android.content.Context
import android.speech.tts.TextToSpeech
import com.example.data.local.entity.CalledNumberEntity
import com.example.data.local.entity.WinnerRecordEntity
import com.example.domain.model.BingoFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class VoiceAnnouncementState(
    val enabled: Boolean = false,
    val speechRate: Float = 1.0f,
    val announceWinners: Boolean = true,
    val engineReady: Boolean = false,
    val engineUnavailable: Boolean = false
)

/**
 * Pure spoken-phrase builder for offline Bingo announcements (separating 75-ball and 90-ball phrasing).
 */
object VoicePhraseFormatter {

    fun formatCalledNumber(format: BingoFormat, number: Int, callLabel: String): String {
        return when (format) {
            BingoFormat.BALL_75 -> {
                val letter = callLabel.substringBefore('-', missingDelimiterValue = "")
                if (letter.length == 1) "$letter, $number" else "Number $number"
            }
            BingoFormat.BALL_90 -> "Number $number"
        }
    }

    fun formatWinnerDetected(winner: WinnerRecordEntity): String =
        "Bingo detected! ${winner.playerDisplayName}, Card ${winner.cardNumber}, ${winner.patternName}."

    fun formatWinnerConfirmed(winner: WinnerRecordEntity): String =
        "Official winner confirmed! Congratulations ${winner.playerDisplayName}, Card ${winner.cardNumber}, ${winner.patternName}."

    fun testPhrase(): String = "Bingo Server voice announcements are active. B, 12."
}

/**
 * Offline on-device TextToSpeech announcer for called numbers and winner declarations.
 * Persists host preferences in private SharedPreferences and degrades gracefully if no TTS engine exists.
 */
class BingoVoiceAnnouncer(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        VoiceAnnouncementState(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            speechRate = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(0.75f, 1.35f),
            announceWinners = prefs.getBoolean(KEY_ANNOUNCE_WINNERS, true)
        )
    )
    val state: StateFlow<VoiceAnnouncementState> = _state.asStateFlow()

    private var tts: TextToSpeech? = null
    private var pendingUtterance: String? = null
    private var initializing = false

    init {
        if (_state.value.enabled) {
            ensureInitialized()
        }
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.value = _state.value.copy(enabled = enabled)
        if (enabled) {
            ensureInitialized()
        } else {
            runCatching { tts?.stop() }
        }
    }

    fun toggleEnabled() {
        setEnabled(!_state.value.enabled)
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.75f, 1.35f)
        prefs.edit().putFloat(KEY_RATE, clamped).apply()
        _state.value = _state.value.copy(speechRate = clamped)
        runCatching { tts?.setSpeechRate(clamped) }
    }

    fun setAnnounceWinners(announce: Boolean) {
        prefs.edit().putBoolean(KEY_ANNOUNCE_WINNERS, announce).apply()
        _state.value = _state.value.copy(announceWinners = announce)
    }

    fun announceNumberCall(call: CalledNumberEntity, format: BingoFormat) {
        if (!_state.value.enabled) return
        speak(VoicePhraseFormatter.formatCalledNumber(format, call.number, call.callLabel), flush = true)
    }

    fun announceDetectedWinners(winners: List<WinnerRecordEntity>) {
        val current = _state.value
        if (!current.enabled || !current.announceWinners || winners.isEmpty()) return
        val phrase = if (winners.size == 1) {
            VoicePhraseFormatter.formatWinnerDetected(winners.first())
        } else {
            "Multiple Bingo claims detected! ${winners.size} cards require host verification."
        }
        speak(phrase, flush = false)
    }

    fun announceConfirmedWinner(winner: WinnerRecordEntity) {
        val current = _state.value
        if (!current.enabled || !current.announceWinners) return
        speak(VoicePhraseFormatter.formatWinnerConfirmed(winner), flush = true)
    }

    fun speakTestPhrase() {
        speak(VoicePhraseFormatter.testPhrase(), flush = true)
    }

    private fun speak(text: String, flush: Boolean) {
        val engine = tts
        if (engine != null && _state.value.engineReady) {
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            runCatching {
                engine.setSpeechRate(_state.value.speechRate)
                engine.speak(text, mode, null, "bingo_${System.currentTimeMillis()}")
            }
        } else {
            pendingUtterance = text
            ensureInitialized()
        }
    }

    private fun ensureInitialized() {
        if (tts != null || initializing) return
        initializing = true
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                initializing = false
                if (status == TextToSpeech.SUCCESS) {
                    runCatching {
                        tts?.language = Locale.getDefault()
                        tts?.setSpeechRate(_state.value.speechRate)
                    }
                    _state.value = _state.value.copy(engineReady = true, engineUnavailable = false)
                    val queued = pendingUtterance
                    pendingUtterance = null
                    if (queued != null) {
                        runCatching {
                            tts?.speak(queued, TextToSpeech.QUEUE_FLUSH, null, "bingo_init_${System.currentTimeMillis()}")
                        }
                    }
                } else {
                    _state.value = _state.value.copy(engineReady = false, engineUnavailable = true)
                }
            }
        }.onFailure {
            initializing = false
            _state.value = _state.value.copy(engineReady = false, engineUnavailable = true)
        }
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    companion object {
        private const val PREFS_NAME = "bingo_voice_prefs"
        private const val KEY_ENABLED = "voice_enabled"
        private const val KEY_RATE = "voice_rate"
        private const val KEY_ANNOUNCE_WINNERS = "voice_announce_winners"
    }
}
