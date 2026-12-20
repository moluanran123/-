package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.engine.PaymentGuardrail
import com.example.overlay.FloatingPilotBridge
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

class PilotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PilotAccessibilityService? = null
            private set

        fun isServiceEnabledInSystem(context: Context): Boolean {
            if (instance != null) return true
            val expected = "${context.packageName}/${PilotAccessibilityService::class.java.name}"
            val shortExpected = "${context.packageName}/.accessibility.PilotAccessibilityService"
            val enabled = try {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
            } catch (_: Throwable) {
                ""
            }
            return enabled.split(':').any {
                it.equals(expected, ignoreCase = true) || it.equals(shortExpected, ignoreCase = true)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        FloatingPilotBridge.setAccessibilityEnabled(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Only act on explicit user voice/tap commands — never perform passive background scraping
    }

    override fun onInterrupt() {
        FloatingPilotBridge.setAccessibilityEnabled(false)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        FloatingPilotBridge.setAccessibilityEnabled(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        FloatingPilotBridge.setAccessibilityEnabled(false)
        super.onDestroy()
    }

    private fun screenDimensions(): Pair<Float, Float> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().toFloat().coerceAtLeast(360f) to bounds.height().toFloat().coerceAtLeast(640f)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(360f) to dm.heightPixels.toFloat().coerceAtLeast(640f)
        }
    }

    suspend fun swipeNextVideo(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.52f,
            startY = h * 0.75f,
            endX = w * 0.48f,
            endY = h * 0.24f,
            durationMs = 260L
        )
    }

    suspend fun swipePreviousVideo(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.48f,
            startY = h * 0.26f,
            endX = w * 0.52f,
            endY = h * 0.77f,
            durationMs = 260L
        )
    }

    suspend fun scrollDownPage(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.5f,
            startY = h * 0.74f,
            endX = w * 0.5f,
            endY = h * 0.30f,
            durationMs = 340L
        )
    }

    suspend fun scrollUpPage(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.5f,
            startY = h * 0.30f,
            endX = w * 0.5f,
            endY = h * 0.74f,
            durationMs = 340L
        )
    }

    suspend fun swipeLauncherNextPage(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.84f,
            startY = h * 0.50f,
            endX = w * 0.16f,
            endY = h * 0.50f,
            durationMs = 280L
        )
    }

    suspend fun swipeLauncherPrevPage(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchSwipe(
            startX = w * 0.16f,
            startY = h * 0.50f,
            endX = w * 0.84f,
            endY = h * 0.50f,
            durationMs = 280L
        )
    }

    suspend fun doubleTapLike(): Boolean {
        val (w, h) = screenDimensions()
        val cx = w * 0.50f
        val cy = h * 0.46f
        val p1 = Path().apply { moveTo(cx, cy) }
        val p2 = Path().apply { moveTo(cx + 4f, cy + 4f) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
            .addStroke(GestureDescription.StrokeDescription(p2, 115L, 45L))
            .build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun tapCenterPlayPause(): Boolean {
        val (w, h) = screenDimensions()
        return dispatchTap(w * 0.50f, h * 0.48f)
    }

    fun normalizedToPixels(normX: Int, normY: Int): Pair<Float, Float> {
        val (w, h) = screenDimensions()
        val px = (w * (normX.coerceIn(0, 1000) / 1000f)).coerceIn(2f, w - 2f)
        val py = (h * (normY.coerceIn(0, 1000) / 1000f)).coerceIn(2f, h - 2f)
        return px to py
    }

    suspend fun tapNormalized(normX: Int, normY: Int): Boolean {
        val (px, py) = normalizedToPixels(normX, normY)
        return dispatchTap(px, py)
    }

    data class WindowTreeSnapshot(
        val packageName: String,
        val nodeCount: Int,
        val textSignatureHash: Int
    )

    fun activePackageName(): String {
        val root = rootInActiveWindow ?: return ""
        return try {
            root.packageName?.toString().orEmpty()
        } catch (_: Throwable) {
            ""
        } finally {
            try {
                root.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    fun isLikelyLauncherPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        if (lower.isBlank()) return false
        return lower.contains("launcher") ||
            lower.contains("miui.home") ||
            lower.contains("homescreen") ||
            lower.contains("oplus.stdlauncher") ||
            lower.contains("coloros.launcher")
    }

    fun captureWindowTreeSnapshot(): WindowTreeSnapshot? {
        val root = rootInActiveWindow ?: return null
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        return try {
            collectNodes(root, nodes)
            val pkg = root.packageName?.toString().orEmpty()
            var hash = pkg.hashCode()
            for (n in nodes) {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                if (t.isNotEmpty() || d.isNotEmpty()) {
                    hash = 31 * hash + t.take(24).hashCode()
                    hash = 31 * hash + d.take(24).hashCode()
                }
            }
            WindowTreeSnapshot(
                packageName = pkg,
                nodeCount = nodes.size,
                textSignatureHash = hash
            )
        } catch (_: Throwable) {
            null
        } finally {
            nodes.forEach { node ->
                try {
                    if (node !== root) node.recycle()
                } catch (_: Throwable) {
                }
            }
            try {
                root.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun captureScreenBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val bmp = try {
                                val hwBuffer = screenshot.hardwareBuffer
                                try {
                                    val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                    try {
                                        wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                    } finally {
                                        wrapped?.recycle()
                                    }
                                } finally {
                                    hwBuffer.close()
                                }
                            } catch (_: Throwable) {
                                null
                            }
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Throwable) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /**
     * Searches active window nodes matching [targetKeywords] and clicks the first safe match.
     * Enforces PaymentGuardrail so financial/payment buttons are never clicked automatically.
     */
    suspend fun clickNodeMatchingAny(targetKeywords: List<String>): Pair<Boolean, String> {
        val root = rootInActiveWindow
            ?: return false to "当前页面不可读取界面控件（可能开启了隐私防截屏保护）"

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, candidates)

        try {
            var bestNode: AccessibilityNodeInfo? = null
            var bestLabel = ""

            for (node in candidates) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val combined = listOf(text, desc).filter { it.isNotEmpty() }.joinToString(" ")
                if (combined.isEmpty()) continue

                // Skip long paragraph/caption TextViews so we don't click video descriptions instead of buttons
                if (text.length > 18 && desc.isEmpty()) continue

                // Hard guardrail: never click payment / checkout / transfer buttons via accessibility
                if (PaymentGuardrail.inspectActionRisk(combined).riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
                    continue
                }

                val matched = targetKeywords.any { kw ->
                    combined.contains(kw, ignoreCase = true)
                }
                if (matched && findClickableAncestor(node) != null) {
                    bestNode = node
                    bestLabel = combined.take(24)
                    break
                }
            }

            if (bestNode == null) {
                return false to "未在当前界面找到「${targetKeywords.firstOrNull().orEmpty()}」按钮"
            }

            val clickable = findClickableAncestor(bestNode)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true to "已点击控件「$bestLabel」"
            }

            val bounds = Rect()
            bestNode.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                val tapped = dispatchTap(bounds.exactCenterX(), bounds.exactCenterY())
                return if (tapped) {
                    true to "已模拟点击「$bestLabel」(${bounds.centerX()}, ${bounds.centerY()})"
                } else {
                    false to "手势点击「$bestLabel」未成功"
                }
            }
            return false to "控件「$bestLabel」暂不支持点击"
        } finally {
            candidates.forEach { node ->
                try {
                    if (node !== root) node.recycle()
                } catch (_: Throwable) {
                }
            }
            try {
                root.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Searches the current launcher/home screen for a desktop shortcut or WeChat mini-program icon.
     * Prioritizes exact label match, then substring match, while respecting PaymentGuardrail.
     */
    suspend fun clickLauncherShortcut(targetName: String): Pair<Boolean, String> {
        val rawTarget = targetName.trim()
        val normalizedTarget = rawTarget.replace(Regex("""\s+"""), "").lowercase()
        if (normalizedTarget.isEmpty()) {
            return false to "未指定要打开的桌面小程序名称"
        }

        val root = rootInActiveWindow
            ?: return false to "当前桌面不可读取图标节点"

        val (_, screenH) = screenDimensions()
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, candidates)

        try {
            var exactMatch: Pair<AccessibilityNodeInfo, String>? = null
            var containsMatch: Pair<AccessibilityNodeInfo, String>? = null
            var reverseMatch: Pair<AccessibilityNodeInfo, String>? = null

            for (node in candidates) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val label = text.ifEmpty { desc }
                if (label.isEmpty() || label.length > 26) continue

                if (PaymentGuardrail.inspectActionRisk(label).riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
                    continue
                }

                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.isEmpty || bounds.centerY() < screenH * 0.04f || bounds.centerY() > screenH * 0.96f) {
                    continue
                }

                val normText = text.replace(Regex("""\s+"""), "").lowercase()
                val normDesc = desc.replace(Regex("""\s+"""), "").lowercase()

                val isExact = (normText.isNotEmpty() && normText == normalizedTarget) ||
                    (normDesc.isNotEmpty() && normDesc == normalizedTarget)
                val isContains = (normText.isNotEmpty() && normText.contains(normalizedTarget)) ||
                    (normDesc.isNotEmpty() && normDesc.contains(normalizedTarget))
                val isReverse = (normText.length >= 2 && normalizedTarget.contains(normText)) ||
                    (normDesc.length >= 2 && normalizedTarget.contains(normDesc))

                val hasClickable = findClickableAncestor(node) != null
                if (isExact && (exactMatch == null || hasClickable)) {
                    exactMatch = node to label.take(24)
                    if (hasClickable) break
                } else if (isContains && containsMatch == null && (hasClickable || text.length <= 16)) {
                    containsMatch = node to label.take(24)
                } else if (isReverse && reverseMatch == null && hasClickable) {
                    reverseMatch = node to label.take(24)
                }
            }

            val chosen = exactMatch ?: containsMatch ?: reverseMatch
                ?: return false to "当前桌面页未找到「$rawTarget」快捷方式"

            val (bestNode, bestLabel) = chosen
            val clickable = findClickableAncestor(bestNode)
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true to "已点击桌面小程序「$bestLabel」"
            }

            val bounds = Rect()
            bestNode.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                val tapped = dispatchTap(bounds.exactCenterX(), bounds.exactCenterY())
                return if (tapped) {
                    true to "已模拟点击桌面小程序「$bestLabel」"
                } else {
                    false to "手势点击「$bestLabel」未成功"
                }
            }
            return false to "桌面图标「$bestLabel」暂不支持点击"
        } finally {
            candidates.forEach { node ->
                try {
                    if (node !== root) node.recycle()
                } catch (_: Throwable) {
                }
            }
            try {
                root.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (out.size >= 360) return
        out.add(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out)
        }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable && cur.isEnabled) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private suspend fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 55L))
            .build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        return dispatchGestureAwait(gesture)
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!accepted && cont.isActive) {
                cont.resume(false)
            }
        }
    }
}
