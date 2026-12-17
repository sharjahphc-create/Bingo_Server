package com.example.engine

import com.example.data.repository.BingoEngineRepository
import com.example.data.repository.EngineResult
import com.example.data.repository.TvDisplaySettingsStore
import com.example.domain.model.ActorType
import com.example.domain.model.AutoCallerState
import com.example.domain.model.CallSource
import com.example.domain.model.TvDisplaySettings
import com.example.server.BingoEventBroadcaster
import com.example.server.WebSocketHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Host-controlled automatic number caller.
 * Persists every call through BingoEngineRepository before broadcasting NUMBER_CALLED,
 * BINGO_DETECTED, and PLAYER_NEAR_BINGO, and stops automatically if winners are detected,
 * the game is paused/finished, or all numbers are drawn.
 */
class AutoCallerController(
    private val engineRepository: BingoEngineRepository,
    private val webSocketHub: WebSocketHub,
    private val tvSettingsStore: TvDisplaySettingsStore? = null,
    private val onCallCommitted: ((com.example.data.repository.NumberCallOutcome) -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var callerJob: Job? = null

    private val _state = MutableStateFlow(AutoCallerState())
    val state: StateFlow<AutoCallerState> = _state.asStateFlow()

    fun setIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(3, 30)
        _state.value = _state.value.copy(intervalSeconds = clamped)
    }

    fun start() {
        if (callerJob?.isActive == true) return
        _state.value = _state.value.copy(isRunning = true)
        callerJob = scope.launch {
            while (isActive) {
                val outcome = engineRepository.callNumber(
                    requestedNumber = null,
                    calledBy = CallSource.AUTO,
                    actorType = ActorType.SYSTEM
                )
                when (outcome) {
                    is EngineResult.Success -> {
                        val data = outcome.data
                        val tvSettings = tvSettingsStore?.current() ?: TvDisplaySettings()
                        val trackerEntries = engineRepository.computeTvTrackerEntriesForGame(
                            gameId = data.game.gameId,
                            maxRemainingThreshold = tvSettings.maxRemainingThreshold,
                            maxEntries = tvSettings.maxNearWinEntriesShown
                        )
                        BingoEventBroadcaster.broadcastNumberCallOutcome(webSocketHub, data, trackerEntries)
                        onCallCommitted?.invoke(data)
                        // Pause auto-calling automatically on winner detection so host can review & confirm
                        if (data.detectedWinners.isNotEmpty() || data.remainingCount <= 0) {
                            stop()
                            break
                        }
                    }

                    is EngineResult.Failure -> {
                        stop()
                        break
                    }
                }
                delay(_state.value.intervalSeconds * 1000L)
            }
        }
    }

    fun stop() {
        callerJob?.cancel()
        callerJob = null
        _state.value = _state.value.copy(isRunning = false)
    }
}
