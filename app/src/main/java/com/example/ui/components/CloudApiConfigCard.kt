package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.model.CloudConfigUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudApiConfigCard(
    cloudConfig: CloudConfigUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleVision: (Boolean) -> Unit,
    onTogglePrivacy: (Boolean) -> Unit,
    onSaveConfig: (baseUrl: String, modelName: String, apiKeyInput: String) -> Unit,
    onTestConnection: () -> Unit,
    onClearCustomKey: () -> Unit,
    onToggleGuiGrounding: (Boolean) -> Unit,
    onSaveGuiConfig: (baseUrl: String, modelName: String, apiKeyInput: String) -> Unit,
    onClearCustomGuiKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var baseUrlInput by remember(cloudConfig.baseUrl) { mutableStateOf(cloudConfig.baseUrl) }
    var modelInput by remember(cloudConfig.modelName) { mutableStateOf(cloudConfig.modelName) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }

    var guiBaseUrlInput by remember(cloudConfig.guiBaseUrl) { mutableStateOf(cloudConfig.guiBaseUrl) }
    var guiModelInput by remember(cloudConfig.guiModelName) { mutableStateOf(cloudConfig.guiModelName) }
    var guiApiKeyInput by remember { mutableStateOf("") }
    var showGuiApiKey by remember { mutableStateOf(false) }

    LaunchedEffect(cloudConfig.baseUrl, cloudConfig.modelName, cloudConfig.guiBaseUrl, cloudConfig.guiModelName) {
        if (baseUrlInput.isBlank()) baseUrlInput = cloudConfig.baseUrl
        if (modelInput.isBlank()) modelInput = cloudConfig.modelName
        if (guiBaseUrlInput.isBlank()) guiBaseUrlInput = cloudConfig.guiBaseUrl
        if (guiModelInput.isBlank()) guiModelInput = cloudConfig.guiModelName
    }

    val isReady = cloudConfig.enabled && cloudConfig.hasApiKey

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            1.dp,
            if (isReady) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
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
                        imageVector = if (isReady) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = if (isReady) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column {
                        Text(
                            text = "云端极速 API 兜底（非思考模式）",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (isReady) {
                                "混合模式就绪 · 本地优先，复杂口语/识图走 ${cloudConfig.modelName}"
                            } else {
                                "本地优先 · ${cloudConfig.keySourceLabel}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("toggle_cloud_config_expand")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "收起云端设置" else "展开云端设置"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "启用本地未命中时云端极速规划",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "简单指令仍 <15ms 纯本地执行；复杂自然口语自动转云端拆分步骤",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = cloudConfig.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("cloud_fallback_switch")
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "OCR 文字后接云端深度问答",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "只上传本地 OCR 提取的文字（不传原图），支持预算搭配与总结推理",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cloudConfig.useCloudForVisionQa,
                            onCheckedChange = onToggleVision,
                            modifier = Modifier.testTag("cloud_vision_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "本地隐私脱敏与金融页拦截",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "自动拦截支付指令、验证码、卡号与 FLAG_SECURE 页面绝不上传",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cloudConfig.privacyRedactionEnabled,
                            onCheckedChange = onTogglePrivacy,
                            modifier = Modifier.testTag("cloud_privacy_switch")
                        )
                    }

                    Text(
                        text = "快速填充接口预设（OpenAI 兼容格式 · 仅 HTTPS）：",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                baseUrlInput = "https://api.deepseek.com"
                                modelInput = "deepseek-chat"
                            },
                            label = { Text("DeepSeek 非思考 (deepseek-chat)") },
                            modifier = Modifier.testTag("cloud_preset_deepseek")
                        )
                        AssistChip(
                            onClick = {
                                baseUrlInput = "https://api.siliconflow.cn/v1"
                                modelInput = "deepseek-ai/DeepSeek-V3"
                            },
                            label = { Text("硅基流动 (DeepSeek-V3)") },
                            modifier = Modifier.testTag("cloud_preset_siliconflow")
                        )
                        AssistChip(
                            onClick = {
                                baseUrlInput = "https://dashscope.aliyuncs.com/compatible-mode/v1"
                                modelInput = "qwen-turbo"
                            },
                            label = { Text("通义千问 (qwen-turbo)") },
                            modifier = Modifier.testTag("cloud_preset_qwen")
                        )
                    }

                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it },
                        label = { Text("API Base URL (HTTPS)") },
                        placeholder = { Text("https://api.deepseek.com") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_base_url_field")
                    )

                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        label = { Text("非思考极速模型名称") },
                        placeholder = { Text("deepseek-chat") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_model_field")
                    )

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("API Key (${cloudConfig.keySourceLabel})") },
                        placeholder = {
                            Text(
                                if (cloudConfig.hasApiKey) {
                                    "已安全加密配置（输入新密钥可更新）"
                                } else {
                                    "输入 sk-... 或在 Secrets 面板设置 CLOUD_LLM_API_KEY"
                                }
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showApiKey) "隐藏密钥" else "显示密钥"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_api_key_field")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveConfig(baseUrlInput, modelInput, apiKeyInput)
                                apiKeyInput = ""
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_cloud_config_button")
                        ) {
                            Text("加密保存配置")
                        }

                        FilledTonalButton(
                            onClick = onTestConnection,
                            enabled = !cloudConfig.isTestingConnection,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("test_cloud_connection_button")
                        ) {
                            if (cloudConfig.isTestingConnection) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("测试中...")
                            } else {
                                Text("测试连通性")
                            }
                        }
                    }

                    if (cloudConfig.hasApiKey) {
                        TextButton(
                            onClick = onClearCustomKey,
                            modifier = Modifier.testTag("clear_cloud_key_button")
                        ) {
                            Text("清除本地自定义 API Key")
                        }
                    }

                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "国内 App 控件视觉定位 (GUI Grounding)",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "遇到纯图标/广告叉号/无文字界面时，自动输出 0~1000 精准点击坐标",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cloudConfig.guiGroundingEnabled,
                            onCheckedChange = onToggleGuiGrounding,
                            modifier = Modifier.testTag("gui_grounding_switch")
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                guiBaseUrlInput = "https://open.bigmodel.cn/api/paas/v4"
                                guiModelInput = "autoglm-phone"
                            },
                            label = { Text("AutoGLM-Phone (智谱官方)") },
                            modifier = Modifier.testTag("gui_preset_autoglm")
                        )
                        AssistChip(
                            onClick = {
                                guiBaseUrlInput = "https://api.siliconflow.cn/v1"
                                guiModelInput = "zai-org/AutoGLM-Phone-9B"
                            },
                            label = { Text("AutoGLM-Phone-9B (硅基)") },
                            modifier = Modifier.testTag("gui_preset_autoglm_sf")
                        )
                        AssistChip(
                            onClick = {
                                guiBaseUrlInput = "https://api.siliconflow.cn/v1"
                                guiModelInput = "Qwen/Qwen3-VL-30B-A3B-Instruct"
                            },
                            label = { Text("Qwen3-VL-30B-A3B") },
                            modifier = Modifier.testTag("gui_preset_qwen3vl")
                        )
                        AssistChip(
                            onClick = {
                                guiBaseUrlInput = "https://api-inference.modelscope.cn/v1"
                                guiModelInput = "ByteDance-Seed/UI-TARS-1.5-7B"
                            },
                            label = { Text("UI-TARS-1.5-7B") },
                            modifier = Modifier.testTag("gui_preset_uitars")
                        )
                    }

                    OutlinedTextField(
                        value = guiBaseUrlInput,
                        onValueChange = { guiBaseUrlInput = it },
                        label = { Text("视觉定位接口 Base URL (HTTPS)") },
                        placeholder = { Text("https://open.bigmodel.cn/api/paas/v4") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gui_base_url_field")
                    )

                    OutlinedTextField(
                        value = guiModelInput,
                        onValueChange = { guiModelInput = it },
                        label = { Text("GUI 视觉定位模型") },
                        placeholder = { Text("autoglm-phone") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gui_model_field")
                    )

                    OutlinedTextField(
                        value = guiApiKeyInput,
                        onValueChange = { guiApiKeyInput = it },
                        label = {
                            Text(
                                if (cloudConfig.hasCustomGuiKey) {
                                    "独立视觉密钥（已 KeyStore 加密）"
                                } else {
                                    "视觉定位 API Key（留空则复用上方主密钥）"
                                }
                            )
                        },
                        placeholder = { Text("跨平台如智谱独立密钥可在此单独填入") },
                        singleLine = true,
                        visualTransformation = if (showGuiApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showGuiApiKey = !showGuiApiKey }) {
                                Icon(
                                    imageVector = if (showGuiApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showGuiApiKey) "隐藏视觉密钥" else "显示视觉密钥"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gui_api_key_field")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onSaveGuiConfig(guiBaseUrlInput, guiModelInput, guiApiKeyInput)
                                guiApiKeyInput = ""
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_gui_config_button")
                        ) {
                            Text("保存 GUI 视觉配置")
                        }
                        if (cloudConfig.hasCustomGuiKey) {
                            OutlinedButton(
                                onClick = onClearCustomGuiKey,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_gui_key_button")
                            ) {
                                Text("清除视觉密钥")
                            }
                        }
                    }

                    cloudConfig.lastTestNote?.let { note ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
