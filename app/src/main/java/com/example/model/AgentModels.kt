package com.example.model

import android.graphics.Rect

enum class ExecutionTier(val label: String) {
    FAST_INTENT("Tier 1 · 零模型直达"),
    LAYOUT_TREE("Tier 1 · 布局树直连"),
    VISION_OCR("Tier 2 · 离线视觉 OCR"),
    CLOUD_HYBRID("Tier 3 · 云端极速兜底"),
    CONFIRM_REQUIRED("高危操作 · 待二次确认"),
    GUARDRAIL_BLOCKED("安全拦截 · 禁止支付"),
    CANCELLED("已中止 · 取消发送")
}

data class LatencyBreakdown(
    val sttMs: Long = 0L,
    val routeMs: Long = 0L,
    val visionMs: Long = 0L,
    val cloudMs: Long = 0L,
    val totalMs: Long = 0L
)

data class GuiTargetPoint(
    val normX: Int,
    val normY: Int,
    val pixelX: Int,
    val pixelY: Int,
    val actionType: String = "tap",
    val targetLabel: String = "",
    val modelUsed: String = ""
)

data class CloudConfigUiState(
    val enabled: Boolean = true,
    val baseUrl: String = "https://api.deepseek.com",
    val modelName: String = "deepseek-chat",
    val useCloudForVisionQa: Boolean = true,
    val privacyRedactionEnabled: Boolean = true,
    val hasApiKey: Boolean = false,
    val keySourceLabel: String = "未配置密钥",
    val guiGroundingEnabled: Boolean = true,
    val guiBaseUrl: String = "https://open.bigmodel.cn/api/paas/v4",
    val guiModelName: String = "autoglm-phone",
    val hasCustomGuiKey: Boolean = false,
    val asrFallbackEnabled: Boolean = true,
    val preferCloudAsr: Boolean = false,
    val asrBaseUrl: String = "https://api.siliconflow.cn/v1",
    val asrModelName: String = "FunAudioLLM/SenseVoiceSmall",
    val hasCustomAsrKey: Boolean = false,
    val isTestingConnection: Boolean = false,
    val lastTestNote: String? = null
)

data class LocalOfflineAsrUiState(
    val preferLocalOfflineAsr: Boolean = true,
    val isModelReady: Boolean = false,
    val hasModelFile: Boolean = false,
    val hasTokensFile: Boolean = false,
    val modelSizeMb: Double = 0.0,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadStageLabel: String = "",
    val selectedMirrorId: String = "HF_MIRROR",
    val statusNote: String? = null
)

data class ExecutionLogEntry(
    val id: String,
    val timestamp: String,
    val command: String,
    val tier: ExecutionTier,
    val summary: String,
    val detail: String,
    val latency: LatencyBreakdown,
    val success: Boolean
)

data class InstalledAppEntry(
    val label: String,
    val packageName: String
)

data class MenuItemOcr(
    val name: String,
    val price: Double,
    val priceText: String,
    val boundingBox: Rect? = null,
    val rawLine: String = ""
)

data class MenuAnalysisResult(
    val query: String,
    val answer: String,
    val highlightedItem: MenuItemOcr? = null,
    val allItems: List<MenuItemOcr> = emptyList(),
    val rawText: String = "",
    val ocrLatencyMs: Long = 0L,
    val parseLatencyMs: Long = 0L,
    val cloudLatencyMs: Long = 0L,
    val usedCloudReasoning: Boolean = false,
    val guiTarget: GuiTargetPoint? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val sourceResolution: String = "",
    val processedResolution: String = "",
    val tokenSavingsPercent: Int = 0
)

enum class SandboxCategory(val title: String) {
    ALL("全部"),
    RAMEN("拉面"),
    SIDES("小食")
}

data class SandboxDish(
    val id: String,
    val name: String,
    val category: SandboxCategory,
    val price: Int,
    val tag: String,
    val selectedCount: Int = 0
)

data class SandboxNode(
    val nodeId: String,
    val role: String,
    val label: String,
    val boundsLabel: String,
    val clickable: Boolean,
    val isPaymentProtected: Boolean = false
)

enum class PipelineStepStatus(val label: String) {
    PENDING("等待中"),
    RUNNING("执行中"),
    WAITING_CONFIRM("待确认"),
    DONE("已完成"),
    BLOCKED("已拦截"),
    CANCELLED("已跳过")
}

data class PipelineStepItem(
    val index: Int,
    val command: String,
    val status: PipelineStepStatus,
    val note: String = ""
)

data class PendingConfirmation(
    val id: String,
    val originalCommand: String,
    val matchedKeyword: String,
    val reason: String,
    val targetSource: String,
    val remainingSteps: List<String> = emptyList(),
    val sttMs: Long = 0L
)

data class AudioRouteStatus(
    val isBluetoothA2dpActive: Boolean = false,
    val isBluetoothScoActive: Boolean = false,
    val isWiredHeadsetActive: Boolean = false,
    val label: String = "机身扬声器"
)

data class DeviceSpecsReport(
    val model: String,
    val brand: String,
    val hardware: String,
    val socModel: String,
    val androidVersion: String,
    val cpuCores: Int,
    val totalRamGb: Double,
    val availRamGb: Double,
    val totalStorageGb: Double,
    val freeStorageGb: Double,
    val storageUsedPercent: Int,
    val onDeviceSttSupported: Boolean,
    val vulkanSupported: Boolean,
    val appCacheSizeMb: Double = 0.0,
    val recommendedModelBudgetGb: Double = 0.0,
    val thermalStatusCode: Int = 0,
    val thermalStatusLabel: String = "凉爽正常",
    val batteryTempC: Float? = null,
    val recommendedOcrMaxEdge: Int = 960,
    val benchmarkNodesPerMs: Long? = null,
    val benchmarkDurationMs: Long? = null
)
