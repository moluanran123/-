package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.model.AudioRouteStatus
import com.example.overlay.FloatingPilotBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class SpeechRecognitionState {
    data object Idle : SpeechRecognitionState()
    data class Listening(val isOnDeviceEngine: Boolean, val rmsDb: Float = 0f, val engineLabel: String = "系统端侧语音") : SpeechRecognitionState()
    data class Partial(val text: String, val rmsDb: Float) : SpeechRecognitionState()
    data class Error(val message: String, val errorCode: Int = -1) : SpeechRecognitionState()
}

class OnDeviceSpeechController(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cloudAsrPlanner = CloudLlmPlanner()

    private val _state = MutableStateFlow<SpeechRecognitionState>(SpeechRecognitionState.Idle)
    val state: StateFlow<SpeechRecognitionState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var vadJob: Job? = null
    private var listenStartElapsedMs: Long = 0L
    private var lastRmsDb: Float = 0f
    private var onFinalResultCallback: ((String, Long) -> Unit)? = null
    private var onCycleEndedCallback: ((Boolean, Int) -> Unit)? = null

    private var focusRequest: AudioFocusRequest? = null
    @Suppress("DEPRECATION")
    private val legacyFocusListener = AudioManager.OnAudioFocusChangeListener { }

    fun isOnDeviceSupported(): Boolean {
        if (LocalOfflineAsrManager.inspectModelFiles(context).isReady) {
            return true
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }
    }

    private fun isSystemOnDeviceSupported(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }
    }

    fun detectAvailableSpeechServices(): List<String> {
        val pm = context.packageManager
        val queryIntent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(queryIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(queryIntent, 0)
        }
        return services.mapNotNull { info ->
            val pkg = info.serviceInfo?.packageName ?: return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isNotEmpty()) "$label ($pkg)" else pkg
        }.distinct()
    }

    fun isAnyRecognizerAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context) || isOnDeviceSupported()
    }

    fun detectAudioRouteStatus(): AudioRouteStatus {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var hasA2dp = false
        var hasSco = false
        var hasBle = false
        var hasWired = false
        for (dev in outputs) {
            when (dev.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> hasA2dp = true
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> hasSco = true
                AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> hasBle = true
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> hasWired = true
            }
        }
        val label = when {
            hasA2dp -> "蓝牙高清媒体 (A2DP)"
            hasBle -> "LE Audio 蓝牙耳机"
            hasSco -> "蓝牙通话通道 (SCO)"
            hasWired -> "有线耳机"
            else -> "机身扬声器"
        }
        return AudioRouteStatus(
            isBluetoothA2dpActive = hasA2dp || hasBle,
            isBluetoothScoActive = hasSco,
            isWiredHeadsetActive = hasWired,
            label = label
        )
    }

    fun startListening(
        duckMediaAudio: Boolean = false,
        protectBluetoothMediaQuality: Boolean = true,
        onCycleEnded: ((success: Boolean, errorCode: Int) -> Unit)? = null,
        onResult: (text: String, latencyMs: Long) -> Unit
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                startListening(duckMediaAudio, protectBluetoothMediaQuality, onCycleEnded, onResult)
            }
            return
        }

        stopListeningInternal(protectBluetoothMediaQuality)
        onFinalResultCallback = onResult
        onCycleEndedCallback = onCycleEnded

        if (FloatingPilotBridge.canUseLocalOfflineAsr(context)) {
            startLocalOfflineSenseVoiceSession(duckMediaAudio, protectBluetoothMediaQuality)
            return
        }

        if (FloatingPilotBridge.preferCloudAsr.value && FloatingPilotBridge.canUseCloudAsr()) {
            startCloudVadSenseVoiceSession(duckMediaAudio, protectBluetoothMediaQuality)
            return
        }

        val canTryOnDevice = isSystemOnDeviceSupported()
        startSystemSpeechAttempt(
            useOnDevice = canTryOnDevice,
            allowStandardRetry = canTryOnDevice,
            duckMediaAudio = duckMediaAudio,
            protectBluetoothMediaQuality = protectBluetoothMediaQuality
        )
    }

    private fun startSystemSpeechAttempt(
        useOnDevice: Boolean,
        allowStandardRetry: Boolean,
        duckMediaAudio: Boolean,
        protectBluetoothMediaQuality: Boolean
    ) {
        val sr = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } catch (_: Throwable) {
                null
            }
        } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
            try {
                SpeechRecognizer.createSpeechRecognizer(context)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

        if (sr == null) {
            if (FloatingPilotBridge.canUseCloudAsr()) {
                startCloudVadSenseVoiceSession(duckMediaAudio, protectBluetoothMediaQuality)
                return
            }
            val services = detectAvailableSpeechServices()
            val svcText = if (services.isEmpty()) "0 个系统语音服务" else services.joinToString(" / ")
            _state.value = SpeechRecognitionState.Error(
                "国行系统未开启可用语音引擎（检测到：$svcText）。请在控制台「云端配置」开启 SenseVoice 语音识别或填 API Key 即可免系统识别直接语音控制。",
                SpeechRecognizer.ERROR_CLIENT
            )
            onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_CLIENT)
            return
        }

        if (protectBluetoothMediaQuality) {
            releaseBluetoothScoIfStuck()
        }
        if (duckMediaAudio) {
            requestMediaDucking()
        }

        recognizer = sr
        lastRmsDb = 0f
        listenStartElapsedMs = SystemClock.elapsedRealtime()
        _state.value = SpeechRecognitionState.Listening(
            isOnDeviceEngine = useOnDevice,
            rmsDb = 0f,
            engineLabel = if (useOnDevice) "系统端侧中文语音" else "系统标准语音通道"
        )

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}

            override fun onBeginningOfSpeech() {
                listenStartElapsedMs = SystemClock.elapsedRealtime()
            }

            override fun onRmsChanged(rmsdB: Float) {
                lastRmsDb = rmsdB
                when (val cur = _state.value) {
                    is SpeechRecognitionState.Listening -> _state.value = cur.copy(rmsDb = rmsdB)
                    is SpeechRecognitionState.Partial -> _state.value = cur.copy(rmsDb = rmsdB)
                    else -> Unit
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                abandonMediaDucking()
                if (protectBluetoothMediaQuality) {
                    releaseBluetoothScoIfStuck()
                }
                cleanupRecognizer()

                val isCapabilityError = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == 12 || // ERROR_LANGUAGE_NOT_SUPPORTED
                    error == 13 || // ERROR_LANGUAGE_UNAVAILABLE
                    error == SpeechRecognizer.ERROR_SERVER

                // Stage 1 -> Stage 2: If ColorOS stub failed on on-device mode, retry once using standard OEM SpeechRecognizer without EXTRA_PREFER_OFFLINE
                if (useOnDevice && allowStandardRetry && isCapabilityError) {
                    startSystemSpeechAttempt(
                        useOnDevice = false,
                        allowStandardRetry = false,
                        duckMediaAudio = duckMediaAudio,
                        protectBluetoothMediaQuality = protectBluetoothMediaQuality
                    )
                    return
                }

                // Stage 2 -> Stage 3: If ColorOS still blocks system SpeechRecognizer (Code 5), fall back to built-in AudioRecord VAD + SenseVoiceSmall
                if (isCapabilityError && FloatingPilotBridge.canUseCloudAsr()) {
                    startCloudVadSenseVoiceSession(duckMediaAudio, protectBluetoothMediaQuality)
                    return
                }

                val services = if (isCapabilityError) detectAvailableSpeechServices() else emptyList()
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "未识别到清晰中文语音"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "语音输入超时"
                    SpeechRecognizer.ERROR_AUDIO -> "麦克风采集失败（可能被系统语音助手占用）"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别器正忙，稍候自动重试"
                    SpeechRecognizer.ERROR_CLIENT, 12, 13 -> {
                        val svcHint = if (services.isEmpty()) "系统无可用语音服务" else "当前服务：${services.first()}"
                        "国行系统语音服务受限 (Code $error · $svcHint)。建议点击主控台「纯本地离线模型」一键下载，或开启云端 SenseVoice 兜底！"
                    }
                    else -> "中文语音识别暂不可用 (Code $error)"
                }
                _state.value = SpeechRecognitionState.Error(msg, error)
                onCycleEndedCallback?.invoke(false, error)
            }

            override fun onResults(results: Bundle?) {
                abandonMediaDucking()
                if (protectBluetoothMediaQuality) {
                    releaseBluetoothScoIfStuck()
                }
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull()?.trim().orEmpty()
                val elapsed = (SystemClock.elapsedRealtime() - listenStartElapsedMs).coerceAtLeast(1L)
                _state.value = SpeechRecognitionState.Idle
                cleanupRecognizer()
                if (text.isNotEmpty()) {
                    onFinalResultCallback?.invoke(text, elapsed)
                    onCycleEndedCallback?.invoke(true, 0)
                } else {
                    onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NO_MATCH)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotEmpty()) {
                    _state.value = SpeechRecognitionState.Partial(partial, lastRmsDb)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        // Keep extras strictly compatible with domestic OEM RecognitionServices (do NOT pass string to EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (useOnDevice) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            sr.startListening(intent)
        } catch (t: Throwable) {
            abandonMediaDucking()
            cleanupRecognizer()
            if (useOnDevice && allowStandardRetry) {
                startSystemSpeechAttempt(
                    useOnDevice = false,
                    allowStandardRetry = false,
                    duckMediaAudio = duckMediaAudio,
                    protectBluetoothMediaQuality = protectBluetoothMediaQuality
                )
            } else if (FloatingPilotBridge.canUseCloudAsr()) {
                startCloudVadSenseVoiceSession(duckMediaAudio, protectBluetoothMediaQuality)
            } else {
                _state.value = SpeechRecognitionState.Error("无法启动中文语音识别：${t.message ?: "未知错误"}")
                onCycleEndedCallback?.invoke(false, -1)
            }
        }
    }

    private fun startLocalOfflineSenseVoiceSession(
        duckMediaAudio: Boolean,
        protectBluetoothMediaQuality: Boolean
    ) {
        vadJob?.cancel()
        if (protectBluetoothMediaQuality) {
            releaseBluetoothScoIfStuck()
        }
        if (duckMediaAudio) {
            requestMediaDucking()
        }

        vadJob = controllerScope.launch {
            _state.value = SpeechRecognitionState.Listening(
                isOnDeviceEngine = true,
                rmsDb = -2f,
                engineLabel = "纯本地离线 SenseVoice 聆听中..."
            )
            val capture = VadAudioRecorder.captureSingleUtterance(context) { db ->
                lastRmsDb = db
                val cur = _state.value
                if (cur is SpeechRecognitionState.Listening) {
                    _state.value = cur.copy(rmsDb = db)
                }
            }
            abandonMediaDucking()
            if (protectBluetoothMediaQuality) {
                releaseBluetoothScoIfStuck()
            }

            when (capture) {
                is VadCaptureResult.SilenceTimeout -> {
                    _state.value = SpeechRecognitionState.Idle
                    onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NO_MATCH)
                }
                is VadCaptureResult.Error -> {
                    _state.value = SpeechRecognitionState.Error(capture.message, SpeechRecognizer.ERROR_AUDIO)
                    onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_AUDIO)
                }
                is VadCaptureResult.Captured -> {
                    _state.value = SpeechRecognitionState.Partial("正在本地离线转写中文...", lastRmsDb)
                    when (val localOut = LocalOfflineAsrManager.transcribePcm16(context, capture.pcmSamples)) {
                        is LocalAsrTranscribeResult.Success -> {
                            _state.value = SpeechRecognitionState.Idle
                            if (localOut.text.isNotEmpty()) {
                                onFinalResultCallback?.invoke(localOut.text, localOut.latencyMs)
                                onCycleEndedCallback?.invoke(true, 0)
                            } else {
                                onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NO_MATCH)
                            }
                        }
                        is LocalAsrTranscribeResult.Failure -> {
                            _state.value = SpeechRecognitionState.Error(localOut.reason, SpeechRecognizer.ERROR_CLIENT)
                            onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_CLIENT)
                        }
                    }
                }
            }
        }
    }

    private fun startCloudVadSenseVoiceSession(
        duckMediaAudio: Boolean,
        protectBluetoothMediaQuality: Boolean
    ) {
        vadJob?.cancel()
        if (protectBluetoothMediaQuality) {
            releaseBluetoothScoIfStuck()
        }
        if (duckMediaAudio) {
            requestMediaDucking()
        }

        val asrBaseUrl = FloatingPilotBridge.asrBaseUrl.value
        val asrModel = FloatingPilotBridge.asrModelName.value
        val asrKey = FloatingPilotBridge.currentAsrApiKey()

        vadJob = controllerScope.launch {
            _state.value = SpeechRecognitionState.Listening(
                isOnDeviceEngine = false,
                rmsDb = -2f,
                engineLabel = "SenseVoice 麦采收音中..."
            )
            val capture = VadAudioRecorder.captureSingleUtterance(context) { db ->
                lastRmsDb = db
                val cur = _state.value
                if (cur is SpeechRecognitionState.Listening) {
                    _state.value = cur.copy(rmsDb = db)
                }
            }
            abandonMediaDucking()
            if (protectBluetoothMediaQuality) {
                releaseBluetoothScoIfStuck()
            }

            when (capture) {
                is VadCaptureResult.SilenceTimeout -> {
                    _state.value = SpeechRecognitionState.Idle
                    onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NO_MATCH)
                }
                is VadCaptureResult.Error -> {
                    _state.value = SpeechRecognitionState.Error(capture.message, SpeechRecognizer.ERROR_AUDIO)
                    onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_AUDIO)
                }
                is VadCaptureResult.Captured -> {
                    _state.value = SpeechRecognitionState.Partial("正在用 SenseVoice 极速转写...", lastRmsDb)
                    when (
                        val asrOut = cloudAsrPlanner.transcribeAudioWav(
                            wavBytes = capture.wavBytes,
                            baseUrl = asrBaseUrl,
                            apiKey = asrKey,
                            modelName = asrModel
                        )
                    ) {
                        is CloudAsrResult.Success -> {
                            _state.value = SpeechRecognitionState.Idle
                            if (asrOut.text.isNotEmpty()) {
                                onFinalResultCallback?.invoke(asrOut.text, asrOut.latencyMs)
                                onCycleEndedCallback?.invoke(true, 0)
                            } else {
                                onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NO_MATCH)
                            }
                        }
                        is CloudAsrResult.Failure -> {
                            _state.value = SpeechRecognitionState.Error(asrOut.reason, SpeechRecognizer.ERROR_NETWORK)
                            onCycleEndedCallback?.invoke(false, SpeechRecognizer.ERROR_NETWORK)
                        }
                    }
                }
            }
        }
    }

    fun stopListening(protectBluetoothMediaQuality: Boolean = true) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { stopListeningInternal(protectBluetoothMediaQuality) }
        } else {
            stopListeningInternal(protectBluetoothMediaQuality)
        }
    }

    private fun stopListeningInternal(protectBluetoothMediaQuality: Boolean) {
        onCycleEndedCallback = null
        vadJob?.cancel()
        vadJob = null
        abandonMediaDucking()
        if (protectBluetoothMediaQuality) {
            releaseBluetoothScoIfStuck()
        }
        try {
            recognizer?.cancel()
        } catch (_: Throwable) {
        }
        cleanupRecognizer()
        if (_state.value !is SpeechRecognitionState.Idle) {
            _state.value = SpeechRecognitionState.Idle
        }
    }

    fun clearError() {
        if (_state.value is SpeechRecognitionState.Error) {
            _state.value = SpeechRecognitionState.Idle
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseBluetoothScoIfStuck() {
        try {
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
            }
            if (audioManager.mode == AudioManager.MODE_IN_COMMUNICATION) {
                audioManager.mode = AudioManager.MODE_NORMAL
            }
        } catch (_: Throwable) {
        }
    }

    private fun requestMediaDucking() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(legacyFocusListener)
                    .build()
                focusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    legacyFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonMediaDucking() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(legacyFocusListener)
            }
        } catch (_: Throwable) {
        }
    }

    private fun cleanupRecognizer() {
        try {
            recognizer?.destroy()
        } catch (_: Throwable) {
        }
        recognizer = null
    }
}
