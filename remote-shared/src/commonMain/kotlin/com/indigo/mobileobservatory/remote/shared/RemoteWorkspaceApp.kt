package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun RemoteWorkspaceApp(
    link: String? = null,
    showConnectionControls: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    val controller = remember { RemoteWorkspaceController() }
    LaunchedEffect(controller, link) {
        controller.start(link)
    }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    SharedRemoteWorkspace(
        controller = controller,
        showConnectionControls = showConnectionControls,
        onClose = onClose
    )
}

@Composable
fun SharedRemoteWorkspace(
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    DisposableEffect(controller) {
        val observation = observeRemoteForeground(controller::setForeground)
        onDispose { observation.dispose() }
    }
    RemoteMaterialTheme {
        RemoteWorkspaceContent(
            controller = controller,
            showConnectionControls = showConnectionControls,
            onClose = onClose
        )
    }
}

@Composable
private fun RemoteWorkspaceContent(
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean,
    onClose: (() -> Unit)?
) {
    val state by controller.state.collectAsState()
    var selectedTab by remember { mutableStateOf(RemoteWorkspaceTab.OVERVIEW) }
    val snapshot = state.snapshot

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF08131B), RemoteColors.Background, RemoteColors.BackgroundDeep)
                )
            )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            RemoteHeader(state = state, controller = controller, onClose = onClose)
            state.feedback?.let { feedback ->
                RemoteFeedbackBar(feedback = feedback, onDismiss = controller::clearFeedback)
            }
            if (state.phase == RemoteConnectionPhase.RECONNECTING) {
                Surface(color = RemoteColors.Warn.copy(alpha = 0.14f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            state.message ?: "Host 连接中断，正在重连…",
                            color = RemoteColors.Warn,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        RemoteActionButton(
                            text = "立即重试",
                            onClick = controller::reconnect,
                            modifier = Modifier.width(90.dp)
                        )
                    }
                }
            }

            if (snapshot == null) {
                RemoteDisconnectedContent(
                    state = state,
                    controller = controller,
                    showConnectionControls = showConnectionControls,
                    onClose = onClose
                )
            } else {
                RemoteTabBar(
                    selected = selectedTab,
                    onSelected = { selectedTab = it }
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (selectedTab) {
                        RemoteWorkspaceTab.OVERVIEW -> RemoteOverviewPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.PREVIEW -> RemotePreviewPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.CAMERA -> RemoteCameraPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.MOUNT -> RemoteMountPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.ACCESSORIES -> RemoteAccessoriesPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.TASKS -> RemoteTasksPanel(state, snapshot, controller)
                        RemoteWorkspaceTab.FILES -> RemoteFilesPanel(state, controller)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun RemoteHeader(
    state: RemoteUiState,
    controller: RemoteWorkspaceController,
    onClose: (() -> Unit)?
) {
    Surface(
        color = RemoteColors.Background.copy(alpha = 0.96f),
        border = androidx.compose.foundation.BorderStroke(1.dp, RemoteColors.Line.copy(alpha = 0.8f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(RemoteColors.Accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text("靛", color = RemoteColors.Accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "靛空台 · 远程观测",
                    color = RemoteColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Compose Multiplatform · " + if (remotePlatformName() == "android") "Android 客户端" else "浏览器客户端",
                    color = RemoteColors.Faint,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (state.connected) {
                RemoteStatusChip(
                    text = when {
                        state.role == RemoteWorkspaceRole.CONTROL && state.isController -> "控制端"
                        state.role == RemoteWorkspaceRole.CONTROL -> "等待控制"
                        state.role == RemoteWorkspaceRole.VIEW -> "观看端"
                        else -> "已连接"
                    },
                    color = when {
                        state.role == RemoteWorkspaceRole.CONTROL && state.isController -> RemoteColors.Good
                        state.role == RemoteWorkspaceRole.CONTROL -> RemoteColors.Warn
                        else -> RemoteColors.Accent
                    }
                )
            }
            if (state.canControl) {
                RemoteActionButton(
                    text = "STOP",
                    onClick = { controller.sendCommand(RemoteCommands.mountStop()) },
                    accent = RemoteColors.Danger,
                    modifier = Modifier.width(74.dp)
                )
            }
            if (onClose != null) {
                RemoteActionButton(
                    text = "返回",
                    onClick = onClose,
                    modifier = Modifier.width(64.dp)
                )
            }
        }
    }
}

@Composable
private fun RemoteFeedbackBar(
    feedback: RemoteFeedback,
    onDismiss: () -> Unit
) {
    val color = if (feedback.ok) RemoteColors.Good else RemoteColors.Danger
    Surface(color = color.copy(alpha = 0.14f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                feedback.message,
                color = color,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "×",
                onClick = onDismiss,
                modifier = Modifier.width(44.dp)
            )
        }
    }
}

@Composable
private fun RemoteTabBar(
    selected: RemoteWorkspaceTab,
    onSelected: (RemoteWorkspaceTab) -> Unit
) {
    Surface(color = RemoteColors.Surface.copy(alpha = 0.85f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RemoteWorkspaceTab.entries.forEach { tab ->
                RemoteActionButton(
                    text = tab.label,
                    onClick = { onSelected(tab) },
                    modifier = Modifier.width(100.dp),
                    accent = if (tab == selected) RemoteColors.Accent else null
                )
            }
        }
    }
}

@Composable
private fun RemoteDisconnectedContent(
    state: RemoteUiState,
    controller: RemoteWorkspaceController,
    showConnectionControls: Boolean,
    onClose: (() -> Unit)?
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(18.dp),
        contentAlignment = Alignment.Center
    ) {
        RemoteCard(
            title = when (state.phase) {
                RemoteConnectionPhase.CONNECTING -> "正在连接 Host"
                RemoteConnectionPhase.ERROR -> "无法连接 Host"
                RemoteConnectionPhase.STOPPED -> "尚未连接 Host"
                RemoteConnectionPhase.RECONNECTING -> "正在重新连接 Host"
                RemoteConnectionPhase.CONNECTED -> "等待 Host 状态"
            }
        ) {
            Text(
                state.message ?: when (state.phase) {
                    RemoteConnectionPhase.CONNECTING -> "正在通过局域网或热点建立会话，请稍候…"
                    RemoteConnectionPhase.ERROR -> "请确认已连接 Host 热点或局域网，并重新扫描二维码。"
                    RemoteConnectionPhase.STOPPED -> "请从 Host 扫描控制或观看二维码。"
                    else -> "正在等待 Host 响应。"
                },
                color = if (state.phase == RemoteConnectionPhase.ERROR) RemoteColors.Danger else RemoteColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (state.phase == RemoteConnectionPhase.ERROR || state.phase == RemoteConnectionPhase.RECONNECTING) {
                RemoteActionButton(
                    text = "重新连接",
                    onClick = controller::reconnect,
                    modifier = Modifier.fillMaxWidth(),
                    accent = RemoteColors.Accent
                )
            }
            if (showConnectionControls || onClose != null) {
                if (onClose != null) {
                    RemoteActionButton(
                        text = "断开并返回",
                        onClick = {
                            controller.disconnect()
                            onClose()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            if (state.baseUrl != null) {
                Text(
                    "Host：${state.baseUrl}",
                    color = RemoteColors.Faint,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
