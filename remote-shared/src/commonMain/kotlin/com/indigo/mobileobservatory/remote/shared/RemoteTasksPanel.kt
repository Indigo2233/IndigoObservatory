package com.indigo.mobileobservatory.remote.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
private fun RemoteProgressBar(fraction: Float, color: androidx.compose.ui.graphics.Color = RemoteColors.Accent) {
    val safe = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(RemoteColors.SurfaceRaised)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(safe)
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(color)
        )
    }
}

@Composable
fun RemoteTasksPanel(
    state: RemoteUiState,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val canControl = state.canControl
    DisposableEffect(Unit) {
        onDispose { controller.stopSolarManualMove() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!canControl) {
            RemoteCard(title = "任务与诊断") {
                Text(
                    if (state.role == RemoteWorkspaceRole.CONTROL) {
                        "当前尚未取得 Host 控制权，任务保持浏览状态。"
                    } else {
                        "当前为只读观看端。"
                    },
                    color = RemoteColors.Warn,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "完整任务配置、目标模板、导星细节、解算结果与太阳线扫仅向活动控制端显示。其他端不会自动接管或发送命令。",
                    color = RemoteColors.Muted,
                    style = MaterialTheme.typography.bodySmall
                )
                RemoteItemLine(
                    "序列进度",
                    "${snapshot.sequence.phase} · ${snapshot.sequence.progressText}"
                )
                RemoteItemLine(
                    "实时叠加",
                    "${snapshot.stack.phase} · 接受 ${snapshot.stack.accepted} / 接收 ${snapshot.stack.received}"
                )
            }
        } else {
            SequenceCard(canControl, snapshot, controller)
            GuideCard(canControl, snapshot, controller)
            StackCard(canControl, snapshot, controller)
            SolveAndToolsCard(canControl, snapshot, controller)
            SolarCard(canControl, snapshot, controller, state.solarManualDirection)
        }
    }
}

