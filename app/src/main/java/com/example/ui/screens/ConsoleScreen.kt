package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.accessibility.PilotAccessibilityService
import com.example.engine.SpeechRecognitionState
import com.example.model.ExecutionLogEntry
import com.example.model.ExecutionTier
import com.example.overlay.FloatingPilotBridge
import com.example.overlay.FloatingVoiceService
import com.example.ui.LocalPilotUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsoleScreen(
    uiState: LocalPilotUiState,
    speechState: SpeechRecognitionState,
    onDeviceSttSupported: Boolean,
    isFloatingRunning: Boolean,
    floatingContinuousMode: Boolean,
    floatingAudioDucking: Boolean,
    floatingRequireWakeWord: Boolean,
    floatingShortVideoFilter: Boolean,
    floatingTranscript: String,
    onToggleFloatingContinuous: (Boolean) -> Unit,
    onToggleAudioDucking: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleShortVideoFilter: (Boolean) -> Unit,
    onToggleBluetoothProtect: (Boolean) -> Unit,
    onToggleThermalSaver: (Boolean) -> Unit,
    onToggleCloudEnabled: (Boolean) -> Unit,
    onToggleCloudVision: (Boolean) -> Unit,
    onToggleCloudPrivacy: (Boolean) -> Unit,
    onSaveCloudConfig: (baseUrl: String, modelName: String, apiKeyInput: String) -> Unit,
    onTestCloudConnection: () -> Unit,
    onClearCustomCloudKey: () -> Unit,
    onToggleGuiGrounding: (Boolean) -> Unit,
    onSaveGuiConfig: (baseUrl: String, modelName: String, apiKeyInput: String) -> Unit,
    onTestGuiConnection: () -> Unit,
    onClearCustomGuiKey: () -> Unit,
    onClearVisualCache: () -> Unit,
    onToggleAsrFallback: (Boolean) -> Unit,
    onTogglePreferCloudAsr: (Boolean) -> Unit,
    onSaveAsrConfig: (baseUrl: String, modelName: String, apiKeyInput: String) -> Unit,
    onClearCustomAsrKey: () -> Unit,
    onTogglePreferLocalAsr: (Boolean) -> Unit,
    onSelectLocalAsrMirror: (com.example.engine.OfflineModelMirror) -> Unit,
    onDownloadLocalAsr: () -> Unit,
    onCancelLocalAsrDownload: () -> Unit,
    onImportLocalAsrFiles: (List<Uri>) -> Unit,
    onDeleteLocalAsrModel: () -> Unit,
    onCommandInputChanged: (String) -> Unit,
    onStartVoice: () -> Unit,
    onStopAll: () -> Unit,
    onSubmitCommand: (String) -> Unit,
    onToggleBuffer: (Boolean) -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var audioPermissionDenied by remember { mutableStateOf(false) }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasAccessibilitySystemEnabled by remember {
        mutableStateOf(PilotAccessibilityService.isServiceEnabledInSystem(context))
    }
    val bridgeAccessibilityConnected by FloatingPilotBridge.isAccessibilityEnabled.collectAsStateWithLifecycle()
    val visualCacheCount by com.example.accessibility.VisualCoordCache.entriesCount.collectAsStateWithLifecycle()
    val hasAccessibilityPermission = bridgeAccessibilityConnected || hasAccessibilitySystemEnabled

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                hasAudioPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasNotificationPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                hasAccessibilitySystemEnabled = PilotAccessibilityService.isServiceEnabledInSystem(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (granted) {
            audioPermissionDenied = false
            onStartVoice()
        } else {
            audioPermissionDenied = true
        }
    }

    val overlayAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (!granted) audioPermissionDenied = true
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    val isListening = speechState is SpeechRecognitionState.Listening ||
        speechState is SpeechRecognitionState.Partial

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Hero Local Privacy Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(156.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_hero_edge_ai_1797583590397),
                            contentDescription = stringResource(id = R.string.cd_hero_banner),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                            MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.9f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Shield,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.tertiary
                                    )
                                    val hybridReady = uiState.cloudConfig.enabled && uiState.cloudConfig.hasApiKey
                                    Text(
                                        text = if (hybridReady) {
                                            "端云混合 · 本地零延迟直达 + 云端兜底与控件定位"
                                        } else {
                                            "100% 本地离线优先 · 未传任何数据到云端"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }

                            Column {
                                Text(
                                    text = "LocalPilot 端侧智控",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (onDeviceSttSupported) {
                                        "系统已启用端侧语音模型 · 已识别 ${uiState.installedApps.size} 个本地应用入口"
                                    } else {
                                        "离线优先语音/文本直控 · 已索引 ${uiState.installedApps.size} 个本地应用"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 1.2 Real-Device Readiness Checklist & Interactive Guide
            item {
                com.example.ui.components.RealDeviceGuideCard(
                    hasAudioPermission = hasAudioPermission,
                    hasOverlayPermission = hasOverlayPermission,
                    hasNotificationPermission = hasNotificationPermission,
                    hasAccessibilityPermission = hasAccessibilityPermission,
                    hasCloudKey = uiState.cloudConfig.hasApiKey,
                    onDeviceSttSupported = onDeviceSttSupported,
                    onRequestAudioPermission = {
                        overlayAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenOverlaySettings = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenAccessibilitySettings = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenAppSettingsForBattery = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    }
                )
            }

            // 1.3 Pure Local Offline SenseVoice Model Card
            item {
                com.example.ui.components.LocalOfflineAsrCard(
                    localAsr = uiState.localAsr,
                    onTogglePreferLocal = onTogglePreferLocalAsr,
                    onSelectMirror = onSelectLocalAsrMirror,
                    onStartDownload = onDownloadLocalAsr,
                    onCancelDownload = onCancelLocalAsrDownload,
                    onImportFiles = onImportLocalAsrFiles,
                    onDeleteModel = onDeleteLocalAsrModel
                )
            }

            // 1.5 Floating Real-Time Chinese Voice Window Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = if (isFloatingRunning) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        }
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (isFloatingRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Layers,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "全局中文实时语音悬浮窗",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Surface(
                                color = if (isFloatingRunning) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = if (isFloatingRunning) "运行中" else "未开启",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isFloatingRunning) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "切到其他应用时也能悬浮显示中文实时语音转写、一键触发系统 Intent，并随时点击或说出「停止」取消操作。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (isFloatingRunning) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "悬浮窗实时状态：$floatingTranscript",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AssistChip(
                                onClick = {
                                    if (!hasOverlayPermission) {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        context.startActivity(intent)
                                    }
                                },
                                label = {
                                    Text(if (hasOverlayPermission) "悬浮窗权限：已授权" else "点此授权悬浮窗")
                                },
                                modifier = Modifier.testTag("overlay_permission_chip")
                            )
                            AssistChip(
                                onClick = {
                                    if (!hasAudioPermission) {
                                        overlayAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                label = {
                                    Text(if (hasAudioPermission) "麦克风：已授权" else "点此授权麦克风")
                                },
                                modifier = Modifier.testTag("audio_permission_chip")
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                AssistChip(
                                    onClick = {
                                        if (!hasNotificationPermission) {
                                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    },
                                    label = {
                                        Text(if (hasNotificationPermission) "通知栏：已授权" else "授权通知状态栏")
                                    },
                                    modifier = Modifier.testTag("notification_permission_chip")
                                )
                            }
                            AssistChip(
                                onClick = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                },
                                label = {
                                    Text(if (hasAccessibilityPermission) "无障碍：已开启" else "点此开启无障碍（刷抖音必备）")
                                },
                                modifier = Modifier.testTag("accessibility_permission_chip")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "连续实时中文监听",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "说完一条指令后自动继续聆听，说或点「停止」暂停",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = floatingContinuousMode,
                                onCheckedChange = onToggleFloatingContinuous,
                                modifier = Modifier.testTag("floating_continuous_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "外放自动压低媒体音 (AudioDuck)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "收音瞬间临时压低抖音外放音量，避免外放人声盖过自己声音",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = floatingAudioDucking,
                                onCheckedChange = onToggleAudioDucking,
                                modifier = Modifier.testTag("floating_ducking_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "直说直控（无需唤醒词）",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "说完识别完成立刻执行；遇到资金/支付操作仍会硬拦截",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "已开启",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "刷视频长句过滤",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "自动丢弃超过 14 字的非唤醒长句（疑似短视频台词/旁白）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = floatingShortVideoFilter,
                                onCheckedChange = onToggleShortVideoFilter,
                                modifier = Modifier.testTag("floating_shortvideo_filter_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "蓝牙高清音质防降级 (A2DP)",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "当前通路：${uiState.audioRouteStatus.label} · 识别后自动释放 SCO 防变电话音",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.bluetoothProtectEnabled,
                                onCheckedChange = onToggleBluetoothProtect,
                                modifier = Modifier.testTag("bluetooth_protect_switch")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "骁龙温控防降频护航",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "当前状态：${uiState.deviceSpecs?.thermalStatusLabel ?: "检测中"} · 升温自动降采样并拉长监听冷却",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.thermalSaverEnabled,
                                onCheckedChange = onToggleThermalSaver,
                                modifier = Modifier.testTag("thermal_saver_switch")
                            )
                        }

                        Button(
                            onClick = {
                                if (isFloatingRunning) {
                                    val stopIntent = Intent(context, FloatingVoiceService::class.java).apply {
                                        action = FloatingVoiceService.ACTION_STOP
                                    }
                                    context.startService(stopIntent)
                                } else {
                                    when {
                                        !hasOverlayPermission -> {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                            context.startActivity(intent)
                                        }
                                        !hasAudioPermission -> {
                                            overlayAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                        else -> {
                                            val startIntent = Intent(context, FloatingVoiceService::class.java).apply {
                                                action = FloatingVoiceService.ACTION_START
                                            }
                                            ContextCompat.startForegroundService(context, startIntent)
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("toggle_floating_window_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isFloatingRunning) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        ) {
                            Icon(
                                imageVector = if (isFloatingRunning) Icons.Filled.Stop else Icons.Filled.Layers,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isFloatingRunning -> "关闭实时中文语音悬浮窗"
                                    !hasOverlayPermission -> "前往开启系统悬浮窗权限"
                                    !hasAudioPermission -> "先授予麦克风权限"
                                    else -> "开启实时中文语音悬浮窗"
                                }
                            )
                        }
                    }
                }
            }

            // 1.5 Cloud Non-Thinking API Hybrid Fallback Config
            item {
                com.example.ui.components.CloudApiConfigCard(
                    cloudConfig = uiState.cloudConfig,
                    onToggleEnabled = onToggleCloudEnabled,
                    onToggleVision = onToggleCloudVision,
                    onTogglePrivacy = onToggleCloudPrivacy,
                    onSaveConfig = onSaveCloudConfig,
                    onTestConnection = onTestCloudConnection,
                    onClearCustomKey = onClearCustomCloudKey,
                    onToggleGuiGrounding = onToggleGuiGrounding,
                    onSaveGuiConfig = onSaveGuiConfig,
                    onTestGuiConnection = onTestGuiConnection,
                    onClearCustomGuiKey = onClearCustomGuiKey,
                    visualCacheCount = visualCacheCount,
                    onClearVisualCache = onClearVisualCache,
                    onToggleAsrFallback = onToggleAsrFallback,
                    onTogglePreferCloudAsr = onTogglePreferCloudAsr,
                    onSaveAsrConfig = onSaveAsrConfig,
                    onClearCustomAsrKey = onClearCustomAsrKey
                )
            }

            // 2. Voice & Emergency Stop Deck
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            VoicePulseButton(
                                isListening = isListening,
                                onClick = {
                                    if (isListening) {
                                        onStopAll()
                                    } else {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            audioPermissionDenied = false
                                            onStartVoice()
                                        } else {
                                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )

                            Button(
                                onClick = onStopAll,
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("emergency_stop_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = stringResource(id = R.string.cd_stop_button)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "停止",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }

                        // Speech Live Status / Permission Warning
                        when (speechState) {
                            is SpeechRecognitionState.Listening -> {
                                val normalizedRms = ((speechState.rmsDb + 2f) / 12f).coerceIn(0.08f, 1f)
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.GraphicEq,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = "正在聆听：${speechState.engineLabel}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { normalizedRms },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(MaterialTheme.shapes.small),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                            is SpeechRecognitionState.Partial -> {
                                val normalizedRms = ((speechState.rmsDb + 2f) / 12f).coerceIn(0.1f, 1f)
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "实时转写：${speechState.text}",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        LinearProgressIndicator(
                                            progress = { normalizedRms },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(MaterialTheme.shapes.small),
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                    }
                                }
                            }
                            is SpeechRecognitionState.Error -> {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = speechState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            SpeechRecognitionState.Idle -> Unit
                        }

                        if (audioPermissionDenied) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MicOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "未授予麦克风权限，你仍可通过下方文字框或快捷指令测试完整离线引擎。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }

                        // Pre-dispatch Cancellable Buffer Banner
                        AnimatedVisibility(visible = uiState.pendingCommandLabel != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "即将执行：${uiState.pendingCommandLabel.orEmpty()}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                        FilledTonalButton(
                                            onClick = onStopAll,
                                            modifier = Modifier.testTag("cancel_pending_button")
                                        ) {
                                            Text("立即取消")
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { uiState.pendingProgress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(MaterialTheme.shapes.small),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }

                        // High-Risk Irreversible Confirmation Gate
                        uiState.pendingConfirmation?.let { pending ->
                            com.example.ui.components.HighRiskConfirmationCard(
                                pending = pending,
                                onConfirm = onConfirmPending,
                                onCancel = onCancelPending
                            )
                        }

                        // Multi-Step Pipeline State Machine
                        if (uiState.pipelineSteps.isNotEmpty()) {
                            com.example.ui.components.MultiStepPipelineCard(steps = uiState.pipelineSteps)
                        }

                        // Text Command Field
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = uiState.commandInput,
                                onValueChange = onCommandInputChanged,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("command_input_field"),
                                placeholder = { Text("输入指令，例如：打开抖音、点赞、打开评论") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        keyboardController?.hide()
                                        onSubmitCommand(uiState.commandInput)
                                    }
                                )
                            )
                            Button(
                                onClick = {
                                    keyboardController?.hide()
                                    onSubmitCommand(uiState.commandInput)
                                },
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("send_command_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = stringResource(id = R.string.cd_send_command)
                                )
                            }
                        }

                        // Pre-dispatch safety switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "派发前 0.9s「停止」撤回窗口",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "开启后可在指令真正发出前点击「停止」即时中断",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.preDispatchBufferEnabled,
                                onCheckedChange = onToggleBuffer,
                                modifier = Modifier.testTag("pre_dispatch_buffer_switch")
                            )
                        }

                        // Quick Test Chips
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "一键体验双层路由、多步状态机与高危防线",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val presets = listOf(
                                    "打开抖音",
                                    "下一个",
                                    "点赞",
                                    "打开评论",
                                    "点击右上角的叉号",
                                    "立即支付 28 元"
                                )
                                presets.forEachIndexed { idx, cmd ->
                                    AssistChip(
                                        onClick = {
                                            onCommandInputChanged(cmd)
                                            onSubmitCommand(cmd)
                                        },
                                        label = { Text(cmd) },
                                        modifier = Modifier.testTag("quick_cmd_chip_$idx")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Execution Telemetry Header & Stats
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "端侧执行遥测日志",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${uiState.executionLogs.size} 条",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (uiState.executionLogs.isNotEmpty()) {
                                androidx.compose.material3.TextButton(
                                    onClick = onClearLogs,
                                    modifier = Modifier.testTag("clear_logs_button")
                                ) {
                                    Text("清空日志")
                                }
                            }
                        }
                    }

                    if (uiState.executionLogs.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "零模型 ${uiState.tier1ZeroModelCount} 次",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "云端兜底 ${uiState.cloudHybridCount} 次",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                Text(
                                    text = "拦截/确认 ${uiState.blockedOrProtectedCount} 次",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                val avgRoute = uiState.executionLogs.map { it.latency.routeMs }.average().toLong()
                                Text(
                                    text = "路由 ${avgRoute}ms",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.executionLogs.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "等待语音或文本指令",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "识别完成后立刻直连系统/无障碍执行；遇到无文字图标自动走视觉定位并本地记忆坐标。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(uiState.executionLogs, key = { it.id }) { entry ->
                    ExecutionLogCard(entry = entry)
                }
            }
        }
    }
}

@Composable
private fun VoicePulseButton(
    isListening: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_pulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isListening) 1.04f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Button(
        onClick = onClick,
        modifier = modifier
            .height(56.dp)
            .scale(scale)
            .testTag("voice_listen_button"),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (isListening) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            contentColor = if (isListening) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary
        ),
        shape = MaterialTheme.shapes.medium
    ) {
        Icon(
            imageVector = if (isListening) Icons.Filled.GraphicEq else Icons.Filled.Mic,
            contentDescription = stringResource(id = R.string.cd_voice_button)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = if (isListening) "聆听中 · 点击结束" else "语音下达指令",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ExecutionLogCard(entry: ExecutionLogEntry) {
    val (accentColor, containerColor, icon) = when (entry.tier) {
        ExecutionTier.FAST_INTENT, ExecutionTier.LAYOUT_TREE -> Triple(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
            Icons.Filled.Bolt
        )
        ExecutionTier.VISION_OCR -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
            Icons.Filled.Visibility
        )
        ExecutionTier.CLOUD_HYBRID -> Triple(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
            Icons.Filled.CloudDone
        )
        ExecutionTier.CONFIRM_REQUIRED -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
            Icons.Filled.Security
        )
        ExecutionTier.GUARDRAIL_BLOCKED -> Triple(
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
            Icons.Filled.Security
        )
        ExecutionTier.CANCELLED -> Triple(
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            Icons.Filled.Cancel
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = containerColor,
                    shape = MaterialTheme.shapes.small
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = accentColor
                        )
                        Text(
                            text = entry.tier.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = accentColor
                        )
                    }
                }
                Text(
                    text = entry.timestamp,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = "指令：${entry.command}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = entry.summary,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = entry.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "STT ${entry.latency.sttMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "路由 ${entry.latency.routeMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (entry.latency.visionMs > 0L) {
                    Text(
                        text = "视觉OCR ${entry.latency.visionMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (entry.latency.cloudMs > 0L) {
                    Text(
                        text = "云端 ${entry.latency.cloudMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "总计 ${entry.latency.totalMs}ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor
                )
            }
        }
    }
}
