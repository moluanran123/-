package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.speech.SpeechRecognizer
import com.example.model.DeviceSpecsReport
import kotlin.math.roundToInt

class HardwareTelemetryProvider(private val context: Context) {

    fun collectDeviceSpecs(
        benchmarkNodesPerMs: Long? = null,
        benchmarkDurationMs: Long? = null
    ): DeviceSpecsReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val gbFactor = 1024.0 * 1024.0 * 1024.0
        val totalRamGb = memInfo.totalMem / gbFactor
        val availRamGb = memInfo.availMem / gbFactor

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorageBytes = statFs.totalBytes.toDouble()
        val availStorageBytes = statFs.availableBytes.toDouble()
        val usedPercent = if (totalStorageBytes > 0) {
            (((totalStorageBytes - availStorageBytes) / totalStorageBytes) * 100.0).roundToInt()
        } else {
            0
        }

        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != "unknown" } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }

        val onDeviceStt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } else {
            false
        }

        val vulkanSupported = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val freeStorageGb = availStorageBytes / gbFactor
        val cacheBytes = dirSize(context.cacheDir) + dirSize(context.codeCacheDir)
        val appCacheSizeMb = cacheBytes / (1024.0 * 1024.0)
        // Reserve at least 10 GB for Android OS & UFS flash wear leveling
        val safeModelBudgetGb = (freeStorageGb - 10.0).coerceAtLeast(0.0)

        // Real thermal status & battery temperature
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermalStatusCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager.currentThermalStatus
        } else {
            0
        }

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val batteryTempC = if (rawTemp != Int.MIN_VALUE && rawTemp > 0) rawTemp / 10f else null

        val thermalStatusLabel = when {
            thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE -> "高温降频中（自动节流）"
            thermalStatusCode == PowerManager.THERMAL_STATUS_MODERATE -> "温热预警（建议降采样）"
            thermalStatusCode == PowerManager.THERMAL_STATUS_LIGHT -> "轻微升温"
            batteryTempC != null && batteryTempC >= 42.0f -> "电池高温 (${batteryTempC}°C)"
            batteryTempC != null && batteryTempC >= 38.5f -> "机身微温 (${batteryTempC}°C)"
            else -> "凉爽正常"
        }

        val recommendedOcrMaxEdge = when {
            thermalStatusCode >= PowerManager.THERMAL_STATUS_SEVERE || (batteryTempC != null && batteryTempC >= 42.0f) -> 512
            thermalStatusCode == PowerManager.THERMAL_STATUS_MODERATE || (batteryTempC != null && batteryTempC >= 39.0f) -> 720
            else -> 960
        }

        return DeviceSpecsReport(
            model = "${Build.BRAND.uppercase()} ${Build.MODEL}",
            brand = Build.BRAND,
            hardware = Build.HARDWARE,
            socModel = socModel,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            cpuCores = Runtime.getRuntime().availableProcessors(),
            totalRamGb = totalRamGb,
            availRamGb = availRamGb,
            totalStorageGb = totalStorageBytes / gbFactor,
            freeStorageGb = freeStorageGb,
            storageUsedPercent = usedPercent,
            onDeviceSttSupported = onDeviceStt,
            vulkanSupported = vulkanSupported,
            appCacheSizeMb = appCacheSizeMb,
            recommendedModelBudgetGb = safeModelBudgetGb,
            thermalStatusCode = thermalStatusCode,
            thermalStatusLabel = thermalStatusLabel,
            batteryTempC = batteryTempC,
            recommendedOcrMaxEdge = recommendedOcrMaxEdge,
            benchmarkNodesPerMs = benchmarkNodesPerMs,
            benchmarkDurationMs = benchmarkDurationMs
        )
    }

    fun clearAppCache(): Double {
        val before = dirSize(context.cacheDir)
        context.cacheDir?.listFiles()?.forEach { it.deleteRecursively() }
        val after = dirSize(context.cacheDir)
        return ((before - after).coerceAtLeast(0L)) / (1024.0 * 1024.0)
    }

    private fun dirSize(dir: java.io.File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    /**
     * Runs an authentic CPU layout-tree matching & Chinese regex parsing micro-benchmark
     * (simulating Tier-1 0-model screen tree traversal across 2,000 UI nodes x 50 commands).
     */
    fun runTier1LayoutBenchmark(): Pair<Long, Long> {
        val sampleNodes = List(2000) { idx ->
            when (idx) {
                1482 -> "node_ramen_cheapest|经典东京酱油拉面|¥18|clickable=true"
                1999 -> "node_pay|立即支付|¥18|protected=true"
                else -> "node_item_$idx|列表项目_$idx|¥${20 + (idx % 30)}|clickable=${idx % 2 == 0}"
            }
        }
        val commands = listOf("点击经典东京酱油拉面", "寻找最便宜的拉面", "立即支付")
        val regex = Regex("""(经典东京酱油拉面|最便宜|立即支付)""")

        val startNs = SystemClock.elapsedRealtimeNanos()
        var matchedCount = 0L
        repeat(50) { round ->
            val cmd = commands[round % commands.size]
            val token = regex.find(cmd)?.value ?: ""
            for (n in sampleNodes) {
                if (token.isNotEmpty() && n.contains(token)) {
                    matchedCount++
                    break
                }
            }
        }
        val elapsedMs = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val totalNodesScanned = 50L * sampleNodes.size
        val nodesPerMs = (totalNodesScanned / elapsedMs).coerceAtLeast(1L)
        return nodesPerMs to elapsedMs
    }
}
