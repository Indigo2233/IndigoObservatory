package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

@Composable fun stackTargetLabel(target: StackTarget): String = stringResource(
    if (target == StackTarget.PLANETARY) Res.string.stack_target_planetary else Res.string.stack_target_deep_sky)

/** The same subject choice is available in both acquisition and post-processing workflows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun StackTargetTabs(selected: StackTarget, enabled: Boolean = true, onSelect: (StackTarget) -> Unit) {
    val targets = listOf(StackTarget.PLANETARY, StackTarget.DEEP_SKY)
    PrimaryTabRow(selectedTabIndex = targets.indexOf(selected)) {
        targets.forEach { target -> Tab(selected = target == selected, enabled = enabled,
            onClick = { onSelect(target) }, text = { Text(stackTargetLabel(target)) },
            modifier = Modifier.testTag("stack-target-${target.name}")) }
    }
}

@Composable
fun StackTargetChangeDialog(choice: StackTarget, enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(Res.string.stack_change_target_title, stackTargetLabel(choice))) },
        text = { Text(stringResource(Res.string.stack_change_target_body)) },
        confirmButton = {
            TextButton(enabled = enabled, onClick = onConfirm) { Text(stringResource(Res.string.stack_change_target_confirm)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(Res.string.cancel)) } }
    )
}

@Composable
fun StackDiscardDialog(live: Boolean, enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onCancel,
        title = { Text(stringResource(if (live) Res.string.stack_reset else Res.string.stack_discard_title)) },
        text = { Text(stringResource(if (live) Res.string.stack_discard_live else Res.string.stack_discard_offline)) },
        confirmButton = { TextButton(onClick = onConfirm, enabled = enabled) { Text(stringResource(Res.string.media_edit_discard)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(Res.string.cancel)) } })
}

@Composable
fun stackLivePhase(phase: LiveStackPhase) = stringResource(when (phase) {
    LiveStackPhase.EMPTY -> Res.string.stack_phase_empty; LiveStackPhase.RUNNING -> Res.string.stack_phase_running
    LiveStackPhase.PAUSING -> Res.string.stack_phase_pausing; LiveStackPhase.PAUSED -> Res.string.stack_phase_paused
    LiveStackPhase.RESET_REQUIRED -> Res.string.stack_phase_reset_required; LiveStackPhase.FAILED -> Res.string.stack_phase_failed
    LiveStackPhase.CLOSED -> Res.string.stack_phase_closed
})

@Composable
fun LiveStackControls(
    phase: LiveStackPhase,
    generation: Long,
    accepted: Long,
    exposureSeconds: Double,
    recordedFrames: Int?,
    atCaptureLimit: Boolean,
    readiness: String?,
    showStack: Boolean,
    enabled: Boolean,
    calibrationBusy: Boolean,
    hasResult: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onReset: () -> Unit,
    onToggleDisplay: () -> Unit,
    limitActions: @Composable () -> Unit,
    qualityDetails: @Composable () -> Unit
) {
    var confirmReset by remember(generation, enabled) { mutableStateOf(false) }
    if (confirmReset) StackDiscardDialog(live = true, enabled = enabled,
        onCancel = { confirmReset = false }, onConfirm = { confirmReset = false; onReset() })
    var details by rememberSaveable { mutableStateOf(false) }
    val blocked = readiness != null || !enabled
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (phase == LiveStackPhase.EMPTY) stackLivePhase(phase)
                        else stringResource(Res.string.stack_eaa_summary, accepted, formatDecimal(exposureSeconds, 1)),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        atCaptureLimit -> stringResource(Res.string.capture_limit_paused_hint)
                        readiness != null -> readiness
                        phase != LiveStackPhase.EMPTY -> stackLivePhase(phase)
                        else -> stringResource(Res.string.stack_eaa_ready)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blocked && !atCaptureLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = if (atCaptureLimit) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (recordedFrames != null) Text(
                stringResource(Res.string.stack_recording_parallel, recordedFrames),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (atCaptureLimit) limitActions()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            when (phase) {
                LiveStackPhase.EMPTY -> Button(onClick = onStart, enabled = !blocked && !calibrationBusy,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1.35f), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.stack_start), maxLines = 1)
                }
                LiveStackPhase.RUNNING -> Button(onClick = onPause, enabled = enabled,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1.35f), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Default.Pause, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.stack_pause), maxLines = 1)
                }
                LiveStackPhase.PAUSED -> if (!atCaptureLimit) Button(onClick = onStart, enabled = enabled,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.weight(1.35f), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.stack_resume), maxLines = 1)
                }
                else -> Unit
            }
            FilterChip(selected = !showStack, onClick = { if (showStack) onToggleDisplay() },
                shape = MaterialTheme.shapes.small,
                label = { Text(stringResource(Res.string.stack_single), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            FilterChip(selected = showStack, onClick = { if (!showStack) onToggleDisplay() },
                shape = MaterialTheme.shapes.small,
                label = { Text(stringResource(Res.string.stack_accumulated), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (phase != LiveStackPhase.EMPTY) OutlinedButton(enabled = enabled, onClick = {
                if (accepted > 0 || hasResult) confirmReset = true else onReset()
            },
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text(stringResource(Res.string.stack_reset), maxLines = 1)
            }
        }
        TextButton(onClick = { details = !details }, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(Res.string.stack_quality_details))
            Icon(if (details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp))
        }
    }
    if (details) qualityDetails()
}

@Composable
fun LiveStackStats(
    target: StackTarget, received: Long, accepted: Long, rejected: Long, dropped: Long,
    exposureSeconds: Double, stars: Int, rmsPixels: Double, rotationDegrees: Double
) {
    Text(if (target == StackTarget.DEEP_SKY) stringResource(Res.string.stack_live_stats, received, accepted,
        rejected, dropped, formatDecimal(exposureSeconds, 2), stars, formatDecimal(rmsPixels, 3), formatDecimal(rotationDegrees, 2))
        else stringResource(Res.string.stack_live_planetary_stats, received, accepted, rejected, dropped),
        style = MaterialTheme.typography.bodyMedium)
}
