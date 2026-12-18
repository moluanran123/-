package com.example.accessibility

import com.example.engine.CloudGuiGroundingResult
import com.example.engine.CloudLlmPlanner
import com.example.engine.PaymentGuardrail
import com.example.engine.RoutedAction
import com.example.overlay.FloatingPilotBridge

data class AccessibilityExecutionOutcome(
    val success: Boolean,
    val detail: String,
    val usedVisionGrounding: Boolean = false,
    val cloudMs: Long = 0L,
    val modelUsed: String = "",
    val serviceUnavailable: Boolean = false
)

object AccessibilityExecutor {

    suspend fun execute(
        action: RoutedAction.ShortVideoControl,
        cloudPlanner: CloudLlmPlanner = CloudLlmPlanner(),
        beforeScreenshot: (suspend () -> Unit)? = null,
        afterScreenshot: (() -> Unit)? = null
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
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot
                )
            }

            RoutedAction.AccessibilityGestureType.FAVORITE_VIDEO -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("收藏", "已收藏"),
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot
                )
            }

            RoutedAction.AccessibilityGestureType.FOLLOW_AUTHOR -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("关注"),
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot
                )
            }

            RoutedAction.AccessibilityGestureType.DISMISS_POPUP_OR_SKIP_AD -> {
                clickNodeWithVisionFallback(
                    service = service,
                    keywords = listOf("跳过广告", "跳过", "关闭", "我知道了", "暂不", "以后再说"),
                    fallbackInstruction = action.command,
                    cloudPlanner = cloudPlanner,
                    beforeScreenshot = beforeScreenshot,
                    afterScreenshot = afterScreenshot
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
                        fallbackInstruction = action.command,
                        cloudPlanner = cloudPlanner,
                        beforeScreenshot = beforeScreenshot,
                        afterScreenshot = afterScreenshot
                    )
                }
            }

            RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP -> {
                if (FloatingPilotBridge.canUseGuiGrounding()) {
                    executeGuiGroundingTap(
                        service = service,
                        instruction = action.command,
                        cloudPlanner = cloudPlanner,
                        beforeScreenshot = beforeScreenshot,
                        afterScreenshot = afterScreenshot
                    )
                } else {
                    // Fallback to basic close/skip accessibility node hints if user hasn't saved a vision key yet
                    val hintKeywords = buildList {
                        val lower = action.command.lowercase()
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
                    AccessibilityExecutionOutcome(
                        success = false,
                        detail = "未检测到视觉定位 API Key：请在主控台「云端极速 API 兜底 → GUI 视觉定位」填入智谱/硅基密钥并点击「保存 GUI 视觉配置」"
                    )
                }
            }
        }
    }

    private suspend fun clickNodeWithVisionFallback(
        service: PilotAccessibilityService,
        keywords: List<String>,
        fallbackInstruction: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?
    ): AccessibilityExecutionOutcome {
        val (nodeOk, nodeMsg) = service.clickNodeMatchingAny(keywords)
        if (nodeOk) {
            return AccessibilityExecutionOutcome(success = true, detail = nodeMsg)
        }
        if (FloatingPilotBridge.canUseGuiGrounding()) {
            return executeGuiGroundingTap(
                service = service,
                instruction = fallbackInstruction,
                cloudPlanner = cloudPlanner,
                beforeScreenshot = beforeScreenshot,
                afterScreenshot = afterScreenshot
            )
        }
        return AccessibilityExecutionOutcome(
            success = false,
            detail = "$nodeMsg（未配置视觉模型密钥时仅能匹配带文字的无障碍控件）"
        )
    }

    private suspend fun executeGuiGroundingTap(
        service: PilotAccessibilityService,
        instruction: String,
        cloudPlanner: CloudLlmPlanner,
        beforeScreenshot: (suspend () -> Unit)?,
        afterScreenshot: (() -> Unit)?
    ): AccessibilityExecutionOutcome {
        beforeScreenshot?.invoke()
        val bitmap = try {
            service.captureScreenBitmap()
        } finally {
            afterScreenshot?.invoke()
        } ?: return AccessibilityExecutionOutcome(
            success = false,
            detail = "无障碍截屏失败（需 Android 11+ 且目标页面未开启隐私防截屏）",
            usedVisionGrounding = true
        )

        try {
            val result = cloudPlanner.locateGuiElement(
                bitmap = bitmap,
                instruction = instruction,
                baseUrl = FloatingPilotBridge.guiBaseUrl.value,
                apiKey = FloatingPilotBridge.currentGuiApiKey(),
                modelName = FloatingPilotBridge.guiModelName.value,
                privacyRedactionEnabled = FloatingPilotBridge.privacyRedactionEnabled.value
            )
            return when (result) {
                is CloudGuiGroundingResult.Success -> {
                    val tapped = service.tapNormalized(result.target.normX, result.target.normY)
                    val coordText = "(${result.target.normX}, ${result.target.normY})"
                    AccessibilityExecutionOutcome(
                        success = tapped,
                        detail = if (tapped) {
                            "视觉定位(${result.modelUsed}) 已点击 $coordText：${result.explanation}"
                        } else {
                            "视觉模型已定位 $coordText，但系统无障碍点击未成功"
                        },
                        usedVisionGrounding = true,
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
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}
