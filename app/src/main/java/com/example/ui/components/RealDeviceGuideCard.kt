package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
fun RealDeviceGuideCard(
    hasAudioPermission: Boolean,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    hasAccessibilityPermission: Boolean,
    hasCloudKey: Boolean,
    onDeviceSttSupported: Boolean,
    onRequestAudioPermission: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppSettingsForBattery: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    val readyCount = listOf(
        hasAudioPermission,
        hasOverlayPermission,
        hasNotificationPermission,
        hasAccessibilityPermission
    ).count { it }
    val allCoreReady = readyCount == 4

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            1.dp,
            if (allCoreReady) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.HelpOutline,
                        contentDescription = null,
                        tint = if (allCoreReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                    )
                    Column {
                        Text(
                            text = "真机上手指南 & 环境自检",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (allCoreReady) {
                                "核心权限 4/4 已就绪 · 点右侧展开真机玩法与说明"
                            } else {
                                "核心权限 $readyCount/4 就绪 · 点右侧一键补齐无障碍/悬浮窗"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("toggle_real_device_guide")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "收起真机指南" else "展开真机指南"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = "第一步：检查真机 4 项基础准备（绿勾即表示可用）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )

                    ChecklistRow(
                        done = hasAudioPermission,
                        title = "1. 麦克风语音权限",
                        subtitle = if (hasAudioPermission) "已授权，可直接点「语音下达指令」或悬浮窗收音" else "未授权，点右侧按钮一键授予",
                        actionLabel = if (hasAudioPermission) null else "一键授权",
                        onAction = onRequestAudioPermission,
                        testTag = "guide_grant_audio_button"
                    )

                    ChecklistRow(
                        done = hasOverlayPermission,
                        title = "2. 全局悬浮窗权限",
                        subtitle = if (hasOverlayPermission) "已授权，可切到抖音/微信等外部 App 悬浮显示" else "需在系统设置中允许「显示在其他应用上层」",
                        actionLabel = if (hasOverlayPermission) null else "去开启",
                        onAction = onOpenOverlaySettings,
                        testTag = "guide_grant_overlay_button"
                    )

                    ChecklistRow(
                        done = hasNotificationPermission,
                        title = "3. 前台通知常驻权限",
                        subtitle = if (hasNotificationPermission) "已授权，悬浮窗切换 App 后不易被系统中断" else "Android 13+ 必须开启通知才能保活悬浮窗",
                        actionLabel = if (hasNotificationPermission) null else "立即开启",
                        onAction = onRequestNotificationPermission,
                        testTag = "guide_grant_notif_button"
                    )

                    ChecklistRow(
                        done = hasAccessibilityPermission,
                        title = "4. 无障碍跨应用手势权限（刷抖音必备）",
                        subtitle = if (hasAccessibilityPermission) {
                            "已开启，切到抖音可语音「下一个」「点赞」「打开评论」「返回」"
                        } else {
                            "点右侧前往 系统无障碍 → 已下载的应用 → 开启 LocalPilot（若提示受限，先在下方应用设置右上角允许受限制设置）"
                        },
                        actionLabel = if (hasAccessibilityPermission) null else "去开启",
                        onAction = onOpenAccessibilitySettings,
                        testTag = "guide_grant_accessibility_button"
                    )

                    ChecklistRow(
                        done = hasCloudKey,
                        title = "5. 云端复杂口语 / 控件定位密钥（可选）",
                        subtitle = if (hasCloudKey) {
                            "已安全加密配置，支持复杂口语规划与纯图标准星定位"
                        } else {
                            "不填也能纯本地离线识音与刷抖音；想解锁复杂口语和纯图标定位请在下方「云端卡片」填入 Key"
                        },
                        actionLabel = null,
                        onAction = {},
                        testTag = "guide_cloud_status_row"
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "一加 / ColorOS 真机防杀后台 & 离线语音提示",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                            Text(
                                text = "• 悬浮窗切出去 30 秒被系统关闭：点下方按钮进系统应用详情 →「耗电管理 / 电池」开启「允许后台运行 / 自启动」。\n" +
                                    "• 当前设备端侧语音检测：${if (onDeviceSttSupported) "支持系统离线语音包" else "系统未提供离线语音包，需联网语音或后续切换本地模型"}。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onOpenAppSettingsForBattery,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("guide_open_app_settings_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("打开系统应用设置（调电池后台策略）")
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = "第二步：真机 3 个最常用场景怎么玩",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )

                    PlaybookBlock(
                        title = "场景 A · 悬浮窗边刷抖音/快手边说话",
                        detail = "开启「纯本地离线语音模型」和「无障碍服务」→ 点「开启实时中文语音悬浮窗」→ 切去抖音后直接说「下一个」「点赞」「打开评论」「返回」即可识别完成立刻执行，说「停止」随时中止。"
                    )

                    PlaybookBlock(
                        title = "场景 B · 无文字图标 & 广告叉号自动定位记忆",
                        detail = "在主控台填好智谱或硅基视觉密钥后，直接说「点击右上角的叉号」「打开评论区」——悬浮窗会自动截屏定位并闪烁青色靶点后点击；生效后自动记住位置，下次直接绿色靶点 0 Token 秒点。"
                    )

                    PlaybookBlock(
                        title = "场景 C · 语音回首页打开桌面微信小程序",
                        detail = "先把常用小程序通过微信右上角「添加到桌面」。之后不管停在哪个页面，直接说「打开瑞幸小程序」或「去首页打开乘车码」，会自动回首页并跨页查找点击；首次未命中文字时还会用视觉模型识图并记住位置。"
                    )

                    PlaybookBlock(
                        title = "场景 D · 本地资金围栏与高危确认保护",
                        detail = "即使用户开启了侧载无障碍手势，所有「支付、转账、付款、结算」按钮依然会被本地资金围栏强制阻断，不会自动触发扣款。"
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistRow(
    done: Boolean,
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = if (done) "已完成" else "待配置",
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (actionLabel != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier
                    .height(48.dp)
                    .testTag(testTag)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun PlaybookBlock(title: String, detail: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
