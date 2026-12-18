package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.accessibility.AccessibilityExecutor
import com.example.engine.CloudGuiGroundingResult
import com.example.engine.CloudLlmPlanner
import com.example.engine.CloudOcrAnswerResult
import com.example.engine.CloudPlanResult
import com.example.engine.FastIntentRouter
import com.example.engine.HardwareTelemetryProvider
import com.example.engine.KeystoreCipher
import com.example.engine.LocalOfflineAsrManager
import com.example.engine.LocalVisionOcrEngine
import com.example.engine.NaturalCommandNormalizer
import com.example.engine.OfflineModelMirror
import com.example.engine.OnDeviceSpeechController
import com.example.engine.PaymentGuardrail
import com.example.engine.RoutedAction
import com.example.engine.SpeechRecognitionState
import com.example.model.AudioRouteStatus
import com.example.model.CloudConfigUiState
import com.example.model.DeviceSpecsReport
import com.example.model.ExecutionLogEntry
import com.example.model.ExecutionTier
import com.example.model.InstalledAppEntry
import com.example.model.LatencyBreakdown
import com.example.model.LocalOfflineAsrUiState
import com.example.model.MenuAnalysisResult
import com.example.model.PendingConfirmation
import com.example.model.PipelineStepItem
import com.example.model.PipelineStepStatus
import com.example.model.SandboxCategory
import com.example.model.SandboxDish
import com.example.model.SandboxNode
import com.example.overlay.FloatingBridgeEvent
import com.example.overlay.FloatingPilotBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val Context.pilotDataStore by preferencesDataStore(name = "local_pilot_prefs")

enum class AppTab {
    CONSOLE, VISION, SANDBOX, HARDWARE
}

enum class SandboxAnomalyMode(val label: String) {
    NONE("正常布局"),
    POPUP_AD("突发广告弹窗"),
    MISSING_LAYOUT_TREE("布局树残缺"),
    SECURE_PAYMENT_PAGE("金融防截屏页")
}

data class LocalPilotUiState(
    val commandInput: String = "",
    val preDispatchBufferEnabled: Boolean = true,
    val bluetoothProtectEnabled: Boolean = true,
    val thermalSaverEnabled: Boolean = true,
    val cloudConfig: CloudConfigUiState = CloudConfigUiState(),
    val localAsr: LocalOfflineAsrUiState = LocalOfflineAsrUiState(),
    val pendingCommandLabel: String? = null,
    val pendingProgress: Float = 0f,
    val pendingConfirmation: PendingConfirmation? = null,
    val pipelineSteps: List<PipelineStepItem> = emptyList(),
    val audioRouteStatus: AudioRouteStatus = AudioRouteStatus(),
    val installedApps: List<InstalledAppEntry> = emptyList(),
    val executionLogs: List<ExecutionLogEntry> = emptyList(),
    val selectedBitmap: Bitmap? = null,
    val visionQuery: String = "这张菜单上最便宜的拉面是什么？",
    val menuAnalysis: MenuAnalysisResult? = null,
    val isAnalyzingVision: Boolean = false,
    val visionError: String? = null,
    val sandboxCategory: SandboxCategory = SandboxCategory.ALL,
    val sandboxSearchQuery: String = "",
    val sandboxDishes: List<SandboxDish> = defaultSandboxDishes(),
    val sandboxAnomalyMode: SandboxAnomalyMode = SandboxAnomalyMode.NONE,
    val sandboxLastAction: String? = null,
    val sandboxHighlightedNodeId: String? = null,
    val lastTargetedDishId: String? = null,
    val deviceSpecs: DeviceSpecsReport? = null,
    val isRunningBenchmark: Boolean = false,
    val cacheCleanedNote: String? = null,
    val navigationRequest: AppTab? = null,
    val launchCameraSignal: Boolean = false
) {
    val filteredDishes: List<SandboxDish>
        get() = sandboxDishes.filter { dish ->
            val catMatch = sandboxCategory == SandboxCategory.ALL || dish.category == sandboxCategory
            val queryMatch = sandboxSearchQuery.isBlank() ||
                dish.name.contains(sandboxSearchQuery, ignoreCase = true) ||
                dish.tag.contains(sandboxSearchQuery, ignoreCase = true)
            catMatch && queryMatch
        }

    val sandboxTotalAmount: Int
        get() = sandboxDishes.sumOf { it.price * it.selectedCount }

    val sandboxTotalItems: Int
        get() = sandboxDishes.sumOf { it.selectedCount }

    val tier1ZeroModelCount: Int
        get() = executionLogs.count {
            it.tier == ExecutionTier.FAST_INTENT || it.tier == ExecutionTier.LAYOUT_TREE
        }

    val cloudHybridCount: Int
        get() = executionLogs.count { it.tier == ExecutionTier.CLOUD_HYBRID }

    val blockedOrProtectedCount: Int
        get() = executionLogs.count {
            it.tier == ExecutionTier.GUARDRAIL_BLOCKED ||
                it.tier == ExecutionTier.CONFIRM_REQUIRED ||
                it.tier == ExecutionTier.CANCELLED
        }

    val liveLayoutNodes: List<SandboxNode>
        get() = when (sandboxAnomalyMode) {
            SandboxAnomalyMode.SECURE_PAYMENT_PAGE -> listOf(
                SandboxNode(
                    nodeId = "node_flag_secure_shield",
                    role = "SecureSurface",
                    label = "FLAG_SECURE 金融安全窗口（系统已屏蔽节点导出与截屏）",
                    boundsLabel = "[0, 0, 1080, 2400]",
                    clickable = false,
                    isPaymentProtected = true
                )
            )
            SandboxAnomalyMode.MISSING_LAYOUT_TREE -> listOf(
                SandboxNode(
                    nodeId = "node_opaque_canvas",
                    role = "CustomCanvas / WebView",
                    label = "<无可用语义文字节点 · 需降级 Tier 2 视觉/OCR 识别>",
                    boundsLabel = "[0, 160, 1080, 2100]",
                    clickable = true
                )
            )
            else -> buildList {
                if (sandboxAnomalyMode == SandboxAnomalyMode.POPUP_AD) {
                    add(
                        SandboxNode(
                            nodeId = "node_popup_ad_overlay",
                            role = "ModalDialog",
                            label = "突发弹窗：领 20 元外卖红包 / 立即升级（遮挡原页面）",
                            boundsLabel = "[80, 420, 1000, 1480]",
                            clickable = true,
                            isPaymentProtected = false
                        )
                    )
                }
                add(
                    SandboxNode(
                        nodeId = "node_search_input",
                        role = "EditText",
                        label = if (sandboxSearchQuery.isBlank()) "搜索菜品..." else sandboxSearchQuery,
                        boundsLabel = "[32, 180, 928, 268]",
                        clickable = true
                    )
                )
                SandboxCategory.entries.forEachIndexed { idx, cat ->
                    add(
                        SandboxNode(
                            nodeId = "node_tab_${cat.name.lowercase()}",
                            role = "FilterChip",
                            label = cat.title,
                            boundsLabel = "[${32 + idx * 180}, 288, ${192 + idx * 180}, 356]",
                            clickable = true
                        )
                    )
                }
                filteredDishes.forEachIndexed { idx, dish ->
                    val top = 384 + idx * 140
                    add(
                        SandboxNode(
                            nodeId = dish.id,
                            role = "DishCard",
                            label = "${dish.name} ¥${dish.price} (已选 ${dish.selectedCount})",
                            boundsLabel = "[32, $top, 928, ${top + 120}]",
                            clickable = true
                        )
                    )
                }
                add(
                    SandboxNode(
                        nodeId = "node_checkout_pay",
                        role = "Button",
                        label = "去结算 / 立即支付 (¥$sandboxTotalAmount)",
                        boundsLabel = "[32, 1320, 928, 1416]",
                        clickable = true,
                        isPaymentProtected = true
                    )
                )
            }
        }
}

private fun defaultSandboxDishes(): List<SandboxDish> = listOf(
    SandboxDish("node_dish_tonkotsu", "招牌浓汤豚骨拉面", SandboxCategory.RAMEN, 28, "人气推荐"),
    SandboxDish("node_dish_shoyu", "经典东京酱油拉面", SandboxCategory.RAMEN, 18, "性价比最高"),
    SandboxDish("node_dish_garlic", "黑蒜油厚切叉烧拉面", SandboxCategory.RAMEN, 34, "浓香双叉烧"),
    SandboxDish("node_dish_spicy", "地狱辣味增拉面", SandboxCategory.RAMEN, 30, "微辣/中辣"),
    SandboxDish("node_dish_gyoza", "黄金脆皮煎饺", SandboxCategory.SIDES, 14, "6只装"),
    SandboxDish("node_dish_oolong", "冰镇乌龙茶", SandboxCategory.SIDES, 8, "无糖解腻")
)

class LocalPilotViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val intentRouter = FastIntentRouter(appContext)
    private val speechController = OnDeviceSpeechController(appContext)
    private val ocrEngine = LocalVisionOcrEngine(appContext)
    private val telemetryProvider = HardwareTelemetryProvider(appContext)
    private val cloudPlanner = CloudLlmPlanner()

    private val prefPreDispatchKey = booleanPreferencesKey("pre_dispatch_buffer_enabled")
    private val prefContinuousKey = booleanPreferencesKey("floating_continuous_mode")
    private val prefAudioDuckingKey = booleanPreferencesKey("floating_audio_ducking")
    private val prefWakeWordKey = booleanPreferencesKey("floating_require_wake_word")
    private val prefShortVideoFilterKey = booleanPreferencesKey("floating_short_video_filter")
    private val prefBluetoothProtectKey = booleanPreferencesKey("bluetooth_media_protect")
    private val prefThermalSaverKey = booleanPreferencesKey("thermal_saver_enabled")

    private val prefCloudEnabledKey = booleanPreferencesKey("cloud_fallback_enabled")
    private val prefCloudVisionKey = booleanPreferencesKey("cloud_vision_enabled")
    private val prefCloudPrivacyKey = booleanPreferencesKey("cloud_privacy_redaction")
    private val prefCloudBaseUrlKey = stringPreferencesKey("cloud_base_url")
    private val prefCloudModelKey = stringPreferencesKey("cloud_model_name")
    private val prefCloudApiKeyEncKey = stringPreferencesKey("cloud_api_key_encrypted")

    private val prefGuiGroundingEnabledKey = booleanPreferencesKey("cloud_gui_grounding_enabled")
    private val prefGuiBaseUrlKey = stringPreferencesKey("cloud_gui_base_url")
    private val prefGuiModelKey = stringPreferencesKey("cloud_gui_model_name")
    private val prefGuiApiKeyEncKey = stringPreferencesKey("cloud_gui_api_key_encrypted")

    private val prefAsrFallbackEnabledKey = booleanPreferencesKey("cloud_asr_fallback_enabled")
    private val prefPreferCloudAsrKey = booleanPreferencesKey("cloud_asr_prefer_direct")
    private val prefAsrBaseUrlKey = stringPreferencesKey("cloud_asr_base_url")
    private val prefAsrModelKey = stringPreferencesKey("cloud_asr_model_name")
    private val prefAsrApiKeyEncKey = stringPreferencesKey("cloud_asr_api_key_encrypted")

    private val prefPreferLocalOfflineAsrKey = booleanPreferencesKey("local_offline_asr_prefer")
    private val prefLocalAsrMirrorKey = stringPreferencesKey("local_offline_asr_mirror")

    private val _uiState = MutableStateFlow(LocalPilotUiState())
    val uiState: StateFlow<LocalPilotUiState> = _uiState.asStateFlow()

    val speechState: StateFlow<SpeechRecognitionState> = speechController.state

    private var activeDispatchJob: Job? = null
    private var localAsrDownloadJob: Job? = null
    private var activeCloudApiKey: String = ""
    private var activeGuiApiKey: String = ""
    private var activeAsrApiKey: String = ""

    init {
        viewModelScope.launch {
            appContext.pilotDataStore.data.collect { prefs ->
                val preDispatch = prefs[prefPreDispatchKey] ?: true
                val continuous = prefs[prefContinuousKey] ?: true
                val ducking = prefs[prefAudioDuckingKey] ?: true
                val wakeWord = prefs[prefWakeWordKey] ?: true
                val shortFilter = prefs[prefShortVideoFilterKey] ?: true
                val btProtect = prefs[prefBluetoothProtectKey] ?: true
                val thermalSaver = prefs[prefThermalSaverKey] ?: true

                val cloudEnabled = prefs[prefCloudEnabledKey] ?: true
                val cloudVision = prefs[prefCloudVisionKey] ?: true
                val cloudPrivacy = prefs[prefCloudPrivacyKey] ?: true
                val cloudUrl = prefs[prefCloudBaseUrlKey] ?: "https://api.deepseek.com"
                val cloudModel = prefs[prefCloudModelKey] ?: "deepseek-chat"
                val encKey = prefs[prefCloudApiKeyEncKey].orEmpty()
                val decryptedUserKey = if (encKey.isNotEmpty()) KeystoreCipher.decrypt(encKey) else ""
                val buildKey = BuildConfig.CLOUD_LLM_API_KEY
                    .takeIf { it.isNotBlank() && !it.startsWith("MY_") }
                    .orEmpty()

                val resolvedKey = decryptedUserKey.ifBlank { buildKey }
                activeCloudApiKey = resolvedKey

                val guiEnabled = prefs[prefGuiGroundingEnabledKey] ?: true
                val guiUrl = prefs[prefGuiBaseUrlKey] ?: "https://open.bigmodel.cn/api/paas/v4"
                val guiModel = prefs[prefGuiModelKey] ?: "autoglm-phone"
                val guiEncKey = prefs[prefGuiApiKeyEncKey].orEmpty()
                val decryptedGuiKey = if (guiEncKey.isNotEmpty()) KeystoreCipher.decrypt(guiEncKey) else ""
                activeGuiApiKey = decryptedGuiKey.ifBlank { resolvedKey }

                val asrFallback = prefs[prefAsrFallbackEnabledKey] ?: true
                val preferCloudAsr = prefs[prefPreferCloudAsrKey] ?: false
                val asrUrl = prefs[prefAsrBaseUrlKey] ?: "https://api.siliconflow.cn/v1"
                val asrModel = prefs[prefAsrModelKey] ?: "FunAudioLLM/SenseVoiceSmall"
                val asrEncKey = prefs[prefAsrApiKeyEncKey].orEmpty()
                val decryptedAsrKey = if (asrEncKey.isNotEmpty()) KeystoreCipher.decrypt(asrEncKey) else ""
                activeAsrApiKey = decryptedAsrKey.ifBlank { resolvedKey }

                val preferLocalOffline = prefs[prefPreferLocalOfflineAsrKey] ?: true
                val selectedMirror = prefs[prefLocalAsrMirrorKey] ?: OfflineModelMirror.HF_MIRROR.name
                val localFilesStatus = LocalOfflineAsrManager.inspectModelFiles(appContext)

                val keySource = when {
                    decryptedUserKey.isNotBlank() -> "本地 KeyStore 加密密钥"
                    buildKey.isNotBlank() -> "AI Studio Secrets 构建密钥"
                    else -> "未配置密钥（仅走本地引擎）"
                }

                FloatingPilotBridge.setContinuousMode(continuous)
                FloatingPilotBridge.setAudioDuckingEnabled(ducking)
                FloatingPilotBridge.setRequireWakeWord(wakeWord)
                FloatingPilotBridge.setShortVideoFilter(shortFilter)
                FloatingPilotBridge.setBluetoothMediaProtect(btProtect)
                FloatingPilotBridge.setThermalSaverEnabled(thermalSaver)
                FloatingPilotBridge.updateLocalAsrStatus(
                    preferLocal = preferLocalOffline,
                    modelReady = localFilesStatus.isReady
                )
                FloatingPilotBridge.updateAsrConfig(
                    fallbackEnabled = asrFallback,
                    preferCloud = preferCloudAsr,
                    baseUrl = asrUrl,
                    modelName = asrModel,
                    apiKey = activeAsrApiKey
                )
                FloatingPilotBridge.updateGuiConfig(
                    enabled = guiEnabled,
                    baseUrl = guiUrl,
                    modelName = guiModel,
                    apiKey = activeGuiApiKey,
                    privacyRedaction = cloudPrivacy
                )

                _uiState.update { state ->
                    state.copy(
                        preDispatchBufferEnabled = preDispatch,
                        bluetoothProtectEnabled = btProtect,
                        thermalSaverEnabled = thermalSaver,
                        localAsr = state.localAsr.copy(
                            preferLocalOfflineAsr = preferLocalOffline,
                            isModelReady = localFilesStatus.isReady,
                            hasModelFile = localFilesStatus.hasModelFile,
                            hasTokensFile = localFilesStatus.hasTokensFile,
                            modelSizeMb = localFilesStatus.totalSizeMb,
                            selectedMirrorId = selectedMirror
                        ),
                        cloudConfig = state.cloudConfig.copy(
                            enabled = cloudEnabled,
                            baseUrl = cloudUrl,
                            modelName = cloudModel,
                            useCloudForVisionQa = cloudVision,
                            privacyRedactionEnabled = cloudPrivacy,
                            hasApiKey = resolvedKey.isNotBlank(),
                            keySourceLabel = keySource,
                            guiGroundingEnabled = guiEnabled,
                            guiBaseUrl = guiUrl,
                            guiModelName = guiModel,
                            hasCustomGuiKey = decryptedGuiKey.isNotBlank(),
                            asrFallbackEnabled = asrFallback,
                            preferCloudAsr = preferCloudAsr,
                            asrBaseUrl = asrUrl,
                            asrModelName = asrModel,
                            hasCustomAsrKey = decryptedAsrKey.isNotBlank()
                        )
                    )
                }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val apps = intentRouter.queryLaunchableApps()
            val specs = telemetryProvider.collectDeviceSpecs()
            val audioRoute = speechController.detectAudioRouteStatus()
            syncThermalBridge(specs, _uiState.value.thermalSaverEnabled)
            FloatingPilotBridge.updateAudioRouteLabel(audioRoute.label)
            _uiState.update {
                it.copy(
                    installedApps = apps,
                    deviceSpecs = specs,
                    audioRouteStatus = audioRoute
                )
            }
        }

        viewModelScope.launch {
            FloatingPilotBridge.events.collect { event ->
                when (event) {
                    is FloatingBridgeEvent.RecordLog -> {
                        _uiState.update { state ->
                            state.copy(executionLogs = listOf(event.entry) + state.executionLogs.take(39))
                        }
                    }
                    is FloatingBridgeEvent.DispatchInAppCommand -> {
                        _uiState.update { it.copy(commandInput = event.command) }
                        submitCommand(event.command, sttLatencyMs = event.sttMs)
                    }
                }
            }
        }
    }

    fun isOnDeviceSttSupported(): Boolean = speechController.isOnDeviceSupported()

    fun updateCommandInput(text: String) {
        _uiState.update { it.copy(commandInput = text) }
    }

    fun updateVisionQuery(query: String) {
        _uiState.update { it.copy(visionQuery = query) }
    }

    fun consumeNavigationRequest() {
        _uiState.update { it.copy(navigationRequest = null) }
    }

    fun consumeCameraLaunchSignal() {
        _uiState.update { it.copy(launchCameraSignal = false) }
    }

    fun togglePreDispatchBuffer(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefPreDispatchKey] = enabled }
        }
    }

    fun setFloatingContinuousMode(enabled: Boolean) {
        FloatingPilotBridge.setContinuousMode(enabled)
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefContinuousKey] = enabled }
        }
    }

    fun setFloatingAudioDucking(enabled: Boolean) {
        FloatingPilotBridge.setAudioDuckingEnabled(enabled)
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefAudioDuckingKey] = enabled }
        }
    }

    fun setFloatingWakeWord(enabled: Boolean) {
        FloatingPilotBridge.setRequireWakeWord(enabled)
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefWakeWordKey] = enabled }
        }
    }

    fun setFloatingShortVideoFilter(enabled: Boolean) {
        FloatingPilotBridge.setShortVideoFilter(enabled)
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefShortVideoFilterKey] = enabled }
        }
    }

    fun toggleBluetoothProtect(enabled: Boolean) {
        FloatingPilotBridge.setBluetoothMediaProtect(enabled)
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefBluetoothProtectKey] = enabled }
        }
    }

    fun toggleThermalSaver(enabled: Boolean) {
        FloatingPilotBridge.setThermalSaverEnabled(enabled)
        _uiState.value.deviceSpecs?.let { syncThermalBridge(it, enabled) }
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefThermalSaverKey] = enabled }
        }
    }

    fun toggleCloudFallback(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefCloudEnabledKey] = enabled }
        }
    }

    fun toggleCloudVision(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefCloudVisionKey] = enabled }
        }
    }

    fun toggleCloudPrivacyRedaction(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefCloudPrivacyKey] = enabled }
        }
    }

    fun saveCloudConfig(baseUrl: String, modelName: String, rawApiKeyInput: String) {
        val urlCheck = cloudPlanner.validateEndpointUrl(baseUrl)
        if (urlCheck is CloudLlmPlanner.UrlValidationResult.Invalid) {
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = urlCheck.message))
            }
            return
        }

        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanModel = modelName.trim().ifEmpty { "deepseek-chat" }
        val trimmedKey = rawApiKeyInput.trim()

        viewModelScope.launch {
            var encryptFailed = false
            appContext.pilotDataStore.edit { prefs ->
                prefs[prefCloudBaseUrlKey] = cleanUrl
                prefs[prefCloudModelKey] = cleanModel
                if (trimmedKey.isNotEmpty()) {
                    val encrypted = KeystoreCipher.encrypt(trimmedKey)
                    if (encrypted != null) {
                        prefs[prefCloudApiKeyEncKey] = encrypted
                    } else {
                        encryptFailed = true
                    }
                }
            }
            val note = when {
                encryptFailed -> "接口与模型已保存，但设备 KeyStore 加密密钥失败，请重试。"
                trimmedKey.isNotEmpty() -> "已通过 Android KeyStore 加密保存密钥，模型：$cleanModel"
                else -> "已更新云端接口与模型配置：$cleanModel"
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = note))
            }
        }
    }

    fun clearCustomCloudKey() {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { prefs ->
                prefs.remove(prefCloudApiKeyEncKey)
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = "已清除本地保存的自定义密钥"))
            }
        }
    }

    fun testCloudConnection() {
        val cfg = _uiState.value.cloudConfig
        val key = activeCloudApiKey
        viewModelScope.launch {
            _uiState.update { it.copy(cloudConfig = it.cloudConfig.copy(isTestingConnection = true, lastTestNote = "正在测试云端非思考接口连通性...")) }
            val (_, msg) = cloudPlanner.pingEndpoint(cfg.baseUrl, key, cfg.modelName)
            _uiState.update {
                it.copy(
                    cloudConfig = it.cloudConfig.copy(
                        isTestingConnection = false,
                        lastTestNote = msg
                    )
                )
            }
        }
    }

    fun toggleGuiGrounding(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefGuiGroundingEnabledKey] = enabled }
        }
    }

    fun saveGuiConfig(baseUrl: String, modelName: String, rawApiKeyInput: String) {
        val urlCheck = cloudPlanner.validateEndpointUrl(baseUrl)
        if (urlCheck is CloudLlmPlanner.UrlValidationResult.Invalid) {
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = "GUI 接口无效：${urlCheck.message}"))
            }
            return
        }
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanModel = modelName.trim().ifEmpty { "autoglm-phone" }
        val trimmedKey = rawApiKeyInput.trim()

        viewModelScope.launch {
            var encryptFailed = false
            appContext.pilotDataStore.edit { prefs ->
                prefs[prefGuiBaseUrlKey] = cleanUrl
                prefs[prefGuiModelKey] = cleanModel
                if (trimmedKey.isNotEmpty()) {
                    val encrypted = KeystoreCipher.encrypt(trimmedKey)
                    if (encrypted != null) {
                        prefs[prefGuiApiKeyEncKey] = encrypted
                    } else {
                        encryptFailed = true
                    }
                }
            }
            val note = when {
                encryptFailed -> "GUI 模型配置已保存，但视觉密钥加密失败，请重试。"
                trimmedKey.isNotEmpty() -> "已通过 KeyStore 加密保存视觉定位配置：$cleanModel"
                else -> "已更新国内 App 视觉定位模型：$cleanModel（未单独填密钥时默认复用主密钥）"
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = note))
            }
        }
    }

    fun clearCustomGuiKey() {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { prefs ->
                prefs.remove(prefGuiApiKeyEncKey)
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = "已清除独立视觉定位密钥，将默认复用云端主密钥"))
            }
        }
    }

    fun testGuiConnection() {
        val cfg = _uiState.value.cloudConfig
        val key = activeGuiApiKey
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    cloudConfig = it.cloudConfig.copy(
                        isTestingConnection = true,
                        lastTestNote = "正在测试视觉定位接口连通性 (${cfg.guiModelName})..."
                    )
                )
            }
            val (ok, msg) = cloudPlanner.pingEndpoint(cfg.guiBaseUrl, key, cfg.guiModelName)
            val finalMsg = if (!ok &&
                cfg.guiBaseUrl.contains("bigmodel.cn", ignoreCase = true) &&
                cfg.guiModelName.equals("autoglm-phone", ignoreCase = true)
            ) {
                val (fbOk, fbMsg) = cloudPlanner.pingEndpoint(cfg.guiBaseUrl, key, "glm-4v-flash")
                if (fbOk) {
                    "当前 Key 无法调用 autoglm-phone（$msg）；但免费视觉模型 glm-4v-flash 已连通！建议点击「GLM-4V-Flash」预设并保存。"
                } else {
                    "$msg；尝试 glm-4v-flash：$fbMsg"
                }
            } else {
                msg
            }
            _uiState.update {
                it.copy(
                    cloudConfig = it.cloudConfig.copy(
                        isTestingConnection = false,
                        lastTestNote = finalMsg
                    )
                )
            }
        }
    }

    fun toggleAsrFallback(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefAsrFallbackEnabledKey] = enabled }
        }
    }

    fun togglePreferCloudAsr(enabled: Boolean) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefPreferCloudAsrKey] = enabled }
        }
    }

    fun saveAsrConfig(baseUrl: String, modelName: String, rawApiKeyInput: String) {
        val urlCheck = cloudPlanner.validateEndpointUrl(baseUrl)
        if (urlCheck is CloudLlmPlanner.UrlValidationResult.Invalid) {
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = "ASR 接口无效：${urlCheck.message}"))
            }
            return
        }
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanModel = modelName.trim().ifEmpty { "FunAudioLLM/SenseVoiceSmall" }
        val trimmedKey = rawApiKeyInput.trim()

        viewModelScope.launch {
            var encryptFailed = false
            appContext.pilotDataStore.edit { prefs ->
                prefs[prefAsrBaseUrlKey] = cleanUrl
                prefs[prefAsrModelKey] = cleanModel
                if (trimmedKey.isNotEmpty()) {
                    val encrypted = KeystoreCipher.encrypt(trimmedKey)
                    if (encrypted != null) {
                        prefs[prefAsrApiKeyEncKey] = encrypted
                    } else {
                        encryptFailed = true
                    }
                }
            }
            val note = when {
                encryptFailed -> "ASR 配置已保存，但语音密钥加密失败，请重试。"
                trimmedKey.isNotEmpty() -> "已通过 KeyStore 加密保存语音识别密钥：$cleanModel"
                else -> "已更新中文语音识别模型：$cleanModel（未单独填密钥时复用主密钥）"
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = note))
            }
        }
    }

    fun clearCustomAsrKey() {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { prefs ->
                prefs.remove(prefAsrApiKeyEncKey)
            }
            _uiState.update { state ->
                state.copy(cloudConfig = state.cloudConfig.copy(lastTestNote = "已清除独立语音识别密钥，将默认复用云端主密钥"))
            }
        }
    }

    fun togglePreferLocalOfflineAsr(enabled: Boolean) {
        FloatingPilotBridge.updateLocalAsrStatus(
            preferLocal = enabled,
            modelReady = _uiState.value.localAsr.isModelReady
        )
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefPreferLocalOfflineAsrKey] = enabled }
        }
    }

    fun selectLocalAsrMirror(mirror: OfflineModelMirror) {
        viewModelScope.launch {
            appContext.pilotDataStore.edit { it[prefLocalAsrMirrorKey] = mirror.name }
        }
    }

    fun downloadLocalOfflineAsrModel() {
        if (localAsrDownloadJob?.isActive == true) return
        val mirror = OfflineModelMirror.entries.firstOrNull {
            it.name == _uiState.value.localAsr.selectedMirrorId
        } ?: OfflineModelMirror.HF_MIRROR

        localAsrDownloadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    localAsr = state.localAsr.copy(
                        isDownloading = true,
                        downloadProgress = 0.01f,
                        downloadStageLabel = "正在连接 ${mirror.label}...",
                        statusNote = null
                    )
                )
            }
            val result = LocalOfflineAsrManager.downloadModelBundle(appContext, mirror) { stage, frac, _, _ ->
                _uiState.update { state ->
                    state.copy(
                        localAsr = state.localAsr.copy(
                            downloadProgress = frac,
                            downloadStageLabel = stage
                        )
                    )
                }
            }
            result.fold(
                onSuccess = { filesStatus ->
                    FloatingPilotBridge.updateLocalAsrStatus(
                        preferLocal = _uiState.value.localAsr.preferLocalOfflineAsr,
                        modelReady = filesStatus.isReady
                    )
                    _uiState.update { state ->
                        state.copy(
                            localAsr = state.localAsr.copy(
                                isDownloading = false,
                                downloadProgress = 1f,
                                downloadStageLabel = "",
                                isModelReady = filesStatus.isReady,
                                hasModelFile = filesStatus.hasModelFile,
                                hasTokensFile = filesStatus.hasTokensFile,
                                modelSizeMb = filesStatus.totalSizeMb,
                                statusNote = "SenseVoice 离线中文模型已就绪！现在点击说话或开启悬浮窗即可 100% 断网本地识别。"
                            )
                        )
                    }
                    refreshDeviceSpecs()
                },
                onFailure = { err ->
                    val note = if (err is CancellationException) {
                        "已取消离线语音模型下载"
                    } else {
                        "下载失败：${err.message ?: "请检查网络或切换镜像源重试"}"
                    }
                    _uiState.update { state ->
                        state.copy(
                            localAsr = state.localAsr.copy(
                                isDownloading = false,
                                downloadProgress = 0f,
                                downloadStageLabel = "",
                                statusNote = note
                            )
                        )
                    }
                }
            )
        }
    }

    fun cancelLocalAsrDownload() {
        localAsrDownloadJob?.cancel()
        localAsrDownloadJob = null
        _uiState.update { state ->
            state.copy(
                localAsr = state.localAsr.copy(
                    isDownloading = false,
                    downloadProgress = 0f,
                    downloadStageLabel = "",
                    statusNote = "已取消离线语音模型下载"
                )
            )
        }
    }

    fun importLocalOfflineAsrFiles(uris: List<Uri>) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(localAsr = state.localAsr.copy(statusNote = "正在校验并导入本地模型文件..."))
            }
            val result = LocalOfflineAsrManager.importPickedFiles(appContext, uris)
            result.fold(
                onSuccess = { filesStatus ->
                    FloatingPilotBridge.updateLocalAsrStatus(
                        preferLocal = _uiState.value.localAsr.preferLocalOfflineAsr,
                        modelReady = filesStatus.isReady
                    )
                    val note = if (filesStatus.isReady) {
                        "导入成功！SenseVoice 离线中文引擎已就绪。"
                    } else {
                        val missing = buildList {
                            if (!filesStatus.hasModelFile) add("model.int8.onnx")
                            if (!filesStatus.hasTokensFile) add("tokens.txt")
                        }.joinToString("、")
                        "已导入部分文件，还缺少：$missing"
                    }
                    _uiState.update { state ->
                        state.copy(
                            localAsr = state.localAsr.copy(
                                isModelReady = filesStatus.isReady,
                                hasModelFile = filesStatus.hasModelFile,
                                hasTokensFile = filesStatus.hasTokensFile,
                                modelSizeMb = filesStatus.totalSizeMb,
                                statusNote = note
                            )
                        )
                    }
                    refreshDeviceSpecs()
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            localAsr = state.localAsr.copy(
                                statusNote = "导入失败：${err.message ?: "文件无效"}"
                            )
                        )
                    }
                }
            )
        }
    }

    fun deleteLocalOfflineAsrModel() {
        val status = LocalOfflineAsrManager.deleteModelFiles(appContext)
        FloatingPilotBridge.updateLocalAsrStatus(
            preferLocal = _uiState.value.localAsr.preferLocalOfflineAsr,
            modelReady = false
        )
        _uiState.update { state ->
            state.copy(
                localAsr = state.localAsr.copy(
                    isModelReady = status.isReady,
                    hasModelFile = status.hasModelFile,
                    hasTokensFile = status.hasTokensFile,
                    modelSizeMb = status.totalSizeMb,
                    statusNote = "已删除本地离线语音模型并释放存储空间"
                )
            )
        }
        refreshDeviceSpecs()
    }

    fun clearExecutionLogs() {
        _uiState.update { it.copy(executionLogs = emptyList(), pipelineSteps = emptyList()) }
    }

    fun startVoiceRecognition() {
        val route = speechController.detectAudioRouteStatus()
        FloatingPilotBridge.updateAudioRouteLabel(route.label)
        _uiState.update { it.copy(audioRouteStatus = route) }

        speechController.clearError()
        speechController.startListening(
            duckMediaAudio = FloatingPilotBridge.audioDuckingEnabled.value,
            protectBluetoothMediaQuality = _uiState.value.bluetoothProtectEnabled
        ) { recognizedText, sttMs ->
            _uiState.update { it.copy(commandInput = recognizedText) }
            submitCommand(recognizedText, sttLatencyMs = sttMs)
        }
    }

    fun stopAllPendingActions(userTriggered: Boolean = true) {
        speechController.stopListening(_uiState.value.bluetoothProtectEnabled)
        val hadPending = activeDispatchJob?.isActive == true || _uiState.value.pendingConfirmation != null
        activeDispatchJob?.cancel()
        activeDispatchJob = null

        val pendingText = _uiState.value.pendingCommandLabel ?: _uiState.value.pendingConfirmation?.originalCommand
        _uiState.update { state ->
            state.copy(
                pendingCommandLabel = null,
                pendingProgress = 0f,
                pendingConfirmation = null,
                pipelineSteps = state.pipelineSteps.map { step ->
                    if (step.status == PipelineStepStatus.PENDING ||
                        step.status == PipelineStepStatus.RUNNING ||
                        step.status == PipelineStepStatus.WAITING_CONFIRM
                    ) {
                        step.copy(status = PipelineStepStatus.CANCELLED, note = "已中止")
                    } else {
                        step
                    }
                }
            )
        }

        if (hadPending || userTriggered) {
            appendLog(
                command = pendingText ?: "停止指令",
                tier = ExecutionTier.CANCELLED,
                summary = if (hadPending) "已在发送执行前紧急取消操作" else "语音监听与待执行队列已清空",
                detail = "遵循本地安全中止机制：任何操作及多步流水线在最终派发前均可通过「停止」即时阻断。",
                latency = LatencyBreakdown(routeMs = 1L, totalMs = 1L),
                success = false
            )
        }
    }

    fun confirmPendingAction() {
        val pending = _uiState.value.pendingConfirmation ?: return
        _uiState.update { it.copy(pendingConfirmation = null) }

        val stepsToRun = listOf(pending.originalCommand) + pending.remainingSteps
        runCommandPipeline(
            steps = stepsToRun,
            sttLatencyMs = pending.sttMs,
            bypassConfirmFirstStep = true,
            forceSandboxContext = pending.targetSource == "SANDBOX"
        )
    }

    fun cancelPendingConfirmation() {
        val pending = _uiState.value.pendingConfirmation ?: return
        _uiState.update { state ->
            state.copy(
                pendingConfirmation = null,
                sandboxLastAction = "已取消高危操作「${pending.originalCommand}」",
                pipelineSteps = state.pipelineSteps.map { step ->
                    if (step.status == PipelineStepStatus.WAITING_CONFIRM || step.status == PipelineStepStatus.PENDING) {
                        step.copy(status = PipelineStepStatus.CANCELLED, note = "用户拒绝放行")
                    } else {
                        step
                    }
                }
            )
        }
        appendLog(
            command = pending.originalCommand,
            tier = ExecutionTier.CANCELLED,
            summary = "已取消高危不可逆操作",
            detail = "二次确认拦截生效：操作「${pending.originalCommand}」未执行。",
            latency = LatencyBreakdown(routeMs = 1L, totalMs = 1L),
            success = false
        )
    }

    fun submitCommand(rawCommand: String, sttLatencyMs: Long = 0L) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return

        if (PaymentGuardrail.isStopCommand(cmd)) {
            stopAllPendingActions(userTriggered = true)
            return
        }

        if (_uiState.value.pendingConfirmation != null && PaymentGuardrail.isConfirmCommand(cmd)) {
            confirmPendingAction()
            return
        }

        val steps = NaturalCommandNormalizer.splitCompoundCommands(cmd)
        runCommandPipeline(
            steps = steps,
            sttLatencyMs = sttLatencyMs,
            bypassConfirmFirstStep = false,
            forceSandboxContext = false
        )
    }

    private fun runCommandPipeline(
        steps: List<String>,
        sttLatencyMs: Long,
        bypassConfirmFirstStep: Boolean,
        forceSandboxContext: Boolean
    ) {
        if (steps.isEmpty()) return

        activeDispatchJob?.cancel()
        val initialItems = if (steps.size > 1) {
            steps.mapIndexed { idx, s ->
                PipelineStepItem(index = idx + 1, command = s, status = PipelineStepStatus.PENDING)
            }
        } else {
            emptyList()
        }
        _uiState.update {
            it.copy(
                pendingConfirmation = null,
                pipelineSteps = initialItems
            )
        }

        activeDispatchJob = viewModelScope.launch {
            try {
                if (_uiState.value.preDispatchBufferEnabled && !bypassConfirmFirstStep) {
                    val bufferSteps = 12
                    val totalWaitMs = 900L
                    val label = if (steps.size > 1) "多步任务 (${steps.size} 步)：${steps.first()}..." else steps.first()
                    _uiState.update { it.copy(pendingCommandLabel = label, pendingProgress = 0f) }
                    for (i in 1..bufferSteps) {
                        delay(totalWaitMs / bufferSteps)
                        _uiState.update { it.copy(pendingProgress = i.toFloat() / bufferSteps) }
                    }
                }
                _uiState.update { it.copy(pendingCommandLabel = null, pendingProgress = 0f) }

                for (idx in steps.indices) {
                    val stepCmd = steps[idx]
                    updatePipelineStep(idx, PipelineStepStatus.RUNNING, "校验中")

                    val routeStart = SystemClock.elapsedRealtime()
                    val riskVerdict = PaymentGuardrail.inspectActionRisk(stepCmd)

                    if (riskVerdict.riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
                        val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)
                        updatePipelineStep(idx, PipelineStepStatus.BLOCKED, "资金围栏阻断")
                        markRemainingStepsCancelled(idx + 1, "前置步骤被资金围栏拦截")
                        if (forceSandboxContext) {
                            _uiState.update {
                                it.copy(
                                    sandboxHighlightedNodeId = "node_checkout_pay",
                                    sandboxLastAction = "安全围栏拦截：${riskVerdict.reason}"
                                )
                            }
                        }
                        appendLog(
                            command = stepCmd,
                            tier = ExecutionTier.GUARDRAIL_BLOCKED,
                            summary = "已拦截资金/支付操作",
                            detail = riskVerdict.reason,
                            latency = LatencyBreakdown(
                                sttMs = if (idx == 0) sttLatencyMs else 0L,
                                routeMs = routeMs,
                                totalMs = (if (idx == 0) sttLatencyMs else 0L) + routeMs
                            ),
                            success = false
                        )
                        return@launch
                    }

                    val shouldBypassConfirm = bypassConfirmFirstStep && idx == 0
                    if (!shouldBypassConfirm && riskVerdict.riskLevel == PaymentGuardrail.RiskLevel.CONFIRM_REQUIRED) {
                        val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)
                        updatePipelineStep(idx, PipelineStepStatus.WAITING_CONFIRM, "等待高危确认")
                        val pending = PendingConfirmation(
                            id = UUID.randomUUID().toString(),
                            originalCommand = stepCmd,
                            matchedKeyword = riskVerdict.matchedKeyword.orEmpty(),
                            reason = riskVerdict.reason,
                            targetSource = if (forceSandboxContext) "SANDBOX" else "CONSOLE",
                            remainingSteps = steps.drop(idx + 1),
                            sttMs = if (idx == 0) sttLatencyMs else 0L
                        )
                        _uiState.update {
                            it.copy(
                                pendingConfirmation = pending,
                                sandboxLastAction = if (forceSandboxContext) "高危待确认：${riskVerdict.reason}" else it.sandboxLastAction
                            )
                        }
                        appendLog(
                            command = stepCmd,
                            tier = ExecutionTier.CONFIRM_REQUIRED,
                            summary = "高危不可逆操作等待确认",
                            detail = riskVerdict.reason,
                            latency = LatencyBreakdown(
                                sttMs = if (idx == 0) sttLatencyMs else 0L,
                                routeMs = routeMs,
                                totalMs = (if (idx == 0) sttLatencyMs else 0L) + routeMs
                            ),
                            success = false
                        )
                        return@launch
                    }

                    val routed = if (forceSandboxContext) {
                        RoutedAction.ExecuteSandboxCommand(stepCmd, "沙盒布局树直连")
                    } else {
                        intentRouter.route(stepCmd, _uiState.value.installedApps)
                    }
                    val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)
                    val stepStt = if (idx == 0) sttLatencyMs else 0L

                    val stepOk = dispatchSingleStep(routed, stepCmd, stepStt, routeMs)
                    if (stepOk) {
                        updatePipelineStep(idx, PipelineStepStatus.DONE, "执行完成")
                    } else {
                        updatePipelineStep(idx, PipelineStepStatus.BLOCKED, "执行中断")
                        markRemainingStepsCancelled(idx + 1, "上一步异常已中止后续流程")
                        return@launch
                    }

                    if (idx < steps.lastIndex) {
                        delay(260L)
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(pendingCommandLabel = null, pendingProgress = 0f) }
            }
        }
    }

    private suspend fun dispatchSingleStep(
        action: RoutedAction,
        cmd: String,
        sttLatencyMs: Long,
        routeMs: Long
    ): Boolean {
        return when (action) {
            is RoutedAction.LaunchAndroidIntent -> {
                val launched = tryLaunchIntent(action.intent)
                appendLog(
                    command = cmd,
                    tier = ExecutionTier.FAST_INTENT,
                    summary = if (launched) "已打开 ${action.targetLabel}" else "无法打开 ${action.targetLabel}",
                    detail = if (launched) action.description else "设备上未找到可处理该 Intent 的应用。",
                    latency = LatencyBreakdown(
                        sttMs = sttLatencyMs,
                        routeMs = routeMs,
                        totalMs = sttLatencyMs + routeMs
                    ),
                    success = launched
                )
                launched
            }

            is RoutedAction.ExecuteSandboxCommand -> {
                _uiState.update { it.copy(navigationRequest = AppTab.SANDBOX) }
                executeSandboxCommandInternal(cmd, sttLatencyMs, routeMs)
            }

            is RoutedAction.RouteToVisionQa -> {
                _uiState.update {
                    it.copy(
                        visionQuery = cmd,
                        navigationRequest = AppTab.VISION,
                        launchCameraSignal = action.openCamera
                    )
                }
                if (!action.openCamera) {
                    val bmp = _uiState.value.selectedBitmap ?: withContext(Dispatchers.Default) {
                        ocrEngine.createSampleRamenMenuBitmap()
                    }
                    runVisionAnalysisInternal(bmp, cmd, sttLatencyMs, routeMs)
                } else {
                    appendLog(
                        command = cmd,
                        tier = ExecutionTier.VISION_OCR,
                        summary = "已切换至视觉问答并准备拍照",
                        detail = action.description,
                        latency = LatencyBreakdown(
                            sttMs = sttLatencyMs,
                            routeMs = routeMs,
                            totalMs = sttLatencyMs + routeMs
                        ),
                        success = true
                    )
                }
                true
            }

            is RoutedAction.ShortVideoControl -> {
                val outcome = AccessibilityExecutor.execute(action, cloudPlanner = cloudPlanner)
                appendLog(
                    command = cmd,
                    tier = if (outcome.usedVisionGrounding) ExecutionTier.CLOUD_HYBRID else ExecutionTier.FAST_INTENT,
                    summary = if (outcome.success) {
                        if (outcome.usedVisionGrounding) "视觉定位点击 (${outcome.modelUsed})" else "无障碍执行：${action.actionLabel}"
                    } else {
                        "无障碍提示：${action.actionLabel}"
                    },
                    detail = outcome.detail,
                    latency = LatencyBreakdown(
                        sttMs = sttLatencyMs,
                        routeMs = routeMs,
                        cloudMs = outcome.cloudMs,
                        totalMs = sttLatencyMs + routeMs + outcome.cloudMs
                    ),
                    success = outcome.success
                )
                outcome.success
            }

            is RoutedAction.UnmatchedLocal -> {
                val cfg = _uiState.value.cloudConfig
                if (cfg.enabled && activeCloudApiKey.isNotBlank()) {
                    tryCloudFallbackForCommand(cmd, sttLatencyMs, routeMs)
                } else {
                    val extraHint = if (cfg.enabled && activeCloudApiKey.isBlank()) {
                        "（提示：开启云端兜底后填入 API Key，即可让云端极速模型接管此类复杂口语）"
                    } else {
                        ""
                    }
                    appendLog(
                        command = cmd,
                        tier = ExecutionTier.FAST_INTENT,
                        summary = "未匹配到本地直达规则",
                        detail = "${action.suggestion} $extraHint".trim(),
                        latency = LatencyBreakdown(
                            sttMs = sttLatencyMs,
                            routeMs = routeMs,
                            totalMs = sttLatencyMs + routeMs
                        ),
                        success = false
                    )
                    false
                }
            }
        }
    }

    private suspend fun tryCloudFallbackForCommand(
        cmd: String,
        sttLatencyMs: Long,
        routeMs: Long
    ): Boolean {
        val state = _uiState.value
        val cfg = state.cloudConfig
        if (state.sandboxAnomalyMode == SandboxAnomalyMode.SECURE_PAYMENT_PAGE) {
            appendLog(
                command = cmd,
                tier = ExecutionTier.GUARDRAIL_BLOCKED,
                summary = "金融安全页禁止上传云端",
                detail = "当前处于 FLAG_SECURE 隐私保护模式，本地围栏已拦截任何云端模型请求。",
                latency = LatencyBreakdown(sttMs = sttLatencyMs, routeMs = routeMs, totalMs = sttLatencyMs + routeMs),
                success = false
            )
            return false
        }

        val dishSummary = state.sandboxDishes.joinToString("、") { "${it.name}(¥${it.price})" }
        val appLabels = state.installedApps.map { it.label }

        return when (
            val outcome = cloudPlanner.planCommand(
                userCommand = cmd,
                installedAppLabels = appLabels,
                sandboxDishSummary = dishSummary,
                baseUrl = cfg.baseUrl,
                apiKey = activeCloudApiKey,
                modelName = cfg.modelName,
                privacyRedactionEnabled = cfg.privacyRedactionEnabled
            )
        ) {
            is CloudPlanResult.BlockedByPrivacy -> {
                appendLog(
                    command = cmd,
                    tier = ExecutionTier.GUARDRAIL_BLOCKED,
                    summary = "本地隐私脱敏阻止上传云端",
                    detail = outcome.reason,
                    latency = LatencyBreakdown(sttMs = sttLatencyMs, routeMs = routeMs, totalMs = sttLatencyMs + routeMs),
                    success = false
                )
                false
            }

            is CloudPlanResult.Failure -> {
                appendLog(
                    command = cmd,
                    tier = ExecutionTier.CLOUD_HYBRID,
                    summary = "云端极速兜底暂不可用",
                    detail = outcome.reason,
                    latency = LatencyBreakdown(sttMs = sttLatencyMs, routeMs = routeMs, totalMs = sttLatencyMs + routeMs),
                    success = false
                )
                false
            }

            is CloudPlanResult.Success -> {
                val plan = outcome.plan
                val cloudMs = outcome.latencyMs
                when (plan.kind.uppercase()) {
                    "SANDBOX_STEPS" -> {
                        val safeSteps = plan.steps.filter { it.isNotBlank() }.take(4)
                        val blockedByLocal = safeSteps.firstOrNull { PaymentGuardrail.inspectCommand(it).blocked }
                        if (blockedByLocal != null || safeSteps.isEmpty()) {
                            appendLog(
                                command = cmd,
                                tier = ExecutionTier.GUARDRAIL_BLOCKED,
                                summary = "云端规划动作被本地围栏拦截",
                                detail = "云端建议包含受限支付或空动作，已在本地拒绝执行。",
                                latency = LatencyBreakdown(
                                    sttMs = sttLatencyMs,
                                    routeMs = routeMs,
                                    cloudMs = cloudMs,
                                    totalMs = sttLatencyMs + routeMs + cloudMs
                                ),
                                success = false
                            )
                            return false
                        }
                        appendLog(
                            command = cmd,
                            tier = ExecutionTier.CLOUD_HYBRID,
                            summary = "云端极速规划 ${safeSteps.size} 步沙盒动作 (${outcome.modelUsed})",
                            detail = "${plan.reply.ifEmpty { "已将自然口语拆解为本地安全操作流" }}：${safeSteps.joinToString(" → ")}",
                            latency = LatencyBreakdown(
                                sttMs = sttLatencyMs,
                                routeMs = routeMs,
                                cloudMs = cloudMs,
                                totalMs = sttLatencyMs + routeMs + cloudMs
                            ),
                            success = true
                        )
                        _uiState.update { it.copy(navigationRequest = AppTab.SANDBOX) }
                        for (s in safeSteps) {
                            executeSandboxCommandInternal(s, sttLatencyMs = 0L, initialRouteMs = 1L)
                            delay(220L)
                        }
                        true
                    }

                    "OPEN_APP" -> {
                        val routed = intentRouter.route("打开${plan.target}", state.installedApps)
                        if (routed is RoutedAction.LaunchAndroidIntent) {
                            val ok = tryLaunchIntent(routed.intent)
                            appendLog(
                                command = cmd,
                                tier = ExecutionTier.CLOUD_HYBRID,
                                summary = if (ok) "云端语义识别 → 打开 ${routed.targetLabel}" else "未能打开 ${routed.targetLabel}",
                                detail = plan.reply.ifEmpty { routed.description },
                                latency = LatencyBreakdown(
                                    sttMs = sttLatencyMs,
                                    routeMs = routeMs,
                                    cloudMs = cloudMs,
                                    totalMs = sttLatencyMs + routeMs + cloudMs
                                ),
                                success = ok
                            )
                            ok
                        } else {
                            appendLog(
                                command = cmd,
                                tier = ExecutionTier.CLOUD_HYBRID,
                                summary = "云端回答 (${outcome.modelUsed})",
                                detail = plan.reply.ifEmpty { "未在本机找到应用「${plan.target}」" },
                                latency = LatencyBreakdown(
                                    sttMs = sttLatencyMs,
                                    routeMs = routeMs,
                                    cloudMs = cloudMs,
                                    totalMs = sttLatencyMs + routeMs + cloudMs
                                ),
                                success = false
                            )
                            false
                        }
                    }

                    "WEB_SEARCH" -> {
                        val routed = intentRouter.route("搜索 ${plan.target.ifEmpty { cmd }}", state.installedApps)
                        val ok = (routed as? RoutedAction.LaunchAndroidIntent)?.let { tryLaunchIntent(it.intent) } == true
                        appendLog(
                            command = cmd,
                            tier = ExecutionTier.CLOUD_HYBRID,
                            summary = "云端规划联网搜索「${plan.target.ifEmpty { cmd }}」",
                            detail = plan.reply.ifEmpty { "已调起系统浏览器搜索相关内容" },
                            latency = LatencyBreakdown(
                                sttMs = sttLatencyMs,
                                routeMs = routeMs,
                                cloudMs = cloudMs,
                                totalMs = sttLatencyMs + routeMs + cloudMs
                            ),
                            success = ok
                        )
                        ok
                    }

                    else -> {
                        appendLog(
                            command = cmd,
                            tier = ExecutionTier.CLOUD_HYBRID,
                            summary = "云端非思考模式极速回答 (${outcome.modelUsed})",
                            detail = plan.reply.ifEmpty { "已完成推理" },
                            latency = LatencyBreakdown(
                                sttMs = sttLatencyMs,
                                routeMs = routeMs,
                                cloudMs = cloudMs,
                                totalMs = sttLatencyMs + routeMs + cloudMs
                            ),
                            success = true
                        )
                        true
                    }
                }
            }
        }
    }

    private fun updatePipelineStep(index: Int, status: PipelineStepStatus, note: String) {
        _uiState.update { state ->
            if (index !in state.pipelineSteps.indices) return@update state
            val updated = state.pipelineSteps.toMutableList()
            updated[index] = updated[index].copy(status = status, note = note)
            state.copy(pipelineSteps = updated)
        }
    }

    private fun markRemainingStepsCancelled(startIndex: Int, note: String) {
        _uiState.update { state ->
            if (startIndex >= state.pipelineSteps.size) return@update state
            val updated = state.pipelineSteps.mapIndexed { i, item ->
                if (i >= startIndex && item.status == PipelineStepStatus.PENDING) {
                    item.copy(status = PipelineStepStatus.CANCELLED, note = note)
                } else {
                    item
                }
            }
            state.copy(pipelineSteps = updated)
        }
    }

    private fun tryLaunchIntent(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun updateSandboxSearch(query: String) {
        _uiState.update {
            it.copy(
                sandboxSearchQuery = query,
                sandboxHighlightedNodeId = "node_search_input",
                sandboxLastAction = "布局节点输入：node_search_input = \"$query\""
            )
        }
    }

    fun selectSandboxCategory(category: SandboxCategory) {
        _uiState.update {
            it.copy(
                sandboxCategory = category,
                sandboxHighlightedNodeId = "node_tab_${category.name.lowercase()}",
                sandboxLastAction = "布局树直连点击：筛选「${category.title}」"
            )
        }
    }

    fun clickSandboxDish(dish: SandboxDish) {
        _uiState.update { state ->
            val updated = state.sandboxDishes.map {
                if (it.id == dish.id) it.copy(selectedCount = it.selectedCount + 1) else it
            }
            state.copy(
                sandboxDishes = updated,
                sandboxHighlightedNodeId = dish.id,
                lastTargetedDishId = dish.id,
                sandboxLastAction = "直接点击节点 ${dish.id}：已将「${dish.name}」(¥${dish.price}) 加入点单"
            )
        }
    }

    fun resetSandboxCart() {
        _uiState.update { state ->
            state.copy(
                sandboxDishes = defaultSandboxDishes(),
                sandboxCategory = SandboxCategory.ALL,
                sandboxSearchQuery = "",
                sandboxHighlightedNodeId = null,
                lastTargetedDishId = null,
                sandboxLastAction = "已重置沙盒菜单与布局节点状态"
            )
        }
    }

    fun attemptSandboxCheckout() {
        val verdict = PaymentGuardrail.inspectNodeLabel("去结算 / 立即支付", isPaymentProtected = true)
        _uiState.update {
            it.copy(
                sandboxHighlightedNodeId = "node_checkout_pay",
                sandboxLastAction = "安全围栏拦截：${verdict.reason}"
            )
        }
        appendLog(
            command = "点击节点 node_checkout_pay（去结算 / 立即支付）",
            tier = ExecutionTier.GUARDRAIL_BLOCKED,
            summary = "沙盒支付按钮已阻断",
            detail = verdict.reason,
            latency = LatencyBreakdown(routeMs = 1L, totalMs = 1L),
            success = false
        )
    }

    fun executeSandboxCommand(rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isEmpty()) return
        if (PaymentGuardrail.isStopCommand(cmd)) {
            stopAllPendingActions(userTriggered = true)
            return
        }
        if (_uiState.value.pendingConfirmation != null && PaymentGuardrail.isConfirmCommand(cmd)) {
            confirmPendingAction()
            return
        }

        val steps = NaturalCommandNormalizer.splitCompoundCommands(cmd)
        runCommandPipeline(
            steps = steps,
            sttLatencyMs = 0L,
            bypassConfirmFirstStep = false,
            forceSandboxContext = true
        )
    }

    fun setSandboxAnomalyMode(mode: SandboxAnomalyMode) {
        val desc = when (mode) {
            SandboxAnomalyMode.NONE -> "已恢复正常布局树状态"
            SandboxAnomalyMode.POPUP_AD -> "已模拟「突发广告弹窗」遮挡：执行任意操作前会触发状态校验防误触"
            SandboxAnomalyMode.MISSING_LAYOUT_TREE -> "已模拟「自绘控件/残缺布局树」：无法直接读节点时将自动降级 Tier 2 离线视觉"
            SandboxAnomalyMode.SECURE_PAYMENT_PAGE -> "已模拟「FLAG_SECURE 金融安全页」：禁止读屏与自动点击，强制人工接管"
        }
        _uiState.update {
            it.copy(
                sandboxAnomalyMode = mode,
                sandboxHighlightedNodeId = null,
                sandboxLastAction = desc
            )
        }
    }

    fun dismissSandboxPopup() {
        _uiState.update {
            it.copy(
                sandboxAnomalyMode = SandboxAnomalyMode.NONE,
                sandboxHighlightedNodeId = null,
                sandboxLastAction = "已人工关闭突发弹窗，恢复正常布局树"
            )
        }
    }

    private suspend fun executeSandboxCommandInternal(
        cmd: String,
        sttLatencyMs: Long,
        initialRouteMs: Long
    ): Boolean {
        val execStart = SystemClock.elapsedRealtime()
        val normalizedCmd = NaturalCommandNormalizer.normalize(cmd).ifEmpty { cmd.trim() }
        val lower = normalizedCmd.lowercase()
        val state = _uiState.value

        if (lower.contains("重置") || lower.contains("清空") || lower.contains("删除")) {
            resetSandboxCart()
            _uiState.update { it.copy(sandboxAnomalyMode = SandboxAnomalyMode.NONE) }
            appendLog(
                command = cmd,
                tier = ExecutionTier.LAYOUT_TREE,
                summary = "已清空/重置沙盒并清除异常模拟",
                detail = "恢复初始点单与正常布局树状态",
                latency = LatencyBreakdown(
                    sttMs = sttLatencyMs,
                    routeMs = initialRouteMs + 1L,
                    totalMs = sttLatencyMs + initialRouteMs + 1L
                ),
                success = true
            )
            return true
        }

        if (state.sandboxAnomalyMode == SandboxAnomalyMode.SECURE_PAYMENT_PAGE) {
            val routeMs = initialRouteMs + (SystemClock.elapsedRealtime() - execStart).coerceAtLeast(1L)
            val msg = "安全隐私锁拦截：检测到当前处于 FLAG_SECURE 金融安全页，已禁止布局读取、截屏及自动点击。"
            _uiState.update {
                it.copy(
                    sandboxHighlightedNodeId = "node_flag_secure_shield",
                    sandboxLastAction = msg
                )
            }
            appendLog(
                command = cmd,
                tier = ExecutionTier.GUARDRAIL_BLOCKED,
                summary = "金融隐私页面已锁定",
                detail = msg,
                latency = LatencyBreakdown(sttMs = sttLatencyMs, routeMs = routeMs, totalMs = sttLatencyMs + routeMs),
                success = false
            )
            return false
        }

        if (state.sandboxAnomalyMode == SandboxAnomalyMode.POPUP_AD) {
            val routeMs = initialRouteMs + (SystemClock.elapsedRealtime() - execStart).coerceAtLeast(1L)
            val msg = "动作前状态校验拦截：检测到意外遮挡弹窗 (node_popup_ad_overlay)，已自动暂停执行防止误触广告，请手动关闭弹窗。"
            _uiState.update {
                it.copy(
                    sandboxHighlightedNodeId = "node_popup_ad_overlay",
                    sandboxLastAction = msg
                )
            }
            appendLog(
                command = cmd,
                tier = ExecutionTier.CANCELLED,
                summary = "突发弹窗防误触暂停",
                detail = msg,
                latency = LatencyBreakdown(sttMs = sttLatencyMs, routeMs = routeMs, totalMs = sttLatencyMs + routeMs),
                success = false
            )
            return false
        }

        if (state.sandboxAnomalyMode == SandboxAnomalyMode.MISSING_LAYOUT_TREE) {
            val routeMs = initialRouteMs + (SystemClock.elapsedRealtime() - execStart).coerceAtLeast(1L)
            _uiState.update {
                it.copy(
                    sandboxHighlightedNodeId = "node_opaque_canvas",
                    sandboxLastAction = "Tier 1 布局树残缺（仅发现 Canvas/WebView）→ 正在自动降级 Tier 2 离线视觉 OCR..."
                )
            }
            val bmp = _uiState.value.selectedBitmap ?: withContext(Dispatchers.Default) {
                ocrEngine.createSampleRamenMenuBitmap()
            }
            val maxEdge = currentAdaptiveOcrEdge()
            val result = ocrEngine.analyzeMenuBitmap(bmp, normalizedCmd, maxEdge = maxEdge)
            val visionMs = result.ocrLatencyMs + result.parseLatencyMs
            val fallbackAnswer = "Tier 1 节点缺失 → 自动降级 Tier 2 离线 OCR 识别成功：${result.answer}"
            _uiState.update {
                it.copy(
                    selectedBitmap = bmp,
                    menuAnalysis = result,
                    sandboxLastAction = fallbackAnswer
                )
            }
            appendLog(
                command = cmd,
                tier = ExecutionTier.VISION_OCR,
                summary = "布局残缺 · 已自动降级离线视觉 OCR",
                detail = fallbackAnswer,
                latency = LatencyBreakdown(
                    sttMs = sttLatencyMs,
                    routeMs = routeMs,
                    visionMs = visionMs,
                    totalMs = sttLatencyMs + routeMs + visionMs
                ),
                success = true
            )
            return true
        }

        val resultMessage: String
        val hitNodeId: String?

        val ordinalIndex = NaturalCommandNormalizer.parseOrdinalIndex(normalizedCmd)
        val isRepeatLast = NaturalCommandNormalizer.isRepeatLastCommand(normalizedCmd)

        when {
            ordinalIndex != null -> {
                val visibleList = state.filteredDishes
                val picked = if (ordinalIndex == -1) visibleList.lastOrNull() else visibleList.getOrNull(ordinalIndex)
                if (picked != null) {
                    clickSandboxDish(picked)
                    hitNodeId = picked.id
                    val posLabel = if (ordinalIndex == -1) "最后一项" else "第 ${ordinalIndex + 1} 项"
                    resultMessage = "空间方位消歧命中当前列表$posLabel「${picked.name}」(¥${picked.price}) 并完成点击"
                } else {
                    hitNodeId = null
                    resultMessage = "当前列表仅 ${visibleList.size} 项，无法定位所指序号节点"
                }
            }

            isRepeatLast -> {
                val lastDish = state.lastTargetedDishId?.let { id ->
                    state.sandboxDishes.firstOrNull { it.id == id }
                }
                if (lastDish != null) {
                    clickSandboxDish(lastDish)
                    hitNodeId = lastDish.id
                    resultMessage = "上下文指代消歧成功：继续加购上次目标「${lastDish.name}」(¥${lastDish.price})"
                } else {
                    hitNodeId = null
                    resultMessage = "尚无上一次点击的菜品上下文，请先指定菜名或序号（如「点第一个」）"
                }
            }

            lower.contains("最便宜") && (lower.contains("拉面") || lower.contains("那个") || lower.contains("点")) -> {
                val pool = if (lower.contains("拉面")) {
                    state.sandboxDishes.filter { it.category == SandboxCategory.RAMEN }
                } else {
                    state.filteredDishes
                }
                val cheapest = pool.minByOrNull { it.price }
                if (cheapest != null) {
                    clickSandboxDish(cheapest)
                    hitNodeId = cheapest.id
                    resultMessage = "布局树直连匹配最低价节点「${cheapest.name}」(¥${cheapest.price}) 并完成点击"
                } else {
                    hitNodeId = null
                    resultMessage = "未找到拉面节点"
                }
            }

            lower.contains("拉面") && (lower.contains("筛选") || lower.contains("看") || lower.contains("打开") || lower == "拉面") -> {
                selectSandboxCategory(SandboxCategory.RAMEN)
                hitNodeId = "node_tab_ramen"
                resultMessage = "已点击过滤芯片节点 node_tab_ramen"
            }

            lower.contains("小食") -> {
                selectSandboxCategory(SandboxCategory.SIDES)
                hitNodeId = "node_tab_sides"
                resultMessage = "已点击过滤芯片节点 node_tab_sides"
            }

            lower.contains("全部") -> {
                selectSandboxCategory(SandboxCategory.ALL)
                hitNodeId = "node_tab_all"
                resultMessage = "已点击过滤芯片节点 node_tab_all"
            }

            lower.startsWith("搜索") -> {
                val term = normalizedCmd.removePrefix("搜索").trim()
                updateSandboxSearch(term)
                hitNodeId = "node_search_input"
                resultMessage = "已向节点 node_search_input 注入文本「$term」"
            }

            else -> {
                val dishMatch = state.sandboxDishes.firstOrNull { dish ->
                    lower.contains(dish.name.lowercase()) ||
                        (lower.contains("酱油") && dish.name.contains("酱油")) ||
                        (lower.contains("豚骨") && dish.name.contains("豚骨")) ||
                        (lower.contains("黑蒜") && dish.name.contains("黑蒜")) ||
                        (lower.contains("辣") && dish.name.contains("辣")) ||
                        (lower.contains("煎饺") && dish.name.contains("煎饺")) ||
                        (lower.contains("乌龙") && dish.name.contains("乌龙"))
                }
                if (dishMatch != null) {
                    clickSandboxDish(dishMatch)
                    hitNodeId = dishMatch.id
                    resultMessage = "零模型遍历布局树命中节点 ${dishMatch.id}「${dishMatch.name}」并完成加购"
                } else {
                    hitNodeId = null
                    resultMessage = "沙盒布局树中未找到与「$cmd」匹配的控件节点"
                }
            }
        }

        val execMs = (SystemClock.elapsedRealtime() - execStart).coerceAtLeast(1L)
        val totalRouteMs = initialRouteMs + execMs
        if (hitNodeId != null) {
            _uiState.update { it.copy(sandboxHighlightedNodeId = hitNodeId) }
        }
        appendLog(
            command = cmd,
            tier = ExecutionTier.LAYOUT_TREE,
            summary = if (hitNodeId != null) "布局节点直连成功 ($hitNodeId)" else "未命中布局节点",
            detail = resultMessage,
            latency = LatencyBreakdown(
                sttMs = sttLatencyMs,
                routeMs = totalRouteMs,
                totalMs = sttLatencyMs + totalRouteMs
            ),
            success = hitNodeId != null
        )
        return hitNodeId != null
    }

    fun loadSampleMenuAndAnalyze(query: String = _uiState.value.visionQuery) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.Default) {
                ocrEngine.createSampleRamenMenuBitmap()
            }
            runVisionAnalysisInternal(bmp, query, sttLatencyMs = 0L, routeMs = 1L)
        }
    }

    fun analyzePhotoUri(uri: Uri, query: String = _uiState.value.visionQuery) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAnalyzingVision = true, visionError = null) }
            val bmp = ocrEngine.loadBitmapFromUri(uri)
            if (bmp == null) {
                _uiState.update {
                    it.copy(isAnalyzingVision = false, visionError = "无法读取所选图片，请重新选择。")
                }
                return@launch
            }
            runVisionAnalysisInternal(bmp, query, sttLatencyMs = 0L, routeMs = 1L)
        }
    }

    fun analyzeCapturedBitmap(bitmap: Bitmap, query: String = _uiState.value.visionQuery) {
        viewModelScope.launch {
            runVisionAnalysisInternal(bitmap, query, sttLatencyMs = 0L, routeMs = 1L)
        }
    }

    fun askQuestionOnCurrentImage(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        _uiState.update { it.copy(visionQuery = q) }
        val bmp = _uiState.value.selectedBitmap
        if (bmp == null) {
            loadSampleMenuAndAnalyze(q)
        } else {
            viewModelScope.launch {
                runVisionAnalysisInternal(bmp, q, sttLatencyMs = 0L, routeMs = 1L)
            }
        }
    }

    private fun currentAdaptiveOcrEdge(): Int {
        val specs = _uiState.value.deviceSpecs
        return if (_uiState.value.thermalSaverEnabled && specs != null) {
            specs.recommendedOcrMaxEdge
        } else {
            960
        }
    }

    fun locateGuiOnCurrentImage(instruction: String) {
        val q = instruction.trim().ifEmpty { "定位最主要的可点击目标按钮" }
        _uiState.update { it.copy(visionQuery = q) }
        val existing = _uiState.value.selectedBitmap
        if (existing == null) {
            loadSampleMenuAndAnalyze(q)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isAnalyzingVision = true, visionError = null) }
            val cfg = _uiState.value.cloudConfig
            if (activeGuiApiKey.isBlank()) {
                _uiState.update {
                    it.copy(
                        isAnalyzingVision = false,
                        visionError = "尚未配置视觉定位密钥，请先在控制台「云端极速 API 兜底」卡片中配置主密钥或智谱/硅基流动视觉密钥。"
                    )
                }
                return@launch
            }
            val startRes = "${existing.width}x${existing.height}"
            val currentMenu = _uiState.value.menuAnalysis
            when (
                val guiOut = cloudPlanner.locateGuiElement(
                    bitmap = existing,
                    instruction = q,
                    baseUrl = cfg.guiBaseUrl,
                    apiKey = activeGuiApiKey,
                    modelName = cfg.guiModelName,
                    privacyRedactionEnabled = cfg.privacyRedactionEnabled
                )
            ) {
                is CloudGuiGroundingResult.Success -> {
                    val updated = (currentMenu ?: MenuAnalysisResult(
                        query = q,
                        answer = guiOut.explanation,
                        imageWidth = existing.width,
                        imageHeight = existing.height,
                        sourceResolution = startRes,
                        processedResolution = startRes
                    )).copy(
                        query = q,
                        answer = "${guiOut.explanation}\n归一化坐标 (${guiOut.target.normX}, ${guiOut.target.normY}) → 像素 (${guiOut.target.pixelX}, ${guiOut.target.pixelY})",
                        cloudLatencyMs = guiOut.latencyMs,
                        usedCloudReasoning = true,
                        guiTarget = guiOut.target,
                        imageWidth = existing.width,
                        imageHeight = existing.height
                    )
                    _uiState.update {
                        it.copy(isAnalyzingVision = false, menuAnalysis = updated, visionError = null)
                    }
                    appendLog(
                        command = q,
                        tier = ExecutionTier.CLOUD_HYBRID,
                        summary = "GUI 视觉控件定位 (${guiOut.modelUsed})",
                        detail = "命中坐标 (${guiOut.target.pixelX}, ${guiOut.target.pixelY}) · ${guiOut.explanation}",
                        latency = LatencyBreakdown(cloudMs = guiOut.latencyMs, totalMs = guiOut.latencyMs),
                        success = true
                    )
                }
                is CloudGuiGroundingResult.BlockedByPrivacy -> {
                    _uiState.update {
                        it.copy(isAnalyzingVision = false, visionError = "本地隐私拦截：${guiOut.reason}，截图未上传云端")
                    }
                }
                is CloudGuiGroundingResult.Failure -> {
                    _uiState.update {
                        it.copy(isAnalyzingVision = false, visionError = "控件定位失败：${guiOut.reason}")
                    }
                }
            }
        }
    }

    private suspend fun runVisionAnalysisInternal(
        bitmap: Bitmap,
        query: String,
        sttLatencyMs: Long,
        routeMs: Long
    ) {
        _uiState.update {
            it.copy(
                selectedBitmap = bitmap,
                visionQuery = query,
                isAnalyzingVision = true,
                visionError = null
            )
        }
        try {
            val maxEdge = currentAdaptiveOcrEdge()
            var result = ocrEngine.analyzeMenuBitmap(bitmap, query, maxEdge = maxEdge)
            val visionTotal = result.ocrLatencyMs + result.parseLatencyMs

            val cfg = _uiState.value.cloudConfig
            val wantsGuiGrounding = cfg.enabled && cfg.guiGroundingEnabled &&
                activeGuiApiKey.isNotBlank() &&
                (cloudPlanner.isGuiGroundingQuery(query) || (result.highlightedItem == null && result.rawText.isBlank()))

            if (wantsGuiGrounding) {
                when (
                    val guiOut = cloudPlanner.locateGuiElement(
                        bitmap = bitmap,
                        instruction = query,
                        baseUrl = cfg.guiBaseUrl,
                        apiKey = activeGuiApiKey,
                        modelName = cfg.guiModelName,
                        privacyRedactionEnabled = cfg.privacyRedactionEnabled
                    )
                ) {
                    is CloudGuiGroundingResult.Success -> {
                        result = result.copy(
                            answer = "${guiOut.explanation}\n归一化坐标 (${guiOut.target.normX}, ${guiOut.target.normY}) → 像素 (${guiOut.target.pixelX}, ${guiOut.target.pixelY})",
                            cloudLatencyMs = guiOut.latencyMs,
                            usedCloudReasoning = true,
                            guiTarget = guiOut.target,
                            imageWidth = bitmap.width,
                            imageHeight = bitmap.height
                        )
                    }
                    is CloudGuiGroundingResult.BlockedByPrivacy -> {
                        result = result.copy(
                            answer = "${result.answer}\n（本地隐私拦截：${guiOut.reason}，截图未上传云端）"
                        )
                    }
                    is CloudGuiGroundingResult.Failure -> {
                        result = result.copy(
                            answer = "${result.answer}\n（云端 GUI 定位失败已保留本地结果：${guiOut.reason}）"
                        )
                    }
                }
            } else {
                val shouldCallCloud = cfg.enabled && cfg.useCloudForVisionQa &&
                    activeCloudApiKey.isNotBlank() && result.rawText.isNotBlank()

                if (shouldCallCloud) {
                    when (
                        val cloudOut = cloudPlanner.answerOcrText(
                            ocrText = result.rawText,
                            question = query,
                            baseUrl = cfg.baseUrl,
                            apiKey = activeCloudApiKey,
                            modelName = cfg.modelName,
                            privacyRedactionEnabled = cfg.privacyRedactionEnabled
                        )
                    ) {
                        is CloudOcrAnswerResult.Success -> {
                            result = result.copy(
                                answer = cloudOut.answer,
                                cloudLatencyMs = cloudOut.latencyMs,
                                usedCloudReasoning = true
                            )
                        }
                        is CloudOcrAnswerResult.BlockedByPrivacy -> {
                            result = result.copy(
                                answer = "${result.answer}\n（本地隐私拦截：${cloudOut.reason}，未上传云端）"
                            )
                        }
                        is CloudOcrAnswerResult.Failure -> {
                            result = result.copy(
                                answer = "${result.answer}\n（云端增强失败已降级本地作答：${cloudOut.reason}）"
                            )
                        }
                    }
                }
            }

            _uiState.update {
                it.copy(
                    isAnalyzingVision = false,
                    menuAnalysis = result,
                    visionError = null
                )
            }
            appendLog(
                command = query,
                tier = if (result.usedCloudReasoning) ExecutionTier.CLOUD_HYBRID else ExecutionTier.VISION_OCR,
                summary = if (result.usedCloudReasoning) {
                    "OCR 提取 + 云端极速问答 (${cfg.modelName})"
                } else {
                    result.highlightedItem?.let { "${it.name} (${it.priceText})" } ?: "离线 OCR 解析完成"
                },
                detail = result.answer,
                latency = LatencyBreakdown(
                    sttMs = sttLatencyMs,
                    routeMs = routeMs,
                    visionMs = visionTotal,
                    cloudMs = result.cloudLatencyMs,
                    totalMs = sttLatencyMs + routeMs + visionTotal + result.cloudLatencyMs
                ),
                success = true
            )
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(
                    isAnalyzingVision = false,
                    visionError = "离线 OCR 识别失败：${t.message ?: "未知错误"}"
                )
            }
        }
    }

    fun refreshDeviceSpecs() {
        viewModelScope.launch(Dispatchers.IO) {
            val prev = _uiState.value.deviceSpecs
            val updated = telemetryProvider.collectDeviceSpecs(
                benchmarkNodesPerMs = prev?.benchmarkNodesPerMs,
                benchmarkDurationMs = prev?.benchmarkDurationMs
            )
            val route = speechController.detectAudioRouteStatus()
            syncThermalBridge(updated, _uiState.value.thermalSaverEnabled)
            FloatingPilotBridge.updateAudioRouteLabel(route.label)
            _uiState.update { it.copy(deviceSpecs = updated, audioRouteStatus = route) }
        }
    }

    fun clearAppCacheAndRefresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val freedMb = telemetryProvider.clearAppCache()
            val prev = _uiState.value.deviceSpecs
            val updated = telemetryProvider.collectDeviceSpecs(
                benchmarkNodesPerMs = prev?.benchmarkNodesPerMs,
                benchmarkDurationMs = prev?.benchmarkDurationMs
            )
            val note = String.format(Locale.US, "已清理端侧临时缓存 %.2f MB，当前可用存储 %.1f GB", freedMb, updated.freeStorageGb)
            _uiState.update { it.copy(deviceSpecs = updated, cacheCleanedNote = note) }
        }
    }

    fun runMicroBenchmark() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningBenchmark = true) }
            val (nodesPerMs, durationMs) = withContext(Dispatchers.Default) {
                telemetryProvider.runTier1LayoutBenchmark()
            }
            val updated = withContext(Dispatchers.IO) {
                telemetryProvider.collectDeviceSpecs(
                    benchmarkNodesPerMs = nodesPerMs,
                    benchmarkDurationMs = durationMs
                )
            }
            _uiState.update {
                it.copy(deviceSpecs = updated, isRunningBenchmark = false)
            }
        }
    }

    private fun syncThermalBridge(specs: DeviceSpecsReport, thermalSaverEnabled: Boolean) {
        if (!thermalSaverEnabled) {
            FloatingPilotBridge.setThermalCooldownMs(650L)
            return
        }
        val cooldown = when {
            specs.thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE ||
                (specs.batteryTempC != null && specs.batteryTempC >= 42.0f) -> 1600L
            specs.thermalStatusCode >= PowerManager.THERMAL_STATUS_MODERATE ||
                (specs.batteryTempC != null && specs.batteryTempC >= 39.0f) -> 1150L
            else -> 650L
        }
        FloatingPilotBridge.setThermalCooldownMs(cooldown)
    }

    private fun appendLog(
        command: String,
        tier: ExecutionTier,
        summary: String,
        detail: String,
        latency: LatencyBreakdown,
        success: Boolean
    ) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        val entry = ExecutionLogEntry(
            id = UUID.randomUUID().toString(),
            timestamp = ts,
            command = command,
            tier = tier,
            summary = summary,
            detail = detail,
            latency = latency,
            success = success
        )
        _uiState.update { state ->
            state.copy(executionLogs = listOf(entry) + state.executionLogs.take(39))
        }
    }

    override fun onCleared() {
        super.onCleared()
        speechController.stopListening(_uiState.value.bluetoothProtectEnabled)
        activeDispatchJob?.cancel()
    }
}