@Composable
private fun SequenceCard(
    canControl: Boolean,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val sequence = snapshot.sequence
    val planned = sequence.plannedFrames ?: 0
    val progress = if (planned > 0) sequence.framesDone.toFloat() / planned.toFloat() else 0f
    var title by remember(sequence.title) { mutableStateOf(sequence.title) }
    var raText by remember(sequence.raHours) { mutableStateOf(formatInputNumber(sequence.raHours, 4)) }
    var decText by remember(sequence.decDegrees) { mutableStateOf(formatInputNumber(sequence.decDegrees, 3)) }
    var exposureText by remember(sequence.exposureSeconds) {
        mutableStateOf(formatInputNumber(sequence.exposureSeconds, 3))
    }
    var gainText by remember(sequence.gain) { mutableStateOf(sequence.gain.toString()) }
    var countText by remember(sequence.count) { mutableStateOf(sequence.count.toString()) }
    var slewBefore by remember(sequence.slewBefore) { mutableStateOf(sequence.slewBefore) }
    var centerBefore by remember(sequence.centerBefore) { mutableStateOf(sequence.centerBefore) }
    var guideBefore by remember(sequence.guideBefore) { mutableStateOf(sequence.guideBefore) }
    var autofocusBefore by remember(sequence.autofocusBefore) { mutableStateOf(sequence.autofocusBefore) }
    val ra = raText.toDoubleOrNull()?.takeIf { it in 0.0..24.0 }
    val dec = decText.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val exposureSeconds = exposureText.toDoubleOrNull()?.takeIf { it in 0.001..86_400.0 }
    val gain = gainText.toIntOrNull()?.takeIf { it in -1..10_000 }
    val count = countText.toIntOrNull()?.takeIf { it in 1..10_000 }
    val configValid = canControl && title.isNotBlank() && ra != null && dec != null &&
        exposureSeconds != null && gain != null && count != null

    RemoteCard(title = "序列拍摄", subtitle = sequence.title.ifBlank { sequence.phase }) {
        RemoteItemLine(
            "阶段",
            sequence.phase + (sequence.message?.let { " · $it" } ?: ""),
            when {
                sequence.running -> RemoteColors.Good
                sequence.paused -> RemoteColors.Warn
                else -> RemoteColors.Muted
            }
        )
        RemoteItemLine("进度", "${sequence.framesDone} / ${planned.coerceAtLeast(sequence.framesDone)}")
        RemoteProgressBar(progress)
        if (sequence.exposureSeconds > 0.0) {
            RemoteItemLine(
                "当前配置",
                "${formatFixed(sequence.exposureSeconds, 2)} s · 增益 ${sequence.gain} · ${sequence.count} 张 · ${sequence.rowCount} 行 / ${sequence.targetCount} 目标"
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "启动",
                onClick = { controller.sendCommand(RemoteCommands.startSequence()) },
                enabled = canControl && !sequence.active && !sequence.locked,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Good
            )
            RemoteActionButton(
                text = "暂停",
                onClick = { controller.sendCommand(RemoteCommands.pauseSequence()) },
                enabled = canControl && sequence.running,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "继续",
                onClick = { controller.sendCommand(RemoteCommands.resumeSequence()) },
                enabled = canControl && sequence.paused,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "停止序列",
                onClick = { controller.sendCommand(RemoteCommands.stopSequence()) },
                enabled = canControl && sequence.active,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Danger
            )
            RemoteActionButton(
                text = "跳过当前",
                onClick = { controller.sendCommand(RemoteCommands.skipSequence()) },
                enabled = canControl && sequence.active,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "跳到结束",
                onClick = { controller.sendCommand(RemoteCommands.skipSequenceToEnd()) },
                enabled = canControl && sequence.active,
                modifier = Modifier.weight(1f)
            )
        }

        RemoteDivider()
        Text("编辑简单序列配置", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        RemoteNumberField(
            label = "序列名称",
            value = title,
            onValueChange = { title = it },
            enabled = canControl,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "赤经 RA（小时）",
                value = raText,
                onValueChange = { raText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "赤纬 Dec（度）",
                value = decText,
                onValueChange = { decText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "曝光（秒）",
                value = exposureText,
                onValueChange = { exposureText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "增益",
                value = gainText,
                onValueChange = { gainText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "张数",
                value = countText,
                onValueChange = { countText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteCheckboxRow("启动前 GOTO 目标", slewBefore, canControl) { slewBefore = it }
        RemoteCheckboxRow("启动前居中目标", centerBefore, canControl) { centerBefore = it }
        RemoteCheckboxRow("启动前开始导星", guideBefore, canControl) { guideBefore = it }
        RemoteCheckboxRow("启动前自动对焦", autofocusBefore, canControl) { autofocusBefore = it }
        RemoteActionButton(
            text = "保存序列配置",
            onClick = {
                if (configValid) {
                    controller.sendCommand(
                        RemoteCommands.configureSequence(
                            title = title.trim(),
                            raHours = requireNotNull(ra),
                            decDegrees = requireNotNull(dec),
                            exposureSeconds = requireNotNull(exposureSeconds),
                            gain = requireNotNull(gain),
                            count = requireNotNull(count),
                            slewBefore = slewBefore,
                            centerBefore = centerBefore,
                            guideBefore = guideBefore,
                            autofocusBefore = autofocusBefore
                        )
                    )
                }
            },
            enabled = configValid,
            modifier = Modifier.fillMaxWidth(),
            accent = RemoteColors.Accent
        )
        Text(
            "保存配置只更新 Host 草稿，不会自动开始拍摄。请确认参数后再按“启动”。",
            color = RemoteColors.Faint,
            style = MaterialTheme.typography.labelSmall
        )
        if (sequence.templates.isNotEmpty() || sequence.setTemplates.isNotEmpty() || sequence.savedTargets.isNotEmpty()) {
            RemoteDivider()
            Text("Host 模板库", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            RemoteTemplateRow("序列模板", sequence.templates, canControl) { name ->
                controller.sendCommand(RemoteCommands.loadSequenceTemplate("sequence", name))
            }
            RemoteTemplateRow("组合模板", sequence.setTemplates, canControl) { name ->
                controller.sendCommand(RemoteCommands.loadSequenceTemplate("set", name))
            }
            RemoteTemplateRow("目标模板", sequence.savedTargets, canControl) { name ->
                controller.sendCommand(RemoteCommands.loadSequenceTemplate("target", name))
            }
            Text(
                "点击模板名称可从 Host 模板库载入当前草稿；模板的保存与管理仍可在 Host 原生界面完成。",
                color = RemoteColors.Faint,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun RemoteTemplateRow(
    label: String,
    names: List<String>,
    enabled: Boolean,
    onLoad: (String) -> Unit
) {
    if (names.isEmpty()) return
    Text(label, color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        names.forEach { name ->
            RemoteActionButton(
                text = name,
                onClick = { onLoad(name) },
                enabled = enabled,
                modifier = Modifier.width(132.dp),
                accent = RemoteColors.Accent
            )
        }
    }
}

@Composable
private fun RemoteCheckboxRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        Text(label, color = RemoteColors.Text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GuideCard(
    canControl: Boolean,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val guide = snapshot.guide
    var exposureText by remember(guide.exposureUs) {
        mutableStateOf(formatInputNumber(guide.exposureUs / 1_000_000.0, 3))
    }
    var gainText by remember(guide.gain) { mutableStateOf(formatInputNumber(guide.gain, 2)) }
    val exposureSeconds = exposureText.toDoubleOrNull()?.takeIf { it in 0.05..5.0 }
    val gainValue = gainText.toDoubleOrNull()?.takeIf { it in -10_000.0..10_000.0 }
    var stepsText by remember(guide.calibrationSteps) { mutableStateOf(guide.calibrationSteps.toString()) }
    var distanceText by remember(guide.calibrationDistancePx) { mutableStateOf(formatInputNumber(guide.calibrationDistancePx, 1)) }
    var pulseText by remember(guide.calibrationPulseMs) { mutableStateOf(guide.calibrationPulseMs.toString()) }
    var raAggText by remember(guide.raAggressiveness) { mutableStateOf(formatInputNumber(guide.raAggressiveness, 2)) }
    var decAggText by remember(guide.decAggressiveness) { mutableStateOf(formatInputNumber(guide.decAggressiveness, 2)) }
    var minMoveText by remember(guide.minMovePx) { mutableStateOf(formatInputNumber(guide.minMovePx, 2)) }
    var decMinMoveText by remember(guide.decMinMovePx) { mutableStateOf(formatInputNumber(guide.decMinMovePx, 2)) }
    val stepsValue = stepsText.toIntOrNull()?.takeIf { it in 5..20 }
    val distanceValue = distanceText.toDoubleOrNull()?.takeIf { it in 10.0..50.0 }
    val pulseValue = pulseText.toIntOrNull()?.takeIf { it in 300..5000 }
    val raAggValue = raAggText.toDoubleOrNull()?.takeIf { it in 0.1..1.0 }
    val decAggValue = decAggText.toDoubleOrNull()?.takeIf { it in 0.1..1.0 }
    val minMoveValue = minMoveText.toDoubleOrNull()?.takeIf { it in 0.05..1.0 }
    val decMinMoveValue = decMinMoveText.toDoubleOrNull()?.takeIf { it in 0.05..1.0 }

    RemoteCard(title = "自动导星", subtitle = if (guide.connected) guide.status.ifBlank { "已连接" } else "未连接") {
        RemoteItemLine(
            "运行状态",
            when {
                guide.running -> "运行中"
                guide.calibrating -> "校准中"
                else -> "未运行"
            },
            if (guide.running) RemoteColors.Good else RemoteColors.Muted
        )
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteMetric("总 RMS", "${formatFixed(guide.totalRmsPx, 2)} px", modifier = Modifier.weight(1f))
            RemoteMetric("RA RMS", "${formatFixed(guide.raRmsPx, 2)} px", modifier = Modifier.weight(1f))
            RemoteMetric("Dec RMS", "${formatFixed(guide.decRmsPx, 2)} px", modifier = Modifier.weight(1f))
        }
        RemoteItemLine("星点", "${guide.starCount} 个 · 主星 ${if (guide.hasPrimaryStar) "已选" else "未选"}")
        RemoteItemLine("算法", guide.algorithm)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "开始导星",
                onClick = { controller.sendCommand(RemoteCommands.startGuiding()) },
                enabled = canControl && guide.connected && !guide.running,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Good
            )
            RemoteActionButton(
                text = "停止导星",
                onClick = { controller.sendCommand(RemoteCommands.setGuideRunning(false)) },
                enabled = canControl && guide.running,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Danger
            )
            RemoteActionButton(
                text = "自动选星",
                onClick = { controller.sendCommand(RemoteCommands.autoSelectGuideStar()) },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "开始校准",
                onClick = { controller.sendCommand(RemoteCommands.startGuideCalibration()) },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "清除校准",
                onClick = { controller.sendCommand(RemoteCommands.clearGuideCalibration()) },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteToggleRow(
            label = "多星导星",
            checked = guide.multiStarEnabled,
            enabled = canControl && guide.connected,
            onCheckedChange = { controller.sendCommand(RemoteCommands.setGuideMultiStar(it)) }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "导星曝光（秒）",
                value = exposureText,
                onValueChange = { exposureText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "设置导星曝光",
                onClick = {
                    exposureSeconds?.let {
                        controller.sendCommand(RemoteCommands.setGuideExposure(it * 1_000_000.0))
                    }
                },
                enabled = canControl && guide.connected && exposureSeconds != null,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "导星增益",
                value = gainText,
                onValueChange = { gainText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "设置导星增益",
                onClick = {
                    gainValue?.let { controller.sendCommand(RemoteCommands.setGuideGain(it)) }
                },
                enabled = canControl && guide.connected && gainValue != null,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteDivider()
        Text("导星校准与算法", color = RemoteColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "校准步数",
                value = stepsText,
                onValueChange = { stepsText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "距离 px",
                value = distanceText,
                onValueChange = { distanceText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "脉宽 ms",
                value = pulseText,
                onValueChange = { pulseText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteActionButton(
            text = "应用校准参数",
            onClick = {
                stepsValue?.let { controller.sendCommand(RemoteCommands.setGuideCalibrationSteps(it)) }
                distanceValue?.let { controller.sendCommand(RemoteCommands.setGuideCalibrationDistance(it)) }
                pulseValue?.let { controller.sendCommand(RemoteCommands.setGuideCalibrationPulseMs(it)) }
            },
            enabled = canControl && guide.connected && stepsValue != null && distanceValue != null && pulseValue != null,
            modifier = Modifier.fillMaxWidth(),
            accent = RemoteColors.Accent
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "RA 激进度",
                value = raAggText,
                onValueChange = { raAggText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "Dec 激进度",
                value = decAggText,
                onValueChange = { decAggText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "RA 最小移动 px",
                value = minMoveText,
                onValueChange = { minMoveText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "Dec 最小移动 px",
                value = decMinMoveText,
                onValueChange = { decMinMoveText = it },
                enabled = canControl && guide.connected,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteActionButton(
            text = "应用算法参数",
            onClick = {
                raAggValue?.let { controller.sendCommand(RemoteCommands.setGuideRaAggressiveness(it)) }
                decAggValue?.let { controller.sendCommand(RemoteCommands.setGuideDecAggressiveness(it)) }
                minMoveValue?.let { controller.sendCommand(RemoteCommands.setGuideMinMovePx(it)) }
                decMinMoveValue?.let { controller.sendCommand(RemoteCommands.setGuideDecMinMovePx(it)) }
            },
            enabled = canControl && guide.connected && raAggValue != null && decAggValue != null && minMoveValue != null && decMinMoveValue != null,
            modifier = Modifier.fillMaxWidth()
        )
        Text("RA 算法", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("IDENTITY", "HYSTERESIS", "LOW_PASS", "LOW_PASS_2", "Z_FILTER", "RESIST_SWITCH", "PREDICTIVE_RA").forEach { algorithm ->
                RemoteActionButton(
                    text = algorithm,
                    onClick = { controller.sendCommand(RemoteCommands.setGuideAlgorithm(algorithm)) },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.width(118.dp),
                    accent = if (guide.algorithm.equals(algorithm, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        Text("Dec 算法", color = RemoteColors.Muted, style = MaterialTheme.typography.labelSmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("IDENTITY", "HYSTERESIS", "LOW_PASS", "LOW_PASS_2", "Z_FILTER", "RESIST_SWITCH").forEach { algorithm ->
                RemoteActionButton(
                    text = algorithm,
                    onClick = { controller.sendCommand(RemoteCommands.setGuideDecAlgorithm(algorithm)) },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.width(118.dp),
                    accent = if (guide.decAlgorithm.equals(algorithm, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
        RemoteToggleRow(
            label = "RA 反向",
            checked = guide.reverseRa,
            enabled = canControl && guide.connected,
            onCheckedChange = { controller.sendCommand(RemoteCommands.setGuideReverseRa(it)) }
        )
        RemoteToggleRow(
            label = "Dec 反向",
            checked = guide.reverseDec,
            enabled = canControl && guide.connected,
            onCheckedChange = { controller.sendCommand(RemoteCommands.setGuideReverseDec(it)) }
        )
    }
}

@Composable
private fun StackCard(
    canControl: Boolean,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val stack = snapshot.stack
    RemoteCard(title = "实时叠加", subtitle = "Host 行星 / 深空") {
        RemoteItemLine("阶段", stack.phase, if (stack.running) RemoteColors.Good else RemoteColors.Muted)
        RemoteItemLine("目标类型", stack.target)
        RemoteItemLine("接收 / 接受 / 拒绝 / 丢弃", "${stack.received} / ${stack.accepted} / ${stack.rejected} / ${stack.dropped}")
        RemoteItemLine("星点 / RMS", "${stack.stars} · ${formatFixed(stack.rmsPixels, 2)} px")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "开始叠加",
                onClick = { controller.sendCommand(RemoteCommands.startLiveStack()) },
                enabled = canControl && !stack.active,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Good
            )
            RemoteActionButton(
                text = "暂停叠加",
                onClick = { controller.sendCommand(RemoteCommands.pauseLiveStack()) },
                enabled = canControl && stack.running,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("DEEP_SKY" to "深空叠加", "PLANETARY" to "行星叠加").forEach { (target, label) ->
                RemoteActionButton(
                    text = label,
                    onClick = {
                        controller.sendCommand(RemoteCommands.setLiveStackTarget(target, resetConfirmed = false))
                    },
                    enabled = canControl,
                    modifier = Modifier.weight(1f),
                    accent = if (stack.target.equals(target, ignoreCase = true)) RemoteColors.Accent else null
                )
            }
        }
    }
}

@Composable
private fun SolveAndToolsCard(
    canControl: Boolean,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController
) {
    val polar = snapshot.polarSolve
    val plate = snapshot.plateSolve
    var focalText by remember(plate.hints.focalLengthMm, polar.fovWidthDeg) {
        mutableStateOf(formatInputNumber(plate.hints.focalLengthMm ?: 0.0, 2))
    }
    var pixelText by remember(plate.hints.pixelSizeUm) {
        mutableStateOf(formatInputNumber(plate.hints.pixelSizeUm ?: 0.0, 3))
    }
    val focal = focalText.toDoubleOrNull()?.takeIf { it > 0.0 }
    val pixel = pixelText.toDoubleOrNull()?.takeIf { it > 0.0 }
    RemoteCard(title = "解析与极轴辅助", subtitle = "Host 计算") {
        RemoteItemLine(
            "盲解 / 解析状态",
            plate.status + (plate.message?.let { " · $it" } ?: ""),
            if (plate.status == "READY") RemoteColors.Good else RemoteColors.Muted
        )
        if (plate.matchedStars > 0) {
            RemoteItemLine(
                "解析结果",
                "${plate.matchedStars} 星 · RA ${plate.raHms ?: formatFixed(plate.raDeg ?: 0.0, 4)} · Dec ${plate.decDms ?: formatFixed(plate.decDeg ?: 0.0, 4)}"
            )
            RemoteItemLine(
                "像场",
                "${formatFixed(plate.fovWidthDeg ?: 0.0, 3)}° × ${formatFixed(plate.fovHeightDeg ?: 0.0, 3)}° · 旋转 ${formatFixed(plate.rotationDeg ?: 0.0, 2)}°"
            )
        }
        RemoteActionButton(
            text = "解析当前画面",
            onClick = { controller.sendCommand(RemoteCommands.captureAndSolveCurrentFrame()) },
            enabled = canControl && snapshot.camera.connected,
            modifier = Modifier.fillMaxWidth(),
            accent = RemoteColors.Accent
        )
        RemoteDivider()
        RemoteItemLine(
            "极轴样本解算",
            polar.status + (polar.message?.let { " · $it" } ?: ""),
            if (polar.status == "READY") RemoteColors.Good else RemoteColors.Muted
        )
        if (polar.matchedStars > 0) {
            RemoteItemLine("匹配星点", polar.matchedStars.toString())
            RemoteItemLine(
                "视场 / 比例",
                "${formatFixed(polar.fovWidthDeg ?: 0.0, 3)}° × ${formatFixed(polar.fovHeightDeg ?: 0.0, 3)}° · ${formatFixed(polar.arcsecPerPixel ?: 0.0, 2)}″/px"
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "焦距（mm）",
                value = focalText,
                onValueChange = { focalText = it },
                enabled = canControl && snapshot.camera.connected,
                modifier = Modifier.weight(1f)
            )
            RemoteNumberField(
                label = "像元（μm）",
                value = pixelText,
                onValueChange = { pixelText = it },
                enabled = canControl && snapshot.camera.connected,
                modifier = Modifier.weight(1f)
            )
        }
        RemoteActionButton(
            text = "采集极轴样本并由 Host 解算",
            onClick = {
                if (focal != null && pixel != null) {
                    controller.sendCommand(
                        RemoteCommands.capturePolarSolve(
                            focalLengthMm = focal,
                            pixelSizeUm = pixel
                        )
                    )
                }
            },
            enabled = canControl && snapshot.camera.connected && focal != null && pixel != null,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            "极轴解算由 Host 拍摄、解算并保存误差建议。完整调整流程仍可在 Host 完成。",
            color = RemoteColors.Faint,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
private fun SolarCard(
    canControl: Boolean,
    snapshot: RemoteSnapshot,
    controller: RemoteWorkspaceController,
    solarManualDirection: String?
) {
    val solar = snapshot.solarScan
    val manualTrial = solar.manualTrialPreparing || solar.manualTrialRecording
    val solarMoveEnabled = canControl && !solar.busy
    var repeatCountText by remember(solar.manualTrialRecording) { mutableStateOf("2") }
    val repeatCount = repeatCountText.toIntOrNull()?.takeIf { it in 2..200 }
    RemoteCard(title = "太阳线扫", subtitle = "Host 采集与重建") {
        RemoteItemLine("阶段", solar.phase, if (solar.busy) RemoteColors.Warn else RemoteColors.Muted)
        if (solar.message != null) {
            RemoteItemLine("消息", solar.message, RemoteColors.Warn)
        }
        if (solar.totalLegs > 0) {
            RemoteItemLine("进度", "第 ${solar.currentLeg}/${solar.totalLegs} 段 · 已完成 ${solar.completedLegs}")
            RemoteProgressBar(solar.progress.toFloat(), RemoteColors.Warn)
        }
        RemoteItemLine("狭缝模式", solar.slitMode)
        if (solar.lastManualTrialName != null) {
            RemoteItemLine("最近手动试验", solar.lastManualTrialName)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("AUTO" to "自动", "MONITOR" to "监测", "OFF" to "关闭").forEach { (mode, label) ->
                RemoteActionButton(
                    text = label,
                    onClick = { controller.sendCommand(RemoteCommands.solarSetSlitMode(mode)) },
                    enabled = canControl,
                    modifier = Modifier.weight(1f),
                    accent = if (solar.slitMode == mode) RemoteColors.Accent else null
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "向西试验",
                onClick = { controller.sendCommand(RemoteCommands.solarStartTrial("WEST")) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "向东试验",
                onClick = { controller.sendCommand(RemoteCommands.solarStartTrial("EAST")) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "中心太阳",
                onClick = { controller.sendCommand(RemoteCommands.solarCenter()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "准备手动试验",
                onClick = { controller.sendCommand(RemoteCommands.solarPrepareManualTrial()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "录制手动试验",
                onClick = { controller.sendCommand(RemoteCommands.solarStartManualRecording()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "完成手动试验",
                onClick = { controller.sendCommand(RemoteCommands.solarFinishManualTrial()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
        }
        if (solar.manualTrialPreparing || solar.manualTrialRecording) {
            RemoteDivider()
            Text(
                if (solarManualDirection != null) {
                    "太阳手动移动：${solarManualDirection}"
                } else {
                    "太阳手动试验移动使用 Host 1.5 秒租约，松手或切页自动释放。"
                },
                color = if (solarManualDirection != null) RemoteColors.Warn else RemoteColors.Muted,
                style = MaterialTheme.typography.labelSmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RemoteHoldButton(
                    label = "西 W",
                    enabled = solarMoveEnabled,
                    onStart = { controller.startSolarManualMove("WEST") },
                    onStop = controller::stopSolarManualMove
                )
                Text("   ", style = MaterialTheme.typography.bodySmall)
                RemoteHoldButton(
                    label = "东 E",
                    enabled = solarMoveEnabled,
                    onStart = { controller.startSolarManualMove("EAST") },
                    onStop = controller::stopSolarManualMove
                )
            }
        } else if (solarMoveEnabled) {
            RemoteDivider()
            Text(
                "太阳调试移动",
                color = RemoteColors.Muted,
                style = MaterialTheme.typography.labelSmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RemoteHoldButton(
                    label = "东 E",
                    enabled = solarMoveEnabled,
                    onStart = { controller.startSolarManualMove("EAST") },
                    onStop = controller::stopSolarManualMove,
                    size = 54.dp
                )
                Text(" ", style = MaterialTheme.typography.bodySmall)
                RemoteHoldButton(
                    label = "西 W",
                    enabled = solarMoveEnabled,
                    onStart = { controller.startSolarManualMove("WEST") },
                    onStop = controller::stopSolarManualMove,
                    size = 54.dp
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteNumberField(
                label = "自动往复次数",
                value = repeatCountText,
                onValueChange = { repeatCountText = it },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "启动自动往复",
                onClick = {
                    repeatCount?.let {
                        controller.sendCommand(RemoteCommands.solarStartReciprocating(it))
                    }
                },
                enabled = canControl && repeatCount != null,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Accent
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            RemoteActionButton(
                text = "离开手动准备",
                onClick = { controller.sendCommand(RemoteCommands.solarLeaveManualPreparation()) },
                enabled = canControl,
                modifier = Modifier.weight(1f)
            )
            RemoteActionButton(
                text = "取消任务",
                onClick = { controller.sendCommand(RemoteCommands.solarCancel()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Danger
            )
            RemoteActionButton(
                text = "取消并停止硬件",
                onClick = { controller.sendCommand(RemoteCommands.solarCancelHardware()) },
                enabled = canControl,
                modifier = Modifier.weight(1f),
                accent = RemoteColors.Danger
            )
        }
        Text(
            "太阳线扫的采集、SER 写入、解算和重建全部由 Host 完成。远程端只负责下发操作和查看结果。",
            color = RemoteColors.Faint,
            style = MaterialTheme.typography.labelSmall
        )
    }
}
