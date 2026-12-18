package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RemoteFilesPanel(
    state: RemoteUiState,
    controller: RemoteWorkspaceController
) {
    val canReadFiles = state.canControl
    val files = state.files
    var scope by remember(files.scope) { mutableStateOf(files.scope) }
    var query by remember(files.query) { mutableStateOf(files.query) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var renameStem by remember { mutableStateOf("") }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(canReadFiles) {
        if (canReadFiles && !files.loaded && !files.loading) {
            controller.loadFiles(scope, query)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!canReadFiles) {
            RemoteCard {
                Text(
                    if (state.role == RemoteWorkspaceRole.CONTROL) "当前没有 Host 控制权" else "文件列表仅对控制端开放",
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "同一时间只有活动控制端可以读取和管理 Host 媒体目录。观看端或其他控制会话保持只读。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            return@Column
        }

        RemoteCard(title = "Host 媒体", subtitle = "共 ${files.total} 项") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "all" to "全部",
                    "captures" to "照片",
                    "recordings" to "录像",
                    "trash" to "回收站"
                ).forEach { (value, label) ->
                    RemoteActionButton(
                        text = label,
                        onClick = {
                            scope = value
                            confirmDeleteId = null
                            editingId = null
                            controller.loadFiles(value, query)
                        },
                        enabled = !files.loading,
                        modifier = Modifier.width(92.dp),
                        accent = if (scope == value) RemoteColors.Accent else null
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                RemoteNumberField(
                    label = "搜索文件名",
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f)
                )
            }
            RemoteActionButton(
                text = if (files.loading) "正在读取…" else "刷新文件列表",
                onClick = { controller.loadFiles(scope, query) },
                enabled = !files.loading,
                modifier = Modifier.fillMaxWidth(),
                accent = RemoteColors.Accent
            )
            if (files.error != null) {
                Text(
                    files.error,
                    color = RemoteColors.Danger,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        if (files.files.isEmpty() && files.loaded && !files.loading) {
            RemoteCard {
                Text(
                    if (scope == "trash") "Host 回收站为空" else "没有匹配的 Host 文件",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        files.files.forEach { entry ->
            val isTrash = scope == "trash"
            val editing = editingId == entry.id
            val confirming = confirmDeleteId == entry.id
            RemoteCard {
                if (editing) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "重命名 ${entry.name}",
                            color = RemoteColors.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        OutlinedTextField(
                            value = renameStem,
                            onValueChange = { renameStem = it },
                            singleLine = true,
                            enabled = state.canControl,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("新文件名（不含扩展名）") }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            RemoteActionButton(
                                text = "保存名称",
                                onClick = {
                                    controller.renameFile(entry, renameStem)
                                    editingId = null
                                },
                                enabled = state.canControl && renameStem.isNotBlank(),
                                modifier = Modifier.weight(1f),
                                accent = RemoteColors.Accent
                            )
                            RemoteActionButton(
                                text = "取消",
                                onClick = { editingId = null },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                entry.name,
                                color = RemoteColors.Text,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "${entry.scope} · ${entry.kind.ifBlank { "文件" }} · ${formatBytes(entry.size)}",
                                color = RemoteColors.Muted,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (!isTrash) {
                            RemoteActionButton(
                                text = "下载",
                                onClick = { controller.downloadFile(entry) },
                                enabled = state.canControl,
                                modifier = Modifier.width(72.dp),
                                accent = RemoteColors.Accent
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isTrash) {
                            RemoteActionButton(
                                text = "恢复到原目录",
                                onClick = {
                                    controller.restoreTrashFile(entry)
                                    confirmDeleteId = null
                                },
                                enabled = state.canControl,
                                modifier = Modifier.width(124.dp),
                                accent = RemoteColors.Good
                            )
                        } else {
                            RemoteActionButton(
                                text = "重命名",
                                onClick = {
                                    editingId = entry.id
                                    renameStem = entry.name.substringBeforeLast('.', entry.name)
                                    confirmDeleteId = null
                                },
                                enabled = state.canControl,
                                modifier = Modifier.width(100.dp)
                            )
                        }
                        RemoteActionButton(
                            text = if (isTrash) "永久删除" else "移入回收站",
                            onClick = { confirmDeleteId = entry.id },
                            enabled = state.canControl && !confirming,
                            modifier = Modifier.width(112.dp),
                            accent = RemoteColors.Danger
                        )
                    }
                }

                if (confirming) {
                    RemoteDivider()
                    Text(
                        if (isTrash) {
                            "永久删除后无法恢复，请确认操作。"
                        } else {
                            "文件将移动到 Host 回收站，可在回收站恢复。"
                        },
                        color = RemoteColors.Danger,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        RemoteActionButton(
                            text = if (isTrash) "确认永久删除" else "确认移入回收站",
                            onClick = {
                                if (isTrash) controller.deleteTrashFile(entry) else controller.deleteFile(entry)
                                confirmDeleteId = null
                            },
                            enabled = state.canControl,
                            modifier = Modifier.weight(1f),
                            accent = RemoteColors.Danger
                        )
                        RemoteActionButton(
                            text = "取消",
                            onClick = { confirmDeleteId = null },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
