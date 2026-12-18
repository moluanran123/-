package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import com.example.model.InstalledAppEntry

sealed class RoutedAction {
    data class LaunchAndroidIntent(
        val intent: Intent,
        val description: String,
        val targetLabel: String
    ) : RoutedAction()

    data class ExecuteSandboxCommand(
        val command: String,
        val description: String
    ) : RoutedAction()

    data class RouteToVisionQa(
        val query: String,
        val openCamera: Boolean,
        val description: String
    ) : RoutedAction()

    enum class AccessibilityGestureType {
        NEXT_VIDEO,
        PREVIOUS_VIDEO,
        DOUBLE_TAP_LIKE,
        PLAY_PAUSE,
        OPEN_COMMENTS,
        FAVORITE_VIDEO,
        FOLLOW_AUTHOR,
        SCROLL_DOWN,
        SCROLL_UP,
        GLOBAL_BACK,
        GLOBAL_HOME,
        DISMISS_POPUP_OR_SKIP_AD,
        CLICK_TEXT_NODE,
        GUI_GROUNDING_TAP
    }

    data class ShortVideoControl(
        val command: String,
        val actionLabel: String,
        val description: String,
        val gestureType: AccessibilityGestureType = AccessibilityGestureType.NEXT_VIDEO,
        val targetText: String = ""
    ) : RoutedAction()

    data class UnmatchedLocal(
        val command: String,
        val suggestion: String
    ) : RoutedAction()
}

class FastIntentRouter(private val context: Context) {

    private val appAliases: Map<String, List<String>> = mapOf(
        "抖音" to listOf("douyin", "aweme", "抖音", "tiktok"),
        "快手" to listOf("kuaishou", "快手", "nebula"),
        "小红书" to listOf("xiaohongshu", "xhs", "小红书"),
        "哔哩哔哩" to listOf("bilibili", "b站", "哔哩哔哩", "tv.danmaku"),
        "相机" to listOf("camera", "相机", "拍照"),
        "设置" to listOf("settings", "设置", "系统设置"),
        "浏览器" to listOf("browser", "chrome", "浏览器", "via", "quark", "夸克"),
        "地图" to listOf("maps", "amap", "高德", "百度地图", "地图"),
        "微信" to listOf("wechat", "微信", "weixin", "mm"),
        "qq" to listOf("qq", "mobileqq", "tim"),
        "美团" to listOf("meituan", "美团"),
        "大众点评" to listOf("dianping", "大众点评", "点评"),
        "饿了么" to listOf("eleme", "饿了么"),
        "淘宝" to listOf("taobao", "淘宝"),
        "京东" to listOf("jingdong", "jd", "京东"),
        "拼多多" to listOf("pinduoduo", "pdd", "拼多多"),
        "网易云" to listOf("cloudmusic", "网易云", "网易云音乐"),
        "日历" to listOf("calendar", "日历"),
        "计算器" to listOf("calculator", "计算器"),
        "时钟" to listOf("clock", "时钟", "闹钟"),
        "相册" to listOf("gallery", "photos", "相册", "图库")
    )

