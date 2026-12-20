package com.example.accessibility

import com.example.engine.CloudGuiGroundingResult
import com.example.engine.CloudLlmPlanner
import com.example.engine.PaymentGuardrail
import com.example.engine.RoutedAction
import com.example.overlay.FloatingPilotBridge
import kotlinx.coroutines.delay
import kotlin.math.abs

data class AccessibilityExecutionOutcome(
    val success: Boolean,
    val detail: String,
    val usedVisionGrounding: Boolean = false,
    val usedCacheHit: Boolean = false,
    val learnedNewCoord: Boolean = false,
    val screenChangedVerified: Boolean = false,
    val cloudMs: Long = 0L,
    val modelUsed: String = "",
    val serviceUnavailable: Boolean = false
)

object AccessibilityExecutor {

    private const val VERIFY_WAIT_MS = 380L
    private const val SCREENSHOT_RETRY_WAIT_MS = 650L

    suspend fun execute(
        action: RoutedAction.ShortVideoControl,
        cloudPlanner: CloudLlmPlanner = CloudLlmPlanner(),
        beforeScreenshot: (suspend () -> Unit)? = null,
        afterScreenshot: (() -> Unit)? = null,
        onShowReticle: (suspend (px: Float, py: Float, label: String, fromCache: Boolean) -> Unit)? = null
    ): AccessibilityExecutionOutcome {
        if (PaymentGuardrail.inspectActionRisk(action.command).riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
            return AccessibilityExecutionOutcome(
                success = false,
                detail = "安全围栏拦截：禁止通过无障碍执行资金或支付相关操作"
            )
        }

        val service = PilotAccessibilityService.instance
            ?: return AccessibilityExecutionOutcome(
                success = false,
                detail = "未开启无障碍服务：请在系统设置 → 无障碍 → 已下载的应用中开启「LocalPilot 跨应用智控无障碍」",
                serviceUnavailable = true
            )

        return when (action.gestureType) {
            RoutedAction.AccessibilityGestureType.NEXT_VIDEO -> {
                val ok = service.swipeNextVideo()
                AccessibilityExecutionOutcome(ok, if (ok) "已上滑切换下一条视频" else "上滑手势被系统中断")
            }

            RoutedAction.AccessibilityGestureType.PREVIOUS_VIDEO -> {
                val ok = service.swipePreviousVideo()
                AccessibilityExecutionOutcome(ok, if (ok) "已下滑返回上一条视频" else "下滑手势被系统中断")
            }

            RoutedAction.AccessibilityGestureType.DOUBLE_TAP_LIKE -> {
                val ok = service.doubleTapLike()
                AccessibilityExecutionOutcome(ok, if (ok) "已双击屏幕点赞" else "双击点赞手势未成功")
            }

            RoutedAction.AccessibilityGestureType.PLAY_PAUSE -> {
                val ok = service.tapCenterPlayPause()
                AccessibilityExecutionOutcome(ok, if (ok) "已点击屏幕切换暂停/播放" else "暂停/播放点击未成功")
            }

            RoutedAction.AccessibilityGestureType.SCROLL_DOWN -> {
                val ok = service.scrollDownPage()
                AccessibilityExecutionOutcome(ok, if (ok) "已向下翻页滚动" else "向下滚动手势未成功")
            }

            RoutedAction.AccessibilityGestureType.SCROLL_UP -> {
                val ok = service.scrollUpPage()
                AccessibilityExecutionOutcome(ok, if (ok) "已向上翻页滚动" else "向上滚动手势未成功")
            }

            RoutedAction.AccessibilityGestureType.GLOBAL_BACK -> {
                val ok = service.performBack()
                AccessibilityExecutionOutcome(ok, if (ok) "已执行系统返回上一页" else "全局返回执行失败")
            }

            RoutedAction.AccessibilityGestureType.GLOBAL_HOME -> {
                val ok = service.performHome()
                AccessibilityExecutionOutcome(ok, if (ok) "已返回手机桌面" else "返回桌面执行失败")
            }

            RoutedAction.AccessibilityGestureType.OPEN_COMMENTS -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("评论", "写评论"),
                    targetKey = action.targetText.ifBlank { action.command },
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }

            RoutedAction.AccessibilityGestureType.FAVORITE_VIDEO -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("收藏", "已收藏"),
                    targetKey = action.targetText.ifBlank { action.command },
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }

