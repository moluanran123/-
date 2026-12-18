package com.example.overlay

import com.example.model.ExecutionLogEntry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class FloatingBridgeEvent {
    data class RecordLog(val entry: ExecutionLogEntry) : FloatingBridgeEvent()
    data class DispatchInAppCommand(val command: String, val sttMs: Long) : FloatingBridgeEvent()
}

object FloatingPilotBridge {
    private val _isOverlayRunning = MutableStateFlow(false)
    val isOverlayRunning: StateFlow<Boolean> = _isOverlayRunning.asStateFlow()

    private val _continuousMode = MutableStateFlow(true)
    val continuousMode: StateFlow<Boolean> = _continuousMode.asStateFlow()

    private val _audioDuckingEnabled = MutableStateFlow(true)
    val audioDuckingEnabled: StateFlow<Boolean> = _audioDuckingEnabled.asStateFlow()

    private val _bluetoothMediaProtect = MutableStateFlow(true)
    val bluetoothMediaProtect: StateFlow<Boolean> = _bluetoothMediaProtect.asStateFlow()

    private val _thermalSaverEnabled = MutableStateFlow(true)
    val thermalSaverEnabled: StateFlow<Boolean> = _thermalSaverEnabled.asStateFlow()

    private val _thermalCooldownMs = MutableStateFlow(650L)
    val thermalCooldownMs: StateFlow<Long> = _thermalCooldownMs.asStateFlow()

    private val _requireWakeWord = MutableStateFlow(true)
    val requireWakeWord: StateFlow<Boolean> = _requireWakeWord.asStateFlow()

    private val _shortVideoFilter = MutableStateFlow(true)
    val shortVideoFilter: StateFlow<Boolean> = _shortVideoFilter.asStateFlow()

    private val _audioRouteLabel = MutableStateFlow("机身扬声器")
    val audioRouteLabel: StateFlow<String> = _audioRouteLabel.asStateFlow()

    private val _liveTranscript = MutableStateFlow("点击麦克风，喊「小派 + 指令」控制")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _events = MutableSharedFlow<FloatingBridgeEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<FloatingBridgeEvent> = _events.asSharedFlow()

    fun setOverlayRunning(running: Boolean) {
        _isOverlayRunning.value = running
    }

    fun setContinuousMode(enabled: Boolean) {
        _continuousMode.value = enabled
    }

    fun setAudioDuckingEnabled(enabled: Boolean) {
        _audioDuckingEnabled.value = enabled
    }

    fun setBluetoothMediaProtect(enabled: Boolean) {
        _bluetoothMediaProtect.value = enabled
    }

    fun setThermalSaverEnabled(enabled: Boolean) {
        _thermalSaverEnabled.value = enabled
    }

    fun setThermalCooldownMs(ms: Long) {
        _thermalCooldownMs.value = ms.coerceIn(600L, 2500L)
    }

    fun setRequireWakeWord(enabled: Boolean) {
        _requireWakeWord.value = enabled
    }

    fun setShortVideoFilter(enabled: Boolean) {
        _shortVideoFilter.value = enabled
    }

    fun updateAudioRouteLabel(label: String) {
        _audioRouteLabel.value = label
    }

    fun updateLiveTranscript(text: String) {
        _liveTranscript.value = text
    }

    fun emitLog(entry: ExecutionLogEntry) {
        _events.tryEmit(FloatingBridgeEvent.RecordLog(entry))
    }

    fun emitInAppCommand(command: String, sttMs: Long) {
        _events.tryEmit(FloatingBridgeEvent.DispatchInAppCommand(command, sttMs))
    }
}
