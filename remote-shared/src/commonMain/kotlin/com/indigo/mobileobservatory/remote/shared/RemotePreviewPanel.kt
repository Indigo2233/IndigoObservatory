package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun RemotePreviewPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val canControl = state.canControl
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RemoteCard(
            title = "实时画面",
            subtitle = when (state.preview?.kind) {
                "stack" -> "Host 实时叠加"
                "main" -> "主相机预览"
                "guide" -> "导星画面"
                else -> null
            }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF010507)),
                contentAlignment = Alignment.Center
            ) {
                val preview = state.preview
                if (preview != null) {
                    Image(
                        bitmap = preview.bitmap,
                        contentDescription = "Host 实时画面",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("尚无实时画面", color = RemoteColors.Muted, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (snapshot.camera.previewPaused) "预览已暂停，可在下方恢复。"
                            else "Host 正在等待相机画面或尚未推送预览。",
                            color = RemoteColors.Faint,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (snapshot.frames.preferredKind) {
                        "stack" -> "通道：实时叠加 #${snapshot.frames.stack}"
                        else -> "通道：主画面 #${snapshot.frames.main}"
                    },
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = "${formatFixed(snapshot.camera.fps, 1)} fps · CPU 限速 ${formatFixed(snapshot.power.imageFps, 1)} fps",
                    color = RemoteColors.Faint,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = "拍摄单张",
                    onClick = { controller.sendCommand(RemoteCommands.captureSnapshot()) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f),
                    accent = RemoteColors.Accent
                )
                RemoteActionButton(
                    text = if (snapshot.camera.previewPaused) "恢复预览" else "暂停预览",
                    onClick = {
                        controller.sendCommand(
                            RemoteCommands.setPreviewPaused(!snapshot.camera.previewPaused)
                        )
                    },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        RemoteCard(title = "预览处理") {
            RemoteToggleRow(
                label = "自动拉伸",
                checked = snapshot.camera.autoStretch,
                enabled = canControl,
                onCheckedChange = {
                    controller.sendCommand(RemoteCommands.setAutoStretch(it))
                },
                subtitle = "由 Host 处理并影响所有观看端"
            )
            RemoteToggleRow(
                label = "LP750 预览映射",
                checked = snapshot.camera.lp750Enabled,
                enabled = canControl,
                onCheckedChange = {
                    controller.sendCommand(RemoteCommands.setLp750(it))
                }
            )
            RemoteToggleRow(
                label = "长曝光预览模式",
                checked = snapshot.camera.longExposureEnabled,
                enabled = canControl,
                onCheckedChange = {
                    controller.sendCommand(RemoteCommands.setLongExposure(it))
                }
            )
        }

        if (state.guidePreview != null) {
            RemoteCard(
                title = "导星画面",
                subtitle = "#${state.guidePreview.sequence}"
            ) {
                Image(
                    bitmap = state.guidePreview.bitmap,
                    contentDescription = "Host 导星画面",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF010507)),
                    contentScale = ContentScale.Fit
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        if (snapshot.control.isController) {
                            "RMS ${formatFixed(snapshot.guide.totalRmsPx, 2)} px"
                        } else {
                            "导星画面"
                        },
                        color = RemoteColors.Text,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        snapshot.guide.status.ifBlank { if (snapshot.guide.running) "导星中" else "未运行" },
                        color = if (snapshot.guide.locked) RemoteColors.Good else RemoteColors.Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        RemoteCard(title = "录制") {
            RemoteItemLine("状态", if (snapshot.recording.active) "正在录制" else "未录制",
                if (snapshot.recording.active) RemoteColors.Danger else RemoteColors.Muted)
            RemoteItemLine("格式", snapshot.recording.format)
            if (snapshot.recording.active) {
                RemoteItemLine("帧数", snapshot.recording.frameCount.toString())
                RemoteItemLine("已写入", formatBytes(snapshot.recording.bytes))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteActionButton(
                    text = if (snapshot.recording.active) "停止录像" else "开始录像",
                    onClick = {
                        controller.sendCommand(
                            if (snapshot.recording.active) RemoteCommands.stopRecording()
                            else RemoteCommands.startRecording()
                        )
                    },
                    enabled = canControl && snapshot.camera.connected,
                    modifier = Modifier.fillMaxWidth(),
                    accent = if (snapshot.recording.active) RemoteColors.Danger else RemoteColors.Accent
                )
            }
        }
    }
}
