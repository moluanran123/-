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

    private val _isAccessibilityEnabled = MutableStateFlow(false)
    val isAccessibilityEnabled: StateFlow<Boolean> = _isAccessibilityEnabled.asStateFlow()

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

    private val _preferLocalOfflineAsr = MutableStateFlow(true)
    val preferLocalOfflineAsr: StateFlow<Boolean> = _preferLocalOfflineAsr.asStateFlow()

    private val _localAsrModelReady = MutableStateFlow(false)
    val localAsrModelReady: StateFlow<Boolean> = _localAsrModelReady.asStateFlow()

    private val _asrFallbackEnabled = MutableStateFlow(true)
    val asrFallbackEnabled: StateFlow<Boolean> = _asrFallbackEnabled.asStateFlow()

    private val _preferCloudAsr = MutableStateFlow(false)
    val preferCloudAsr: StateFlow<Boolean> = _preferCloudAsr.asStateFlow()

    private val _asrBaseUrl = MutableStateFlow("https://api.siliconflow.cn/v1")
    val asrBaseUrl: StateFlow<String> = _asrBaseUrl.asStateFlow()

    private val _asrModelName = MutableStateFlow("FunAudioLLM/SenseVoiceSmall")
    val asrModelName: StateFlow<String> = _asrModelName.asStateFlow()

    @Volatile
    private var asrApiKeyInternal: String = ""

    private val _guiGroundingEnabled = MutableStateFlow(true)
    val guiGroundingEnabled: StateFlow<Boolean> = _guiGroundingEnabled.asStateFlow()

    private val _guiBaseUrl = MutableStateFlow("https://open.bigmodel.cn/api/paas/v4")
    val guiBaseUrl: StateFlow<String> = _guiBaseUrl.asStateFlow()

    private val _guiModelName = MutableStateFlow("autoglm-phone")
    val guiModelName: StateFlow<String> = _guiModelName.asStateFlow()

    private val _privacyRedactionEnabled = MutableStateFlow(true)
    val privacyRedactionEnabled: StateFlow<Boolean> = _privacyRedactionEnabled.asStateFlow()

    @Volatile
    private var guiApiKeyInternal: String = ""

    private val _events = MutableSharedFlow<FloatingBridgeEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<FloatingBridgeEvent> = _events.asSharedFlow()

    fun setOverlayRunning(running: Boolean) {
        _isOverlayRunning.value = running
    }

    fun setAccessibilityEnabled(enabled: Boolean) {
        _isAccessibilityEnabled.value = enabled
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

    fun updateLocalAsrStatus(preferLocal: Boolean, modelReady: Boolean) {
        _preferLocalOfflineAsr.value = preferLocal
        _localAsrModelReady.value = modelReady
    }

    fun canUseLocalOfflineAsr(context: android.content.Context): Boolean {
        if (!_preferLocalOfflineAsr.value) return false
        val ready = _localAsrModelReady.value || com.example.engine.LocalOfflineAsrManager.inspectModelFiles(context).isReady
        if (ready && !_localAsrModelReady.value) {
            _localAsrModelReady.value = true
        }
        return ready
    }

    fun updateAsrConfig(
        fallbackEnabled: Boolean,
        preferCloud: Boolean,
        baseUrl: String,
        modelName: String,
        apiKey: String
    ) {
        _asrFallbackEnabled.value = fallbackEnabled
        _preferCloudAsr.value = preferCloud
        _asrBaseUrl.value = baseUrl
        _asrModelName.value = modelName
        asrApiKeyInternal = apiKey
    }

    fun currentAsrApiKey(): String = asrApiKeyInternal

    fun canUseCloudAsr(): Boolean {
        return (_asrFallbackEnabled.value || _preferCloudAsr.value) && asrApiKeyInternal.isNotBlank()
    }

    fun updateGuiConfig(
        enabled: Boolean,
        baseUrl: String,
        modelName: String,
        apiKey: String,
        privacyRedaction: Boolean
    ) {
        _guiGroundingEnabled.value = enabled
        _guiBaseUrl.value = baseUrl
        _guiModelName.value = modelName
        guiApiKeyInternal = apiKey
        _privacyRedactionEnabled.value = privacyRedaction
    }

    fun currentGuiApiKey(): String = guiApiKeyInternal

    fun canUseGuiGrounding(): Boolean {
        return _guiGroundingEnabled.value && guiApiKeyInternal.isNotBlank()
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