            RoutedAction.AccessibilityGestureType.FOLLOW_AUTHOR -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("关注"),
                    targetKey = action.targetText.ifBlank { action.command },
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }

            RoutedAction.AccessibilityGestureType.DISMISS_POPUP_OR_SKIP_AD -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("跳过广告", "跳过", "关闭", "我知道了", "暂不", "以后再说"),
                    targetKey = action.command,
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }

            RoutedAction.AccessibilityGestureType.CLICK_TEXT_NODE -> {
                val target = action.targetText.trim()
                if (target.isEmpty()) {
                    AccessibilityExecutionOutcome(false, "未指定要点击的按钮文字")
                } else {
                    clickNodeWithVisionFallback(
                        service = service,
                        keywords = listOf(target),
                        targetKey = target,
                        fallbackInstruction = action.command,
                        cloudPlanner = cloudPlanner,
                        beforeScreenshot = beforeScreenshot,
                        afterScreenshot = afterScreenshot,
                        onShowReticle = onShowReticle
                    )
                }
            }

            RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP -> {
                executeCachedOrLiveGuiTap(
                    service = service,
                    targetKey = action.targetText.ifBlank { action.command },
                    instruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }

            RoutedAction.AccessibilityGestureType.OPEN_HOME_SHORTCUT -> {
                executeOpenHomeShortcut(
                    service = service,
                    targetName = action.targetText.ifBlank { action.command },
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot,
                    onShowReticle = onShowReticle
                )
            }
        }
    }

    private suspend fun executeOpenHomeShortcut(
        service: PilotAccessibilityService,
        targetName: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?,
        onShowReticle: (suspend (px: Float, py: Float, label: String, fromCache: Boolean) -> Unit)?
    ): AccessibilityExecutionOutcome {
        val target = targetName.trim()
        if (target.isEmpty()) {
            return AccessibilityExecutionOutcome(false, "未指定要打开的桌面微信小程序名称")
        }

        val initialPkg = service.activePackageName()
        if (!service.performHome()) {
            return AccessibilityExecutionOutcome(false, "无法执行返回桌面动作")
        }
        delay(600L)
        var homePkg = service.activePackageName()
        if (!service.isLikelyLauncherPackage(homePkg) && homePkg == initialPkg) {
            delay(350L)
            homePkg = service.activePackageName()
        }

        // 1. Check the landing Home page first (0 tokens)
        val (landingOk, landingMsg) = service.clickLauncherShortcut(target)
        if (landingOk) {
            return AccessibilityExecutionOutcome(
                success = true,
                detail = "已回到桌面并打开：$landingMsg（0 Token）"
            )
        }

        // 2. Press HOME a second time to jump to ColorOS/Android's default main Home page (首页)
        val beforeSecondHome = service.captureWindowTreeSnapshot()
        if (service.performHome()) {
            delay(480L)
            val afterSecondHome = service.captureWindowTreeSnapshot()
            if (homePkg.isBlank() && afterSecondHome != null) {
                homePkg = afterSecondHome.packageName
            }
            val changedToMainHome = afterSecondHome != null && beforeSecondHome != null &&
                (afterSecondHome.nodeCount != beforeSecondHome.nodeCount ||
                    afterSecondHome.textSignatureHash != beforeSecondHome.textSignatureHash)
            if (changedToMainHome) {
                val (mainOk, mainMsg) = service.clickLauncherShortcut(target)
                if (mainOk) {
                    return AccessibilityExecutionOutcome(
                        success = true,
                        detail = "已切换至首页并打开：$mainMsg（0 Token）"
                    )
                }
            }
        }

        // 3. Swipe across launcher pages to the right (up to 3 pages)
        var prevSnapshot = service.captureWindowTreeSnapshot()
        for (page in 1..3) {
            if (!service.swipeLauncherNextPage()) break
            delay(460L)
            val curPkg = service.activePackageName()
            if (homePkg.isNotBlank() && curPkg.isNotBlank() && curPkg != homePkg &&
                !service.isLikelyLauncherPackage(curPkg)
            ) {
                break
            }
            val curSnap = service.captureWindowTreeSnapshot()
            if (prevSnapshot != null && curSnap != null &&
                curSnap.nodeCount == prevSnapshot.nodeCount &&
                curSnap.textSignatureHash == prevSnapshot.textSignatureHash
            ) {
                break // Reached rightmost page
            }
            prevSnapshot = curSnap
            val (ok, msg) = service.clickLauncherShortcut(target)
            if (ok) {
                return AccessibilityExecutionOutcome(
                    success = true,
                    detail = "向右翻第 $page 页找到并打开：$msg（0 Token）"
                )
            }
        }

        // 4. Jump back to main Home page and swipe left (up to 2 pages), guarding against ColorOS 负一屏
        service.performHome()
        delay(480L)
        prevSnapshot = service.captureWindowTreeSnapshot()
        for (page in 1..2) {
            if (!service.swipeLauncherPrevPage()) break
            delay(460L)
            val curPkg = service.activePackageName()
            if (homePkg.isNotBlank() && curPkg.isNotBlank() && curPkg != homePkg) {
                // Left the launcher (likely entered 负一屏 / 速览), bail back home safely
                service.performHome()
                delay(420L)
                break
            }
            val curSnap = service.captureWindowTreeSnapshot()
            if (prevSnapshot != null && curSnap != null &&
                curSnap.nodeCount == prevSnapshot.nodeCount &&
                curSnap.textSignatureHash == prevSnapshot.textSignatureHash
            ) {
                break
            }
            prevSnapshot = curSnap
            val (ok, msg) = service.clickLauncherShortcut(target)
            if (ok) {
                return AccessibilityExecutionOutcome(
                    success = true,
                    detail = "向左翻第 $page 页找到并打开：$msg（0 Token）"
                )
            }
        }

        // 5. Return to default Home page and fall back to VisualCoordCache / Cloud VLM icon grounding
        service.performHome()
        delay(480L)
        val fallback = executeCachedOrLiveGuiTap(
            service = service,
            targetKey = "桌面小程序_$target",
            instruction = "请找到手机桌面首页上名为「$target」的微信小程序快捷方式图标（注意点击图标本体或文字上方）",
            cloudPlanner = cloudPlanner,
            beforeScreenshot = beforeScreenshot,
            afterScreenshot = afterScreenshot,
            onShowReticle = onShowReticle,
            missHint = "跨页文字节点未找到「$target」"
        )
        return if (fallback.success) {
            fallback
        } else {
            AccessibilityExecutionOutcome(
                success = false,
                detail = "已在桌面首页及相邻页未找到「$target」快捷方式。请确认已从微信「添加到桌面」且放在桌面页面（非折叠文件夹内）。${fallback.detail}",
                usedVisionGrounding = fallback.usedVisionGrounding,
                cloudMs = fallback.cloudMs,
                modelUsed = fallback.modelUsed
            )
        }
    }

    private suspend fun clickNodeWithVisionFallback(
        service: PilotAccessibilityService,
        keywords: List<String>,
        targetKey: String,
        fallbackInstruction: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?,
        onShowReticle: (suspend (px: Float, py: Float, label: String, fromCache: Boolean) -> Unit)?
    ): AccessibilityExecutionOutcome {
        val (nodeOk, nodeMsg) = service.clickNodeMatchingAny(keywords)
        if (nodeOk) {
            return AccessibilityExecutionOutcome(success = true, detail = nodeMsg)
        }
        return executeCachedOrLiveGuiTap(
            service = service,
            targetKey = targetKey,
            instruction = fallbackInstruction,
            cloudPlanner = cloudPlanner,
            beforeScreenshot = beforeScreenshot,
            afterScreenshot = afterScreenshot,
            onShowReticle = onShowReticle,
            missHint = nodeMsg
        )
    }

    private suspend fun executeCachedOrLiveGuiTap(
        service: PilotAccessibilityService,
        targetKey: String,
        instruction: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?,
        onShowReticle: (suspend (px: Float, py: Float, label: String, fromCache: Boolean) -> Unit)?,
        missHint: String? = null
    ): AccessibilityExecutionOutcome {
        val ctx = service.applicationContext
        val fgPackage = service.activePackageName()
        var staleCacheInvalidated = false

        // 1. Try zero-token per-app visual coordinate memory first (OpenSkydive-style cache + screen_changed check)
        if (fgPackage.isNotBlank()) {
            val cached = VisualCoordCache.lookup(ctx, fgPackage, targetKey)
            if (cached != null) {
                val beforeAx = service.captureWindowTreeSnapshot()
                val (px, py) = service.normalizedToPixels(cached.normX, cached.normY)
                onShowReticle?.invoke(px, py, "记忆直点 · ${cached.displayLabel}", true)
                val tapped = service.tapNormalized(cached.normX, cached.normY)
                if (tapped) {
                    val axChanged = verifyAxTreeChanged(service, beforeAx)
                    if (axChanged == true) {
                        VisualCoordCache.recordVerified(
                            context = ctx,
                            packageName = fgPackage,
                            rawTarget = targetKey,
                            normX = cached.normX,
                            normY = cached.normY,
                            modelUsed = cached.modelUsed
                        )
                        return AccessibilityExecutionOutcome(
                            success = true,
                            detail = "本地记忆命中（0 Token）已点击「${cached.displayLabel}」(${cached.normX}, ${cached.normY}) · 节点变化校验通过",
                            usedCacheHit = true,
                            screenChangedVerified = true,
                            modelUsed = "local-cache"
                        )
                    }
                    // If AX tree didn't change, verify visually only if cloud VLM fallback is available to re-learn
                    if (FloatingPilotBridge.canUseGuiGrounding()) {
                        VisualCoordCache.invalidate(ctx, fgPackage, targetKey)
                        staleCacheInvalidated = true
                    } else {
                        return AccessibilityExecutionOutcome(
                            success = true,
                            detail = "本地记忆命中（0 Token）已点击「${cached.displayLabel}」(${cached.normX}, ${cached.normY})（未配置视觉密钥，保留缓存）",
                            usedCacheHit = true,
                            screenChangedVerified = false,
                            modelUsed = "local-cache"
                        )
                    }
                }
            }
        }

        // 2. Fallback to live screenshot + Cloud VLM when cache missed or invalidated
        if (!FloatingPilotBridge.canUseGuiGrounding()) {
            val hintKeywords = buildList {
                val lower = instruction.lowercase()
                if (lower.contains("叉") || lower.contains("关")) {
                    add("关闭")
                    add("退出")
                    add("取消")
                }
                if (lower.contains("跳过")) add("跳过")
            }
            if (hintKeywords.isNotEmpty()) {
                val (ok, msg) = service.clickNodeMatchingAny(hintKeywords)
                if (ok) {
                    return AccessibilityExecutionOutcome(true, msg)
                }
            }
            val prefix = if (!missHint.isNullOrBlank()) "$missHint；" else ""
            return AccessibilityExecutionOutcome(
                success = false,
                detail = "${prefix}未检测到视觉定位 API Key，请在主控台「GUI 视觉定位」填入密钥并保存"
            )
        }

        return executeLiveGuiGroundingTap(
            service = service,
            fgPackage = fgPackage,
            targetKey = targetKey,
            instruction = instruction,
            cloudPlanner = cloudPlanner,
            beforeScreenshot = beforeScreenshot,
            afterScreenshot = afterScreenshot,
            onShowReticle = onShowReticle,
            staleCacheInvalidated = staleCacheInvalidated
        )
    }

    private suspend fun executeLiveGuiGroundingTap(
        service: PilotAccessibilityService,
        fgPackage: String,
        targetKey: String,
        instruction: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?,
        onShowReticle: (suspend (px: Float, py: Float, label: String, fromCache: Boolean) -> Unit)?,
        staleCacheInvalidated: Boolean
    ): AccessibilityExecutionOutcome {
        val beforeAx = service.captureWindowTreeSnapshot()
        beforeScreenshot?.invoke()
        val beforeBitmap = try {
            service.captureScreenBitmap()
        } finally {
            afterScreenshot?.invoke()
        } ?: return AccessibilityExecutionOutcome(
            success = false,
            detail = "无障碍截屏失败（需 Android 11+ 且目标页面未开启隐私防截屏）",
            usedVisionGrounding = true
        )

        val beforeSig = try {
            ScreenChangeVerifier.computeSignature(beforeBitmap)
        } catch (_: Throwable) {
            null
        }

        try {
            val result = cloudPlanner.locateGuiElement(
                bitmap = beforeBitmap,
                instruction = instruction,
                baseUrl = FloatingPilotBridge.guiBaseUrl.value,
                apiKey = FloatingPilotBridge.currentGuiApiKey(),
                modelName = FloatingPilotBridge.guiModelName.value,
                privacyRedactionEnabled = FloatingPilotBridge.privacyRedactionEnabled.value
            )
            return when (result) {
                is CloudGuiGroundingResult.Success -> {
                    val (px, py) = service.normalizedToPixels(result.target.normX, result.target.normY)
                    onShowReticle?.invoke(px, py, "${result.modelUsed} 定位", false)
                    val tapped = service.tapNormalized(result.target.normX, result.target.normY)
                    if (!tapped) {
                        return AccessibilityExecutionOutcome(
                            success = false,
                            detail = "视觉模型已定位 (${result.target.normX}, ${result.target.normY})，但系统无障碍点击未成功",
                            usedVisionGrounding = true,
                            cloudMs = result.latencyMs,
                            modelUsed = result.modelUsed
                        )
                    }

                    // Verify click effect locally (ax_changed first -> optional screen_changed bitmap diff)
                    val axChanged = verifyAxTreeChanged(service, beforeAx)
                    var visualChanged: Boolean? = null
                    if (axChanged != true && beforeSig != null) {
                        visualChanged = verifyVisualDiffChanged(service, beforeSig, beforeScreenshot, afterScreenshot)
                    }
                    val verifiedChanged = (axChanged == true) || (visualChanged == true)
                    val shouldLearn = fgPackage.isNotBlank() && (verifiedChanged || (axChanged == null && visualChanged == null))
                    if (shouldLearn) {
                        VisualCoordCache.recordVerified(
                            context = service.applicationContext,
                            packageName = fgPackage,
                            rawTarget = targetKey,
                            normX = result.target.normX,
                            normY = result.target.normY,
                            modelUsed = result.modelUsed
                        )
                    }

                    val coordText = "(${result.target.normX}, ${result.target.normY})"
                    val statusTag = buildString {
                        if (staleCacheInvalidated) append(" · 旧坐标已刷新")
                        when {
                            verifiedChanged -> append(" · 校验生效并已记忆(下次0 Token)")
                            shouldLearn -> append(" · 已写入本地记忆")
                            else -> append(" · 画面未明显变化")
                        }
                    }
                    AccessibilityExecutionOutcome(
                        success = true,
                        detail = "视觉定位(${result.modelUsed}) 已点击 $coordText：${result.explanation}$statusTag",
                        usedVisionGrounding = true,
                        learnedNewCoord = shouldLearn,
                        screenChangedVerified = verifiedChanged,
                        cloudMs = result.latencyMs,
                        modelUsed = result.modelUsed
                    )
                }

                is CloudGuiGroundingResult.BlockedByPrivacy -> {
                    AccessibilityExecutionOutcome(
                        success = false,
                        detail = "本地隐私拦截：${result.reason}",
                        usedVisionGrounding = true
                    )
                }

                is CloudGuiGroundingResult.Failure -> {
                    AccessibilityExecutionOutcome(
                        success = false,
                        detail = "视觉定位失败：${result.reason}",
                        usedVisionGrounding = true,
                        cloudMs = result.latencyMs
                    )
                }
            }
        } finally {
            if (!beforeBitmap.isRecycled) {
                beforeBitmap.recycle()
            }
        }
    }

    private suspend fun verifyAxTreeChanged(
        service: PilotAccessibilityService,
        beforeAx: PilotAccessibilityService.WindowTreeSnapshot?
    ): Boolean? {
        delay(VERIFY_WAIT_MS)
        val afterAx = service.captureWindowTreeSnapshot() ?: return null
        if (beforeAx == null) return null
        if (afterAx.packageName != beforeAx.packageName) return true
        if (abs(afterAx.nodeCount - beforeAx.nodeCount) >= 2) return true
        return afterAx.textSignatureHash != beforeAx.textSignatureHash
    }

    private suspend fun verifyVisualDiffChanged(
        service: PilotAccessibilityService,
        beforeSig: ScreenSignature,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?
    ): Boolean? {
        delay(SCREENSHOT_RETRY_WAIT_MS)
        beforeScreenshot?.invoke()
        val afterBmp = try {
            service.captureScreenBitmap()
        } finally {
            afterScreenshot?.invoke()
        } ?: return null
        return try {
            val afterSig = ScreenChangeVerifier.computeSignature(afterBmp)
            ScreenChangeVerifier.compareSignatures(beforeSig, afterSig).changed
        } catch (_: Throwable) {
            null
        } finally {
            if (!afterBmp.isRecycled) {
                afterBmp.recycle()
            }
        }
    }
}
