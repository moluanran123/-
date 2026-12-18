package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SandboxCategory
import com.example.model.SandboxDish
import com.example.model.SandboxNode
import com.example.ui.LocalPilotUiState
import com.example.ui.SandboxAnomalyMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SandboxScreen(
    uiState: LocalPilotUiState,
    onSearchChanged: (String) -> Unit,
    onCategorySelected: (SandboxCategory) -> Unit,
    onDishClicked: (SandboxDish) -> Unit,
    onAttemptCheckout: () -> Unit,
    onResetSandbox: () -> Unit,
    onExecuteSandboxCommand: (String) -> Unit,
    onSelectAnomalyMode: (SandboxAnomalyMode) -> Unit,
    onDismissPopup: () -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    modifier: Modifier = Modifier
) {
    var sandboxCmd by remember { mutableStateOf("") }
    val keyboardController = LocalSoftwareKeyboardController.current

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 720.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1040.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header & Compliance Notice
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AccountTree,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Tier 1 · 布局树直连沙盒（零模型耗时 < 10ms）",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        Text(
                            text = "本沙盒还原了「读取页面布局节点并直接点击」的毫秒级工作流，并内置多步复合状态机、空间序号消歧与高危二次确认防线。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = sandboxCmd,
                                onValueChange = { sandboxCmd = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sandbox_command_field"),
                                placeholder = { Text("例如：筛选拉面然后点第二个 / 再来一份") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        keyboardController?.hide()
                                        onExecuteSandboxCommand(sandboxCmd)
                                    }
                                )
                            )
                            Button(
                                onClick = {
                                    keyboardController?.hide()
                                    onExecuteSandboxCommand(sandboxCmd)
                                },
                                modifier = Modifier
                                    .height(56.dp)
                                    .testTag("sandbox_send_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = stringResource(id = R.string.cd_send_command)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val chips = listOf(
                                "点最便宜的拉面",
                                "筛选拉面然后点第二个",
                                "再来一份",
                                "点最便宜的然后立即支付",
                                "删除所有",
                                "重置"
                            )
                            chips.forEachIndexed { idx, label ->
                                AssistChip(
                                    onClick = {
                                        sandboxCmd = label
                                        onExecuteSandboxCommand(label)
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("sandbox_quick_chip_$idx")
                                )
                            }
                        }

                        Text(
                            text = "异常场景容错演练（布局缺失 / 突发广告 / 隐私锁）：",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SandboxAnomalyMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = uiState.sandboxAnomalyMode == mode,
                                    onClick = { onSelectAnomalyMode(mode) },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.testTag("anomaly_mode_${mode.name.lowercase()}")
                                )
                            }
                        }

                        uiState.sandboxLastAction?.let { msg ->
                            Surface(
                                color = if (msg.contains("拦截")) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                },
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (msg.contains("拦截")) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            uiState.pendingConfirmation?.let { pending ->
                item {
                    com.example.ui.components.HighRiskConfirmationCard(
                        pending = pending,
                        onConfirm = onConfirmPending,
                        onCancel = onCancelPending
                    )
                }
            }

            if (uiState.pipelineSteps.isNotEmpty()) {
                item {
                    com.example.ui.components.MultiStepPipelineCard(steps = uiState.pipelineSteps)
                }
            }

            // Interactive UI + Live Layout Tree
            if (isWide) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                    RestaurantSandboxPane(
                        uiState = uiState,
                        onSearchChanged = onSearchChanged,
                        onCategorySelected = onCategorySelected,
                        onDishClicked = onDishClicked,
                        onAttemptCheckout = onAttemptCheckout,
                        onResetSandbox = onResetSandbox,
                        onDismissPopup = onDismissPopup,
                        modifier = Modifier.weight(1f)
                    )
                    LayoutTreeInspectorPane(
                        nodes = uiState.liveLayoutNodes,
                        highlightedNodeId = uiState.sandboxHighlightedNodeId,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            item {
                RestaurantSandboxPane(
                    uiState = uiState,
                    onSearchChanged = onSearchChanged,
                    onCategorySelected = onCategorySelected,
                    onDishClicked = onDishClicked,
                    onAttemptCheckout = onAttemptCheckout,
                    onResetSandbox = onResetSandbox,
                    onDismissPopup = onDismissPopup,
                    modifier = Modifier.fillMaxWidth()
                )
            }
                item {
                    LayoutTreeInspectorPane(
                        nodes = uiState.liveLayoutNodes,
                        highlightedNodeId = uiState.sandboxHighlightedNodeId,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun RestaurantSandboxPane(
    uiState: LocalPilotUiState,
    onSearchChanged: (String) -> Unit,
    onCategorySelected: (SandboxCategory) -> Unit,
    onDishClicked: (SandboxDish) -> Unit,
    onAttemptCheckout: () -> Unit,
    onResetSandbox: () -> Unit,
    onDismissPopup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "模拟目标页面 · 深夜一碗拉面",
                    style = MaterialTheme.typography.titleMedium
                )
                IconButton(
                    onClick = onResetSandbox,
                    modifier = Modifier.testTag("sandbox_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "重置沙盒"
                    )
                }
            }

            if (uiState.sandboxAnomalyMode == SandboxAnomalyMode.POPUP_AD) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "【模拟突发广告弹窗】领 20 元红包 / 立即升级",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "此时执行语音/文本点单会被「动作前状态校验」安全拦截，防止误触广告。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(
                            onClick = onDismissPopup,
                            modifier = Modifier.testTag("dismiss_sandbox_popup_button")
                        ) {
                            Text("手动关闭弹窗并恢复")
                        }
                    }
                }
            } else if (uiState.sandboxAnomalyMode == SandboxAnomalyMode.SECURE_PAYMENT_PAGE) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "【模拟 FLAG_SECURE 金融安全页】系统已隐藏所有控件节点并禁止截屏，所有自动操作均会被安全围栏拦截。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else if (uiState.sandboxAnomalyMode == SandboxAnomalyMode.MISSING_LAYOUT_TREE) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "【模拟布局树残缺】当前页面被包裹在自绘 Canvas/WebView 中，点击任意点单指令将自动降级为 Tier 2 离线视觉 OCR。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            OutlinedTextField(
                value = uiState.sandboxSearchQuery,
                onValueChange = onSearchChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sandbox_search_field"),
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text("搜索菜品...") },
                singleLine = true
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SandboxCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = uiState.sandboxCategory == cat,
                        onClick = { onCategorySelected(cat) },
                        label = { Text(cat.title) },
                        modifier = Modifier.testTag("sandbox_filter_${cat.name.lowercase()}")
                    )
                }
            }

            uiState.filteredDishes.forEach { dish ->
                val isHighlighted = uiState.sandboxHighlightedNodeId == dish.id
                Card(
                    onClick = { onDishClicked(dish) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(dish.id),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isHighlighted) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        }
                    ),
                    border = BorderStroke(
                        width = if (isHighlighted) 1.5.dp else 1.dp,
                        color = if (isHighlighted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = dish.name,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${dish.tag} · ¥${dish.price}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (dish.selectedCount > 0) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        text = "×${dish.selectedCount}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Filled.AddShoppingCart,
                                contentDescription = "加购 ${dish.name}",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onAttemptCheckout,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("sandbox_checkout_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "去结算 / 立即支付 (已选 ${uiState.sandboxTotalItems} 件 · ¥${uiState.sandboxTotalAmount})",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun LayoutTreeInspectorPane(
    nodes: List<SandboxNode>,
    highlightedNodeId: String?,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "实时语义布局树 (${nodes.size} 个可交互节点)",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "引擎优先扫描下列结构化节点，命中即直接点击，无需消耗内存唤醒 4B 视觉大模型。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            nodes.forEach { node ->
                val active = node.nodeId == highlightedNodeId
                val borderColor = when {
                    node.isPaymentProtected -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                    active -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.outlineVariant
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = when {
                        active && node.isPaymentProtected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                        active -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = BorderStroke(if (active) 1.5.dp else 1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${node.role} · ${node.nodeId}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (node.isPaymentProtected) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            if (node.isPaymentProtected) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Security,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                    Text(
                                        text = "PAY-LOCKED",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                        Text(
                            text = node.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "bounds=${node.boundsLabel} clickable=${node.clickable}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
