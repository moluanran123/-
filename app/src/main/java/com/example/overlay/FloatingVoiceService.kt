package com.example.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.accessibility.AccessibilityExecutor
import com.example.engine.AntiInterferenceFilter
import com.example.engine.CloudLlmPlanner
import com.example.engine.FastIntentRouter
import com.example.engine.NaturalCommandNormalizer
import com.example.engine.OnDeviceSpeechController
import com.example.engine.PaymentGuardrail
import com.example.engine.RoutedAction
import com.example.engine.SpeechRecognitionState
import com.example.model.ExecutionLogEntry
import com.example.model.ExecutionTier
import com.example.model.InstalledAppEntry
import com.example.model.LatencyBreakdown
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

class FloatingVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.example.overlay.START"
        const val ACTION_STOP = "com.example.overlay.STOP"
        const val ACTION_TOGGLE_LISTEN = "com.example.overlay.TOGGLE_LISTEN"
        private const val CHANNEL_ID = "localpilot_floating_voice"
        private const val NOTIFICATION_ID = 1007
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var speechController: OnDeviceSpeechController
    private lateinit var intentRouter: FastIntentRouter
    private val cloudPlanner = CloudLlmPlanner()

    private var installedApps: List<InstalledAppEntry> = emptyList()
    private var overlayRoot: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var expandedPanel: LinearLayout? = null
    private var collapsedPill: LinearLayout? = null
    private var statusBadgeView: TextView? = null
    private var transcriptView: TextView? = null
    private var micButton: TextView? = null
    private var confirmActionButton: TextView? = null
    private var pillMicButton: TextView? = null
    private var continuousSwitchBtn: TextView? = null
    private var bufferProgressBar: ProgressBar? = null

    private var isExpanded = true
    private var isUserActiveListening = false
    private var pendingDispatchJob: Job? = null
    private var rearmJob: Job? = null

    private var pendingConfirmCommand: String? = null
    private var pendingConfirmSttMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        speechController = OnDeviceSpeechController(applicationContext)
        intentRouter = FastIntentRouter(applicationContext)

        serviceScope.launch(Dispatchers.IO) {
            installedApps = intentRouter.queryLaunchableApps()
        }
        refreshAudioRouteStatus()
        observeSpeechState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverythingAndExit()
            return START_NOT_STICKY
        }

        val hasAudioPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPermission || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (overlayRoot == null) {
            attachOverlayWindow()
        }
        FloatingPilotBridge.setOverlayRunning(true)

        if (intent?.action == ACTION_TOGGLE_LISTEN) {
            toggleListening()
        } else if (!isUserActiveListening) {
            startChineseListening()
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isUserActiveListening = false
        pendingDispatchJob?.cancel()
        rearmJob?.cancel()
        speechController.stopListening(FloatingPilotBridge.bluetoothMediaProtect.value)
        detachOverlayWindow()
        FloatingPilotBridge.setOverlayRunning(false)
        serviceScope.cancel()
    }

    private fun stopEverythingAndExit() {
        isUserActiveListening = false
        pendingDispatchJob?.cancel()
        rearmJob?.cancel()
        speechController.stopListening(FloatingPilotBridge.bluetoothMediaProtect.value)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refreshAudioRouteStatus(): Boolean {
        val route = speechController.detectAudioRouteStatus()
        FloatingPilotBridge.updateAudioRouteLabel(route.label)
        return route.isBluetoothA2dpActive
    }

    private fun computeRearmDelayMs(): Long {
        val isBtA2dp = refreshAudioRouteStatus()
        val base = FloatingPilotBridge.thermalCooldownMs.value
        return if (isBtA2dp && FloatingPilotBridge.bluetoothMediaProtect.value) {
            maxOf(base, 1100L)
        } else {
            base
        }
    }

    private fun observeSpeechState() {
        serviceScope.launch {
            speechController.state.collect { state ->
                when (state) {
                    is SpeechRecognitionState.Idle -> {
                        updateMicVisual(active = false)
                    }
                    is SpeechRecognitionState.Listening -> {
                        updateMicVisual(active = true)
                        if (pendingConfirmCommand == null) {
                            updateTranscript(state.engineLabel)
                        }
                    }
                    is SpeechRecognitionState.Partial -> {
                        updateMicVisual(active = true)
                        updateTranscript("实时转写：${state.text}")
                    }
                    is SpeechRecognitionState.Error -> {
                        updateMicVisual(active = false)
                        if (pendingConfirmCommand == null) {
                            updateTranscript(state.message)
                        }
                    }
                }
            }
        }
    }

    private fun toggleListening() {
        val current = speechController.state.value
        if (current is SpeechRecognitionState.Listening || current is SpeechRecognitionState.Partial) {
            abortCurrentAndPause("已手动停止聆听")
        } else {
            startChineseListening()
        }
    }

    private fun startChineseListening() {
        rearmJob?.cancel()
        isUserActiveListening = true
        refreshAudioRouteStatus()
        speechController.clearError()
        speechController.startListening(
            duckMediaAudio = FloatingPilotBridge.audioDuckingEnabled.value,
            protectBluetoothMediaQuality = FloatingPilotBridge.bluetoothMediaProtect.value,
            onCycleEnded = { success, errorCode ->
                if (!isUserActiveListening) return@startListening
                val shouldContinue = FloatingPilotBridge.continuousMode.value &&
                    (success || errorCode == SpeechRecognizer.ERROR_NO_MATCH || errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                if (shouldContinue && pendingDispatchJob?.isActive != true) {
                    val waitMs = computeRearmDelayMs()
                    rearmJob = serviceScope.launch {
                        delay(waitMs)
                        if (isUserActiveListening && pendingDispatchJob?.isActive != true) {
                            startChineseListening()
                        }
                    }
                } else if (!success && errorCode != SpeechRecognizer.ERROR_NO_MATCH && errorCode != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    isUserActiveListening = false
                }
            },
            onResult = { recognizedText, sttMs ->
                handleRecognizedChineseCommand(recognizedText, sttMs)
            }
        )
    }

    private fun abortCurrentAndPause(reason: String) {
        isUserActiveListening = false
        rearmJob?.cancel()
        pendingDispatchJob?.cancel()
        pendingDispatchJob = null
        clearPendingConfirmation()
        speechController.stopListening(FloatingPilotBridge.bluetoothMediaProtect.value)
        bufferProgressBar?.visibility = View.GONE
        updateStatusBadge("已中止", Color.parseColor("#FF5252"))
        updateTranscript(reason)
        FloatingPilotBridge.emitLog(
            ExecutionLogEntry(
                id = UUID.randomUUID().toString(),
                timestamp = nowTimestamp(),
                command = "悬浮窗「停止」",
                tier = ExecutionTier.CANCELLED,
                summary = "已在发送前紧急取消",
                detail = reason,
                latency = LatencyBreakdown(routeMs = 1L, totalMs = 1L),
                success = false
            )
        )
    }

    private fun showPendingConfirmation(command: String, reason: String, sttMs: Long) {
        pendingConfirmCommand = command
        pendingConfirmSttMs = sttMs
        confirmActionButton?.visibility = View.VISIBLE
        updateStatusBadge("高危待确认", Color.parseColor("#FFB74D"))
        updateTranscript("高危操作「$command」：$reason 请点「✓ 确认」或说出「确认/停止」")
    }

    private fun clearPendingConfirmation() {
        pendingConfirmCommand = null
        pendingConfirmSttMs = 0L
        confirmActionButton?.visibility = View.GONE
    }

    private fun handleRecognizedChineseCommand(rawText: String, sttMs: Long) {
        val filterResult = AntiInterferenceFilter.filterTranscript(
            rawText = rawText,
            requireWakeWord = false,
            shortVideoFilterEnabled = FloatingPilotBridge.shortVideoFilter.value
        )

        val cmd = when (filterResult) {
            is AntiInterferenceFilter.FilterResult.RejectedAsBackgroundAudio -> {
                updateStatusBadge("已抗噪过滤", Color.parseColor("#9CB0C9"))
                updateTranscript(filterResult.reason)
                return
            }
            is AntiInterferenceFilter.FilterResult.Accepted -> filterResult.cleanedCommand
        }

        if (cmd.isEmpty()) return

        if (PaymentGuardrail.isStopCommand(cmd)) {
            abortCurrentAndPause("语音命中「$cmd」：已在发送前取消操作并暂停监听")
            return
        }

        // Check if awaiting confirmation for a high-risk irreversible action
        val waitingConfirm = pendingConfirmCommand
        if (waitingConfirm != null && PaymentGuardrail.isConfirmCommand(cmd)) {
            val savedStt = pendingConfirmSttMs
            clearPendingConfirmation()
            dispatchConfirmedSingleCommand(waitingConfirm, savedStt, skipRiskGate = true)
            return
        }

        val steps = NaturalCommandNormalizer.splitCompoundCommands(cmd)
        if (steps.size > 1) {
            updateStatusBadge("多步转主控", Color.parseColor("#FFB74D"))
            updateTranscript("检测到 ${steps.size} 步复合指令，交由主控状态机分步护航执行")
            val openMain = Intent(this@FloatingVoiceService, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(openMain)
            FloatingPilotBridge.emitInAppCommand(cmd, sttMs)
            return
        }

        dispatchConfirmedSingleCommand(cmd, sttMs, skipRiskGate = false)
    }

    private fun dispatchConfirmedSingleCommand(cmd: String, sttMs: Long, skipRiskGate: Boolean) {
        val routeStart = SystemClock.elapsedRealtime()
        val riskVerdict = PaymentGuardrail.inspectActionRisk(cmd)
        if (riskVerdict.riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
            val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)
            clearPendingConfirmation()
            updateStatusBadge("安全拦截", Color.parseColor("#FF5252"))
            updateTranscript("拦截支付指令「$cmd」：${riskVerdict.reason}")
            FloatingPilotBridge.emitLog(
                ExecutionLogEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = nowTimestamp(),
                    command = cmd,
                    tier = ExecutionTier.GUARDRAIL_BLOCKED,
                    summary = "悬浮窗拦截敏感支付操作",
                    detail = riskVerdict.reason,
                    latency = LatencyBreakdown(sttMs = sttMs, routeMs = routeMs, totalMs = sttMs + routeMs),
                    success = false
                )
            )
            return
        }

        if (!skipRiskGate && riskVerdict.riskLevel == PaymentGuardrail.RiskLevel.CONFIRM_REQUIRED) {
            val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)
            showPendingConfirmation(cmd, riskVerdict.reason, sttMs)
            FloatingPilotBridge.emitLog(
                ExecutionLogEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = nowTimestamp(),
                    command = cmd,
                    tier = ExecutionTier.CONFIRM_REQUIRED,
                    summary = "高危不可逆操作等待确认",
                    detail = riskVerdict.reason,
                    latency = LatencyBreakdown(sttMs = sttMs, routeMs = routeMs, totalMs = sttMs + routeMs),
                    success = false
                )
            )
            return
        }

        val action = intentRouter.route(cmd, installedApps)
        val routeMs = (SystemClock.elapsedRealtime() - routeStart).coerceAtLeast(1L)

        pendingDispatchJob?.cancel()
        pendingDispatchJob = serviceScope.launch {
            try {
                bufferProgressBar?.visibility = View.GONE
                updateStatusBadge("执行中", Color.parseColor("#00E5FF"))
                updateTranscript("识别完成，正在执行：「$cmd」")

                when (action) {
                    is RoutedAction.LaunchAndroidIntent -> {
                        val launched = try {
                            action.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(action.intent)
                            true
                        } catch (_: Throwable) {
                            false
                        }
                        updateStatusBadge(
                            if (launched) "已直达" else "未找到",
                            if (launched) Color.parseColor("#00E5FF") else Color.parseColor("#FF5252")
                        )
                        updateTranscript(if (launched) "已执行：${action.targetLabel}" else "设备上未找到对应应用")
                        FloatingPilotBridge.emitLog(
                            ExecutionLogEntry(
                                id = UUID.randomUUID().toString(),
                                timestamp = nowTimestamp(),
                                command = cmd,
                                tier = ExecutionTier.FAST_INTENT,
                                summary = if (launched) "悬浮窗打开 ${action.targetLabel}" else "无法打开 ${action.targetLabel}",
                                detail = action.description,
                                latency = LatencyBreakdown(sttMs = sttMs, routeMs = routeMs, totalMs = sttMs + routeMs),
                                success = launched
                            )
                        )
                    }

                    is RoutedAction.ExecuteSandboxCommand, is RoutedAction.RouteToVisionQa -> {
                        updateStatusBadge("未匹配", Color.parseColor("#9CB0C9"))
                        updateTranscript("未匹配跨应用操作：$cmd（可说「打开抖音」「打开瑞幸小程序」「点赞」「打开评论」）")
                    }

                    is RoutedAction.ShortVideoControl -> {
                        if (action.gestureType == RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP) {
                            updateStatusBadge("视觉识图中", Color.parseColor("#00E5FF"))
                            updateTranscript("正在截屏并调用视觉模型定位「$cmd」...")
                        } else if (action.gestureType == RoutedAction.AccessibilityGestureType.OPEN_HOME_SHORTCUT) {
                            updateStatusBadge("回首页找图标", Color.parseColor("#00E5FF"))
                            updateTranscript("正在自动返回首页并跨页查找「${action.targetText}」...")
                        }
                        val outcome = AccessibilityExecutor.execute(
                            action = action,
                            cloudPlanner = cloudPlanner,
                            beforeScreenshot = {
                                overlayRoot?.visibility = View.INVISIBLE
                                delay(95L)
                            },
                            afterScreenshot = {
                                overlayRoot?.visibility = View.VISIBLE
                            },
                            onShowReticle = { px, py, label, fromCache ->
                                showTargetReticleFlash(px, py, label, fromCache)
                            }
                        )
                        val badgeLabel = when {
                            outcome.serviceUnavailable -> "需开无障碍"
                            outcome.usedCacheHit && outcome.success -> "记忆直点"
                            outcome.usedVisionGrounding && outcome.learnedNewCoord -> "视觉已学习"
                            outcome.usedVisionGrounding && outcome.success -> "视觉已点击"
                            outcome.usedVisionGrounding -> "识图未点击"
                            outcome.success -> "手势已执行"
                            else -> "未找到控件"
                        }
                        val badgeColor = when {
                            outcome.success -> Color.parseColor("#2EE6A6")
                            outcome.serviceUnavailable -> Color.parseColor("#FFB74D")
                            else -> Color.parseColor("#FF5252")
                        }
                        updateStatusBadge(badgeLabel, badgeColor)
                        updateTranscript(outcome.detail)
                        val logTier = when {
                            outcome.usedCacheHit -> ExecutionTier.FAST_INTENT
                            outcome.usedVisionGrounding -> ExecutionTier.CLOUD_HYBRID
                            else -> ExecutionTier.FAST_INTENT
                        }
                        val logSummary = when {
                            outcome.serviceUnavailable -> "无障碍未就绪：${action.actionLabel}"
                            outcome.usedCacheHit && outcome.success -> "本地记忆直点 (0 Token)：${action.actionLabel}"
                            outcome.usedVisionGrounding && outcome.learnedNewCoord -> "视觉定位已记忆 (${outcome.modelUsed})"
                            outcome.usedVisionGrounding && outcome.success -> "视觉定位点击 (${outcome.modelUsed})"
                            outcome.usedVisionGrounding -> "视觉定位未执行：${action.actionLabel}"
                            outcome.success -> "无障碍执行：${action.actionLabel}"
                            else -> "无障碍未命中：${action.actionLabel}"
                        }
                        FloatingPilotBridge.emitLog(
                            ExecutionLogEntry(
                                id = UUID.randomUUID().toString(),
                                timestamp = nowTimestamp(),
                                command = cmd,
                                tier = logTier,
                                summary = logSummary,
                                detail = outcome.detail,
                                latency = LatencyBreakdown(
                                    sttMs = sttMs,
                                    routeMs = routeMs,
                                    cloudMs = outcome.cloudMs,
                                    totalMs = sttMs + routeMs + outcome.cloudMs
                                ),
                                success = outcome.success
                            )
                        )
                    }

                    is RoutedAction.UnmatchedLocal -> {
                        updateStatusBadge("未匹配", Color.parseColor("#9CB0C9"))
                        updateTranscript("未匹配规则：$cmd（可说「打开设置」「打开相机」等）")
                        FloatingPilotBridge.emitLog(
                            ExecutionLogEntry(
                                id = UUID.randomUUID().toString(),
                                timestamp = nowTimestamp(),
                                command = cmd,
                                tier = ExecutionTier.FAST_INTENT,
                                summary = "悬浮窗未匹配到直达规则",
                                detail = action.suggestion,
                                latency = LatencyBreakdown(sttMs = sttMs, routeMs = routeMs, totalMs = sttMs + routeMs),
                                success = false
                            )
                        )
                    }
                }

                if (isUserActiveListening && FloatingPilotBridge.continuousMode.value) {
                    delay(computeRearmDelayMs())
                    if (isUserActiveListening) startChineseListening()
                }
            } catch (_: CancellationException) {
                bufferProgressBar?.visibility = View.GONE
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayWindow() {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EA0B0F14"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#00E5FF"))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // --- Collapsed Pill ---
        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        val pillMic = TextView(this).apply {
            text = "🎙 语音"
            setTextColor(Color.parseColor("#002026"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#00E5FF", dp(12))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { toggleListening() }
        }
        pillMicButton = pillMic

        val pillStop = TextView(this).apply {
            text = "⏹ 停止"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#FF5252", dp(12))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { abortCurrentAndPause("悬浮窗已停止操作") }
        }

        val pillExpand = TextView(this).apply {
            text = "展开"
            setTextColor(Color.parseColor("#E9F0F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), dp(6), dp(6), dp(6))
            setOnClickListener { setOverlayExpanded(true) }
        }

        pillRow.addView(pillMic)
        pillRow.addView(spacerView(dp(6)))
        pillRow.addView(pillStop)
        pillRow.addView(spacerView(dp(4)))
        pillRow.addView(pillExpand)
        collapsedPill = pillRow

        // --- Expanded Card ---
        val expanded = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(284), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleText = TextView(this).apply {
            text = "LocalPilot · 实时中文"
            setTextColor(Color.parseColor("#E9F0F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val badge = TextView(this).apply {
            text = "待命中"
            setTextColor(Color.parseColor("#00E5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            background = roundedBg("#182230", dp(8))
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        statusBadgeView = badge

        val collapseBtn = TextView(this).apply {
            text = "收起"
            setTextColor(Color.parseColor("#9CB0C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), dp(4), dp(6), dp(4))
            setOnClickListener { setOverlayExpanded(false) }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#9CB0C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(6), dp(4), dp(2), dp(4))
            setOnClickListener { stopEverythingAndExit() }
        }

        topBar.addView(titleText)
        topBar.addView(badge)
        topBar.addView(collapseBtn)
        topBar.addView(closeBtn)

        val transcript = TextView(this).apply {
            text = "点击麦克风开始中文语音控制"
            setTextColor(Color.parseColor("#E9F0F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            background = roundedBg("#182230", dp(10))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
        }
        transcriptView = transcript

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(4)
            )
            lp.topMargin = dp(6)
            layoutParams = lp
        }
        bufferProgressBar = progress

        val confirmBtn = TextView(this).apply {
            text = "✓ 确认执行此高危指令"
            gravity = Gravity.CENTER
            visibility = View.GONE
            setTextColor(Color.parseColor("#002026"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#2EE6A6", dp(10))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
            setOnClickListener {
                val cmd = pendingConfirmCommand ?: return@setOnClickListener
                val stt = pendingConfirmSttMs
                clearPendingConfirmation()
                dispatchConfirmedSingleCommand(cmd, stt, skipRiskGate = true)
            }
        }
        confirmActionButton = confirmBtn

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(8)
            layoutParams = lp
        }

        val micBtn = TextView(this).apply {
            text = "🎙 开始说话"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#002026"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#00E5FF", dp(10))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
            setOnClickListener { toggleListening() }
        }
        micButton = micBtn

        val stopBtn = TextView(this).apply {
            text = "⏹ 停止"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg("#FF5252", dp(10))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(8)
            layoutParams = lp
            setOnClickListener { abortCurrentAndPause("已在执行前点击「停止」取消") }
        }

        actionRow.addView(micBtn)
        actionRow.addView(stopBtn)

        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(6)
            layoutParams = lp
        }

        val contBtn = TextView(this).apply {
            text = if (FloatingPilotBridge.continuousMode.value) "连续聆听：开" else "连续聆听：关"
            setTextColor(Color.parseColor("#2EE6A6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(4), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val next = !FloatingPilotBridge.continuousMode.value
                FloatingPilotBridge.setContinuousMode(next)
                text = if (next) "连续聆听：开" else "连续聆听：关"
                setTextColor(Color.parseColor(if (next) "#2EE6A6" else "#9CB0C9"))
            }
        }
        continuousSwitchBtn = contBtn

        val homeBtn = TextView(this).apply {
            text = "打开主面板 ↗"
            setTextColor(Color.parseColor("#9CB0C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(6), dp(4), dp(2), dp(4))
            setOnClickListener {
                val openMain = Intent(this@FloatingVoiceService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(openMain)
            }
        }

        footerRow.addView(contBtn)
        footerRow.addView(homeBtn)

        expanded.addView(topBar)
        expanded.addView(transcript)
        expanded.addView(progress)
        expanded.addView(confirmBtn)
        expanded.addView(actionRow)
        expanded.addView(footerRow)
        expandedPanel = expanded

        root.addView(pillRow)
        root.addView(expanded)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(140)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        isDragging = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(root, params)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP -> isDragging
                else -> false
            }
        }

        overlayRoot = root
        layoutParams = params
        windowManager.addView(root, params)
    }

    private fun setOverlayExpanded(expand: Boolean) {
        isExpanded = expand
        expandedPanel?.visibility = if (expand) View.VISIBLE else View.GONE
        collapsedPill?.visibility = if (expand) View.GONE else View.VISIBLE
        val root = overlayRoot
        val params = layoutParams
        if (root != null && params != null) {
            windowManager.updateViewLayout(root, params)
        }
    }

    private fun detachOverlayWindow() {
        val root = overlayRoot ?: return
        try {
            windowManager.removeView(root)
        } catch (_: Throwable) {
        }
        overlayRoot = null
    }

    private suspend fun showTargetReticleFlash(
        px: Float,
        py: Float,
        label: String,
        fromCache: Boolean
    ) {
        if (!Settings.canDrawOverlays(this)) return
        val density = resources.displayMetrics.density
        val ringSizePx = (52 * density).toInt()
        val accentHex = if (fromCache) "#2EE6A6" else "#00E5FF"
        val accentColor = Color.parseColor(accentHex)

        val reticleView = android.widget.FrameLayout(this).apply {
            val ring = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor(if (fromCache) "#332EE6A6" else "#3300E5FF"))
                    setStroke((3 * density).toInt(), accentColor)
                }
                layoutParams = android.widget.FrameLayout.LayoutParams(ringSizePx, ringSizePx, Gravity.CENTER)
            }
            val dot = View(context).apply {
                val dotPx = (10 * density).toInt()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accentColor)
                }
                layoutParams = android.widget.FrameLayout.LayoutParams(dotPx, dotPx, Gravity.CENTER)
            }
            addView(ring)
            addView(dot)
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            ringSizePx,
            ringSizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (px - ringSizePx / 2f).toInt()
            y = (py - ringSizePx / 2f).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            updateStatusBadge(if (fromCache) "记忆靶点" else "定位靶点", accentColor)
            updateTranscript("$label (${px.toInt()}, ${py.toInt()})")
            windowManager.addView(reticleView, params)
            delay(380L)
        } catch (_: Throwable) {
        } finally {
            try {
                windowManager.removeView(reticleView)
            } catch (_: Throwable) {
            }
        }
    }

    private fun updateMicVisual(active: Boolean) {
        val density = resources.displayMetrics.density
        val radius = (10 * density).toInt()
        val pillRadius = (12 * density).toInt()
        if (active) {
            micButton?.text = "● 聆听中文中..."
            micButton?.background = roundedBg("#2EE6A6", radius)
            pillMicButton?.text = "● 聆听中"
            pillMicButton?.background = roundedBg("#2EE6A6", pillRadius)
            if (pendingConfirmCommand == null) {
                updateStatusBadge("聆听中", Color.parseColor("#2EE6A6"))
            }
        } else {
            micButton?.text = "🎙 开始说话"
            micButton?.background = roundedBg("#00E5FF", radius)
            pillMicButton?.text = "🎙 语音"
            pillMicButton?.background = roundedBg("#00E5FF", pillRadius)
        }
    }

    private fun updateTranscript(text: String) {
        transcriptView?.text = text
        FloatingPilotBridge.updateLiveTranscript(text)
    }

    private fun updateStatusBadge(text: String, textColor: Int) {
        statusBadgeView?.text = text
        statusBadgeView?.setTextColor(textColor)
    }

    private fun roundedBg(hex: String, radiusPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hex))
            cornerRadius = radiusPx.toFloat()
        }
    }

    private fun spacerView(widthPx: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(widthPx, 1)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.floating_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingVoiceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.floating_notification_title))
            .setContentText(getString(R.string.floating_notification_text))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "停止悬浮窗", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun nowTimestamp(): String {
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
    }
}