    fun queryLaunchableApps(): List<InstalledAppEntry> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) null else InstalledAppEntry(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label }
    }

    fun route(rawCommand: String, installedApps: List<InstalledAppEntry>): RoutedAction {
        val cmd = NaturalCommandNormalizer.normalize(rawCommand).ifEmpty { rawCommand.trim() }
        val lower = cmd.lowercase()

        // 0. Short-video & cross-app accessibility gesture intents (order-sensitive)
        if (lower == "返回桌面" || lower == "回桌面" || lower == "回到桌面" || lower == "回到主页" || lower == "回主页") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "返回手机桌面",
                description = "无障碍全局返回桌面 (GLOBAL_ACTION_HOME)",
                gestureType = RoutedAction.AccessibilityGestureType.GLOBAL_HOME
            )
        }
        if (isVisualLocationQuestion(lower)) {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "视觉定位「$cmd」",
                description = "截屏并通过视觉模型定位目标位置后执行点击",
                gestureType = RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
                targetText = cmd
            )
        }
        if (lower == "跳过广告" || lower == "跳过" || lower == "关闭弹窗" || lower == "关弹窗" || lower == "关掉弹窗") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "跳过广告 / 关闭弹窗",
                description = "查找当前界面「跳过/关闭/我知道了」控件并安全点击",
                gestureType = RoutedAction.AccessibilityGestureType.DISMISS_POPUP_OR_SKIP_AD
            )
        }
        if (lower.contains("评论")) {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "打开评论区",
                description = "查找评论按钮（若无文字控件则自动截屏交由视觉模型定位）",
                gestureType = RoutedAction.AccessibilityGestureType.OPEN_COMMENTS,
                targetText = "评论"
            )
        }
        if (lower == "收藏" || lower == "收藏视频" || lower == "点收藏" || lower == "点击收藏" || lower == "点一下收藏") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "收藏当前内容",
                description = "查找并点击「收藏」按钮（未命中文字时自动转视觉定位）",
                gestureType = RoutedAction.AccessibilityGestureType.FAVORITE_VIDEO,
                targetText = "收藏"
            )
        }
        if (lower == "关注" || lower == "点关注" || lower == "关注作者" || lower == "点击关注" || lower == "点一下关注") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "关注当前作者",
                description = "查找并点击「关注」按钮（未命中文字时自动转视觉定位）",
                gestureType = RoutedAction.AccessibilityGestureType.FOLLOW_AUTHOR,
                targetText = "关注"
            )
        }
        if (lower == "返回" || lower == "后退" || lower == "返回上一页" || lower == "返回上一步") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "返回上一页",
                description = "无障碍全局返回 (GLOBAL_ACTION_BACK)",
                gestureType = RoutedAction.AccessibilityGestureType.GLOBAL_BACK
            )
        }
        if (lower.contains("往下翻") || lower.contains("向下翻") || lower == "下翻页" || lower == "下滑一屏") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "向下翻页滚动",
                description = "无障碍向上拖拽翻看下方内容",
                gestureType = RoutedAction.AccessibilityGestureType.SCROLL_DOWN
            )
        }
        if (lower.contains("往上翻") || lower.contains("向上翻") || lower == "上翻页") {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "向上翻页滚动",
                description = "无障碍向下拖拽翻看上方内容",
                gestureType = RoutedAction.AccessibilityGestureType.SCROLL_UP
            )
        }
        if (AntiInterferenceFilter.isShortVideoGestureCommand(cmd)) {
            val matchedGesture: Pair<String, RoutedAction.AccessibilityGestureType>? = when {
                lower.contains("下一个") || lower.contains("下一条") || lower.contains("下个视频") ||
                    lower.contains("滑走") || lower.contains("换一个") || lower == "上滑" || lower == "往下滑" ->
                    "上滑切换下一条视频" to RoutedAction.AccessibilityGestureType.NEXT_VIDEO
                lower.contains("上一个") || lower.contains("上一条") || lower.contains("上个视频") ||
                    lower.contains("往回滑") || lower == "下滑" ->
                    "下滑返回上一条视频" to RoutedAction.AccessibilityGestureType.PREVIOUS_VIDEO
                lower.contains("点赞") || lower.contains("双击") || lower.contains("赞一个") ||
                    lower.contains("给个赞") || lower.contains("红心") ->
                    "双击点赞当前视频" to RoutedAction.AccessibilityGestureType.DOUBLE_TAP_LIKE
                lower.contains("暂停") || lower.contains("继续播放") || lower.contains("继续看") ||
                    lower == "播放" || lower == "停一下" ->
                    "暂停/播放当前视频" to RoutedAction.AccessibilityGestureType.PLAY_PAUSE
                else -> null
            }
            if (matchedGesture != null) {
                return RoutedAction.ShortVideoControl(
                    command = cmd,
                    actionLabel = matchedGesture.first,
                    description = "通过无障碍服务执行「${matchedGesture.first}」手势（抖音/快手通用）",
                    gestureType = matchedGesture.second
                )
            }
        }

        // 1. Vision / Menu / Photo Q&A triggers (Tier 2)
        if (lower.contains("菜单") || lower.contains("最便宜") && !lower.contains("点") ||
            lower.contains("最贵") || lower.contains("拍照") || lower.contains("识别图片") ||
            lower.contains("看照片") || lower.contains("多少钱") || lower.contains("几块") ||
            lower.contains("元以下") || lower.contains("以内") ||
            lower.contains("menu") || lower.contains("ramen")
        ) {
            val shouldOpenCamera = lower.contains("拍照") && !lower.contains("菜单")
            return RoutedAction.RouteToVisionQa(
                query = cmd,
                openCamera = shouldOpenCamera,
                description = if (shouldOpenCamera) "唤醒本地相机并准备离线视觉 OCR" else "唤醒 Tier 2 本地视觉 OCR 菜单解析引擎"
            )
        }

        // 2. Sandbox interactive UI layout-tree triggers (Tier 1), including ordinal & repeat deictics
        if (lower.contains("沙盒") || lower.contains("点一份") || lower.contains("点单") ||
            lower.contains("加购") || lower.contains("筛选") || lower.contains("搜索拉面") ||
            (lower.contains("搜索") && (lower.contains("菜") || lower.contains("煎饺") || lower.contains("拉面"))) ||
            lower.contains("酱油") || lower.contains("豚骨") || lower.contains("黑蒜") ||
            lower.contains("煎饺") || lower.contains("乌龙") ||
            lower.contains("最便宜") || lower.contains("小食") ||
            lower.contains("重置") || lower.contains("清空") || lower.contains("删除") ||
            NaturalCommandNormalizer.parseOrdinalIndex(cmd) != null ||
            NaturalCommandNormalizer.isRepeatLastCommand(cmd)
        ) {
            return RoutedAction.ExecuteSandboxCommand(
                command = cmd,
                description = "直连内置餐厅沙盒布局树，零模型匹配节点点击（支持方位序号与上下文重复）"
            )
        }

        // 3. System action Intents (zero-permission or targeted <queries>)
        if (lower.startsWith("拨打") || lower.startsWith("打电话") || lower.contains("call ")) {
            val digits = cmd.filter { it.isDigit() || it == '+' }
            val uri = if (digits.isNotEmpty()) Uri.parse("tel:$digits") else Uri.parse("tel:")
            return RoutedAction.LaunchAndroidIntent(
                intent = Intent(Intent.ACTION_DIAL, uri),
                description = if (digits.isNotEmpty()) "调起系统拨号盘：$digits（需手动确认拨出）" else "打开系统拨号盘",
                targetLabel = "系统拨号"
            )
        }

        if (lower.contains("发短信") || lower.contains("发消息") || lower == "发送" || lower.startsWith("发送")) {
            val digits = cmd.filter { it.isDigit() || it == '+' }
            val uri = Uri.parse("smsto:$digits")
            return RoutedAction.LaunchAndroidIntent(
                intent = Intent(Intent.ACTION_SENDTO, uri),
                description = "已去除口语助词并完成高危确认后打开系统消息草稿界面（零短信读取权限）",
                targetLabel = "系统消息发送"
            )
        }

        if (lower.contains("设置") && (lower.contains("打开") || lower == "设置")) {
            val settingAction = when {
                lower.contains("wifi") || lower.contains("无线") -> Settings.ACTION_WIFI_SETTINGS
                lower.contains("蓝牙") || lower.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
                lower.contains("无障碍") -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            return RoutedAction.LaunchAndroidIntent(
                intent = Intent(settingAction),
                description = "直达系统设置页面 ($settingAction)",
                targetLabel = "系统设置"
            )
        }

        if (lower.contains("定闹钟") || lower.contains("设闹钟") || lower.contains("设个闹钟")) {
            val numbers = Regex("""\d+""").findAll(cmd).map { it.value.toIntOrNull() }.filterNotNull().toList()
            val hour = numbers.getOrNull(0)?.coerceIn(0, 23) ?: 8
            val minute = numbers.getOrNull(1)?.coerceIn(0, 59) ?: 0
            val alarmIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, "LocalPilot 语音闹钟")
            }
            return RoutedAction.LaunchAndroidIntent(
                intent = alarmIntent,
                description = "通过系统 Intent 设定 %02d:%02d 闹钟".format(hour, minute),
                targetLabel = "系统时钟"
            )
        }

        if (lower.contains("打开相机") || lower == "相机") {
            return RoutedAction.LaunchAndroidIntent(
                intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                description = "零模型秒开系统相机",
                targetLabel = "系统相机"
            )
        }

        if (lower.startsWith("搜索 ") || lower.startsWith("查一下") || lower.startsWith("百度")) {
            val query = cmd
                .removePrefix("搜索")
                .removePrefix("查一下")
                .removePrefix("百度")
                .trim()
                .ifEmpty { cmd }
            val url = "https://www.bing.com/search?q=${Uri.encode(query)}"
            return RoutedAction.LaunchAndroidIntent(
                intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)),
                description = "调起浏览器搜索「$query」",
                targetLabel = "系统浏览器"
            )
        }

        // 4. Match installed apps by direct label or alias (or detect vague deictic like "打开这个东西")
        if (lower.startsWith("打开") || lower.startsWith("启动") || lower.startsWith("open ")) {
            val targetName = cmd
                .removePrefix("打开")
                .removePrefix("启动")
                .removePrefix("open")
                .trim()
                .lowercase()

            if (NaturalCommandNormalizer.isVagueDeicticTarget(targetName)) {
                return RoutedAction.UnmatchedLocal(
                    command = cmd,
                    suggestion = "已去除语气助词为「$cmd」，但「$targetName」指代不明确。没有屏幕上下文/无障碍焦点时无法猜出你想打开哪个物体；请直接说应用名（如「帮我打开抖音呀」），或切到「视觉问答」拍照让我看你指的是什么。"
                )
            }

            if (targetName.isNotEmpty()) {
                val matchedApp = findBestMatchingApp(targetName, installedApps)
                if (matchedApp != null) {
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(matchedApp.packageName)
                    if (launchIntent != null) {
                        return RoutedAction.LaunchAndroidIntent(
                            intent = launchIntent,
                            description = "口语清洗后零模型直达：${matchedApp.label} (${matchedApp.packageName})",
                            targetLabel = matchedApp.label
                        )
                    }
                }
                if (isVisualSpatialTarget(targetName)) {
                    return RoutedAction.ShortVideoControl(
                        command = cmd,
                        actionLabel = "视觉定位点击「$targetName」",
                        description = "截屏并通过视觉模型定位「$targetName」坐标后无障碍点击",
                        gestureType = RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
                        targetText = cmd
                    )
                }
            }
        }

        if (NaturalCommandNormalizer.isVagueDeicticTarget(cmd)) {
            return RoutedAction.UnmatchedLocal(
                command = cmd,
                suggestion = "检测到模糊指代「$cmd」，缺少当前屏幕视觉或焦点对象。请说出具体对象，或使用「视觉问答」拍照识别。"
            )
        }

        // 5. Cross-app node click or visual GUI grounding ("点击右上角的叉号" / "点击搜索" / "关闭右上角弹窗")
        if (lower.startsWith("点击") || lower.startsWith("点一下") || lower.startsWith("按一下") ||
            lower.startsWith("点掉") || lower.startsWith("关掉") || lower.startsWith("关闭")
        ) {
            val nodeTarget = cmd
                .removePrefix("点一下")
                .removePrefix("按一下")
                .removePrefix("点击")
                .removePrefix("点掉")
                .removePrefix("关掉")
                .removePrefix("关闭")
                .trim()
            if (nodeTarget.isNotEmpty() && !NaturalCommandNormalizer.isVagueDeicticTarget(nodeTarget)) {
                val useVisualGrounding = isVisualSpatialTarget(nodeTarget)
                return RoutedAction.ShortVideoControl(
                    command = cmd,
                    actionLabel = if (useVisualGrounding) "视觉定位点击「$nodeTarget」" else "点击「$nodeTarget」",
                    description = if (useVisualGrounding) {
                        "截屏并通过视觉模型定位「$nodeTarget」坐标后无障碍点击"
                    } else {
                        "跨应用无障碍查找「$nodeTarget」（未命中文字控件时自动转视觉识图定位）"
                    },
                    gestureType = if (useVisualGrounding) {
                        RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP
                    } else {
                        RoutedAction.AccessibilityGestureType.CLICK_TEXT_NODE
                    },
                    targetText = nodeTarget
                )
            }
        }

        if (isVisualSpatialTarget(lower)) {
            return RoutedAction.ShortVideoControl(
                command = cmd,
                actionLabel = "视觉定位点击「$cmd」",
                description = "截屏并通过视觉模型定位「$cmd」坐标后无障碍点击",
                gestureType = RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
                targetText = cmd
            )
        }

        return RoutedAction.UnmatchedLocal(
            command = cmd,
            suggestion = "口语归一化结果：「$cmd」。未匹配到系统 Intent 或沙盒节点，请尝试「帮我打开抖音呀」「下一个」「点赞」「筛选拉面然后点第二个」。"
        )
    }

    private fun isVisualLocationQuestion(lower: String): Boolean {
        if (lower.contains("菜单") || lower.contains("拉面") || lower.contains("沙盒")) return false
        val locationMarkers = listOf("在哪", "哪里", "哪个位置", "点哪里", "怎么点", "帮我找")
        return locationMarkers.any { lower.contains(it) }
    }

    private fun isVisualSpatialTarget(text: String): Boolean {
        val lower = text.lowercase()
        val visualKeywords = listOf(
            "右上角", "左上角", "右下角", "左下角", "中间", "顶部", "底部", "旁边", "侧边",
            "叉号", "小叉", "叉掉", "图标", "头像", "按钮", "弹窗", "红心", "爱心",
            "购物车", "加号", "减号", "箭头", "三点", "坐标", "定位", "那个",
            "在哪", "哪里"
        )
        return visualKeywords.any { lower.contains(it) }
    }

    private fun findBestMatchingApp(target: String, installedApps: List<InstalledAppEntry>): InstalledAppEntry? {
        installedApps.firstOrNull {
            it.label.lowercase() == target || it.label.lowercase().contains(target) || target.contains(it.label.lowercase())
        }?.let { return it }

        val aliasEntry = appAliases.entries.firstOrNull { (key, synonyms) ->
            target.contains(key) || synonyms.any { target.contains(it) }
        }
        if (aliasEntry != null) {
            val keywords = listOf(aliasEntry.key) + aliasEntry.value
            return installedApps.firstOrNull { app ->
                val lbl = app.label.lowercase()
                val pkg = app.packageName.lowercase()
                keywords.any { kw -> lbl.contains(kw) || pkg.contains(kw) }
            }
        }
        return null
    }
}
