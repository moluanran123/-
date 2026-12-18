package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.OfflineModelMirror
import com.example.model.LocalOfflineAsrUiState
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalOfflineAsrCard(
    localAsr: LocalOfflineAsrUiState,
    onTogglePreferLocal: (Boolean) -> Unit,
    onSelectMirror: (OfflineModelMirror) -> Unit,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onImportFiles: (List<Uri>) -> Unit,
    onDeleteModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportFiles(uris)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (localAsr.isModelReady) {
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            1.dp,
            if (localAsr.isModelReady) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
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
                        imageVector = if (localAsr.isModelReady) Icons.Filled.CheckCircle else Icons.Filled.Memory,
                        contentDescription = null,
                        tint = if (localAsr.isModelReady) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Column {
                        Text(
                            text = "纯本地离线语音模型 (SenseVoice)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (localAsr.isModelReady) {
                                String.format(
                                    Locale.US,
                                    "已就绪 (%.1f MB) · 不依赖 Google/小布，断网直接说话控制",
                                    localAsr.modelSizeMb
                                )
                            } else {
                                "内置 Sherpa-ONNX 推理引擎 · 装好模型即免流量纯本地识别"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    color = if (localAsr.isModelReady) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = when {
                            localAsr.isDownloading -> "下载中 ${(localAsr.downloadProgress * 100).toInt()}%"
                            localAsr.isModelReady -> "纯离线就绪"
                            else -> "未下载"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (localAsr.isModelReady) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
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
                        text = "优先使用纯本地离线语音转文本",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "模型就绪后自动接管主控台与悬浮窗，支持中英混说、粤语及标点",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = localAsr.preferLocalOfflineAsr,
                    onCheckedChange = onTogglePreferLocal,
                    modifier = Modifier.testTag("local_asr_prefer_switch")
                )
            }

            if (!localAsr.isModelReady) {
                Text(
                    text = "选择模型下载线路（约 228 MB，下载后永久离线使用）：",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OfflineModelMirror.entries.forEach { mirror ->
                        FilterChip(
                            selected = localAsr.selectedMirrorId == mirror.name,
                            onClick = { onSelectMirror(mirror) },
                            enabled = !localAsr.isDownloading,
                            label = { Text(mirror.label) },
                            modifier = Modifier.testTag("local_asr_mirror_${mirror.name.lowercase()}")
                        )
                    }
                }
            }

            AnimatedVisibility(visible = localAsr.isDownloading) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = localAsr.downloadStageLabel.ifEmpty { "正在准备下载..." },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(
                        progress = { localAsr.downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(MaterialTheme.shapes.small)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    localAsr.isDownloading -> {
                        OutlinedButton(
                            onClick = onCancelDownload,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("cancel_local_asr_download_button")
                        ) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("取消下载")
                        }
                    }

                    localAsr.isModelReady -> {
                        OutlinedButton(
                            onClick = onDeleteModel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("delete_local_asr_button")
                        ) {
                            Icon(imageVector = Icons.Filled.DeleteOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("删除本地离线模型释放空间")
                        }
                    }

                    else -> {
                        Button(
                            onClick = onStartDownload,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("download_local_asr_button")
                        ) {
                            Icon(imageVector = Icons.Filled.CloudDownload, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("一键下载离线中文包")
                        }
                    }
                }
            }

            if (!localAsr.isModelReady && !localAsr.isDownloading) {
                OutlinedButton(
                    onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("import_local_asr_button")
                ) {
                    Icon(imageVector = Icons.Filled.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("从手机文件导入 (model.int8.onnx + tokens.txt)")
                }
            }

            localAsr.statusNote?.let { note ->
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
