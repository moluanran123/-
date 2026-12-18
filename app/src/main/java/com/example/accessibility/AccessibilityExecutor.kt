package com.example.accessibility

import com.example.engine.FastIntentRouter
import com.example.engine.PaymentGuardrail
import com.example.engine.RoutedAction

object AccessibilityExecutor {

    suspend fun execute(action: RoutedAction.ShortVideoControl): Pair<Boolean, String> {
        if (PaymentGuardrail.inspectActionRisk(action.command).riskLevel == PaymentGuardrail.RiskLevel.HARD_BLOCKED) {
            return false to "安全围栏拦截：禁止通过无障碍执行资金或支付相关操作"
        }

        val service = PilotAccessibilityService.instance
            ?: return false to "未开启无障碍服务：请在系统设置 → 无障碍 → 已下载的应用中开启「LocalPilot 跨应用智控无障碍」"

        return when (action.gestureType) {
            RoutedAction.AccessibilityGestureType.NEXT_VIDEO -> {
                val ok = service.swipeNextVideo()
                ok to if (ok) "已上滑切换下一条视频" else "上滑手势被系统中断"
            }

            RoutedAction.AccessibilityGestureType.PREVIOUS_VIDEO -> {
                val ok = service.swipePreviousVideo()
                ok to if (ok) "已下滑返回上一条视频" else "下滑手势被系统中断"
            }

            RoutedAction.AccessibilityGestureType.DOUBLE_TAP_LIKE -> {
                val ok = service.doubleTapLike()
                ok to if (ok) "已双击屏幕点赞" else "双击点赞手势未成功"
            }

            RoutedAction.AccessibilityGestureType.PLAY_PAUSE -> {
                val ok = service.tapCenterPlayPause()
                ok to if (ok) "已点击屏幕切换暂停/播放" else "暂停/播放点击未成功"
            }

            RoutedAction.AccessibilityGestureType.SCROLL_DOWN -> {
                val ok = service.scrollDownPage()
                ok to if (ok) "已向下翻页滚动" else "向下滚动手势未成功"
            }

            RoutedAction.AccessibilityGestureType.SCROLL_UP -> {
                val ok = service.scrollUpPage()
                ok to if (ok) "已向上翻页滚动" else "向上滚动手势未成功"
            }

            RoutedAction.AccessibilityGestureType.GLOBAL_BACK -> {
                val ok = service.performBack()
                ok to if (ok) "已执行系统返回上一页" else "全局返回执行失败"
            }

            RoutedAction.AccessibilityGestureType.GLOBAL_HOME -> {
                val ok = service.performHome()
                ok to if (ok) "已返回手机桌面" else "返回桌面执行失败"
            }

            RoutedAction.AccessibilityGestureType.OPEN_COMMENTS -> {
                service.clickNodeMatchingAny(listOf("评论", "写评论"))
            }

            RoutedAction.AccessibilityGestureType.FAVORITE_VIDEO -> {
                service.clickNodeMatchingAny(listOf("收藏", "已收藏"))
            }

            RoutedAction.AccessibilityGestureType.FOLLOW_AUTHOR -> {
                service.clickNodeMatchingAny(listOf("关注"))
            }

            RoutedAction.AccessibilityGestureType.DISMISS_POPUP_OR_SKIP_AD -> {
                service.clickNodeMatchingAny(
                    listOf("跳过广告", "跳过", "关闭", "我知道了", "暂不", "以后再说")
                )
            }

            RoutedAction.AccessibilityGestureType.CLICK_TEXT_NODE -> {
                val target = action.targetText.trim()
                if (target.isEmpty()) {
                    false to "未指定要点击的按钮文字"
                } else {
                    service.clickNodeMatchingAny(listOf(target))
                }
            }
        }
    }
}
