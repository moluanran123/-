package com.example.engine

import android.content.Context
import android.content.Intent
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
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.model.AudioRouteStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class SpeechRecognitionState {
    data object Idle : SpeechRecognitionState()
    data class Listening(val isOnDeviceEngine: Boolean, val rmsDb: Float = 0f) : SpeechRecognitionState()
    data class Partial(val text: String, val rmsDb: Float) : SpeechRecognitionState()
    data class Error(val message: String, val errorCode: Int = -1) : SpeechRecognitionState()
}

class OnDeviceSpeechController(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow<SpeechRecognitionState>(SpeechRecognitionState.Idle)
    val state: StateFlow<SpeechRecognitionState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var listenStartElapsedMs: Long = 0L
    private var lastRmsDb: Float = 0f
    private var onFinalResultCallback: ((String, Long) -> Unit)? = null
    private var onCycleEndedCallback: ((Boolean, Int) -> Unit)? = null

    private var focusRequest: AudioFocusRequest? = null
    @Suppress("DEPRECATION")
    private val legacyFocusListener = AudioManager.OnAudioFocusChangeListener { }

    fun isOnDeviceSupported(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }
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

        val useOnDevice = isOnDeviceSupported()
        val sr = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            _state.value = SpeechRecognitionState.Error("当前系统未安装中文离线语音识别服务，请检查系统语音引擎设置。")
            onCycleEndedCallback?.invoke(false, -1)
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
        _state.value = SpeechRecognitionState.Listening(isOnDeviceEngine = useOnDevice, rmsDb = 0f)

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
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "未识别到清晰中文语音"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "语音输入超时"
                    SpeechRecognizer.ERROR_AUDIO -> "麦克风采集失败（可能被系统语音助手占用）"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音识别器正忙，稍候自动重试"
                    else -> "中文语音识别暂不可用 (Code $error)"
                }
                _state.value = SpeechRecognitionState.Error(msg, error)
                cleanupRecognizer()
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

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "zh-CN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            sr.startListening(intent)
        } catch (t: Throwable) {
            abandonMediaDucking()
            _state.value = SpeechRecognitionState.Error("无法启动中文语音识别：${t.message ?: "未知错误"}")
            cleanupRecognizer()
            onCycleEndedCallback?.invoke(false, -1)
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
