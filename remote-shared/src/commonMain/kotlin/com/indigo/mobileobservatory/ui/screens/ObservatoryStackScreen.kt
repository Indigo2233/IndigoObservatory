package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.indigo.mobileobservatory.stacking.LiveStackPhase
import com.indigo.mobileobservatory.stacking.StackTarget
import com.indigo.mobileobservatory.ui.components.RecordLimitSelector
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryStackScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    advancedSlot: (@Composable () -> Unit)? = null,
    postStackSlot: (@Composable () -> Unit)? = null,
    onSelectPreview: (Boolean?) -> Unit = {},
    onFullscreen: ((ImageBitmap) -> Unit)? = null,
    accumulatedPreview: @Composable () -> ImageBitmap? = { state.preview },
    preview: @Composable () -> ImageBitmap? = { state.preview }
) {
    val stack = state.stack
    val canControl = state.canControl && state.capabilities.liveStack
    val phase = LiveStackPhase.entries.firstOrNull { it.name.equals(stack.phase, true) } ?: LiveStackPhase.EMPTY
    val target = StackTarget.entries.firstOrNull { it.name.equals(stack.target, true) } ?: StackTarget.DEEP_SKY
    val canSwitch = canControl && !stack.targetLocked
    var pendingTarget by remember(target, state.mount.controlEpoch, stack.generation, canControl) {
        mutableStateOf<StackTarget?>(null)
    }
    var previewChoice by remember(state.mount.sessionId, target, stack.generation) {
        mutableStateOf<Boolean?>(null)
    }
    val showStack = previewChoice ?: (stack.accepted > 0 && phase != LiveStackPhase.EMPTY)
    DisposableEffect(showStack) {
        onSelectPreview(showStack)
        onDispose { onSelectPreview(null) }
    }
    pendingTarget?.let { choice ->
        StackTargetChangeDialog(choice, canSwitch, onCancel = { pendingTarget = null }) {
            pendingTarget = null
            actions.tasks.setLiveStackTarget(choice.name, resetConfirmed = true)
        }
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.canControl) {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        StackTargetTabs(target, enabled = canSwitch) { choice ->
            if (choice != target) {
                if (phase != LiveStackPhase.EMPTY || stack.hasResult) pendingTarget = choice
                else actions.tasks.setLiveStackTarget(choice.name)
            }
        }
        StackPreview(preview, previewSlot, onFullscreen)

        val camera = state.camera
        val workbench = stack.workbench?.takeIf { canControl }
        if (workbench != null) key(state.mount.controlEpoch, state.mount.sessionId, target, stack.generation) {
            LiveCalibrationEntry(state, workbench, target, phase, actions)
        }
        val readiness = when {
            !canControl -> null
            workbench?.readiness != null -> stackMessage(workbench.readiness)
            !camera.connected -> stringResource(Res.string.stack_reason_camera)
            camera.previewPaused -> stringResource(Res.string.stack_capture_paused)
            camera.autoExposureMode != "OFF" -> stringResource(Res.string.stack_reason_ae)
            stack.targetLocked -> stringResource(Res.string.stack_reason_busy)
            else -> null
        }
        val atCaptureLimit = phase == LiveStackPhase.PAUSED && stack.reason == "capture_limit_reached"
        key(state.mount.controlEpoch, state.mount.sessionId) {
            LiveStackControls(
                phase = phase,
                generation = stack.generation,
                accepted = stack.accepted.toLong(),
                exposureSeconds = stack.exposureSeconds,
                recordedFrames = camera.recording.frameCount.takeIf { camera.recording.active },
                atCaptureLimit = atCaptureLimit,
                readiness = readiness,
                showStack = showStack,
                enabled = canControl,
                calibrationBusy = stack.targetLocked,
                hasResult = stack.hasResult,
                onStart = actions.tasks::startLiveStack,
                onPause = actions.tasks::pauseLiveStack,
                onReset = actions.tasks::resetLiveStack,
                onToggleDisplay = { previewChoice = !showStack },
                limitActions = {
                    if (canControl) {
                        RecordLimitSelector(
                            camera.recording.limit, actions.capture::setRecordLimit,
                            stack.accepted, stack.exposureSeconds, limitPaused = false,
                            onContinueWithoutLimit = actions.capture::continueAfterRecordLimit
                        ) { open ->
                            OutlinedButton(onClick = open) { Text(stringResource(Res.string.stack_change_limit)) }
                        }
                        Button(onClick = actions.capture::continueAfterRecordLimit) {
                            Text(stringResource(Res.string.capture_limit_continue))
                        }
                    }
                }
            ) {
                Text(stringResource(if (target == StackTarget.PLANETARY) Res.string.stack_live_planetary_intro
                    else Res.string.stack_eaa_intro), style = MaterialTheme.typography.bodySmall)
                if (canControl) {
                    TextButton(onClick = actions.navigation::openCapture) {
                        Text(stringResource(Res.string.stack_camera_settings))
                    }
                }
                if (workbench != null) LiveStackSettings(state, workbench, actions, target, phase)
                LiveStackStats(
                    target, stack.received.toLong(), stack.accepted.toLong(), stack.rejected.toLong(),
                    stack.dropped.toLong(), stack.exposureSeconds, stack.stars, stack.rmsPixels, stack.rotationDegrees
                )
                if (!atCaptureLimit) stack.reason?.takeIf(String::isNotBlank)?.let {
                    Text(stackMessage(it), color = MaterialTheme.colorScheme.tertiary)
                }
                if (phase == LiveStackPhase.RESET_REQUIRED && stack.reason != "REFERENCE_RESTART_REQUIRED") {
                    Text(stringResource(Res.string.stack_reset_required))
                }
                advancedSlot?.invoke()
            }
        }
        if (workbench != null) key(state.mount.controlEpoch, state.mount.sessionId, target, stack.generation) {
            LiveStackResults(state, workbench, target, actions, accumulatedPreview) { previewChoice = true }
        }
        postStackSlot?.invoke()
    }
}

@Composable
private fun StackPreview(
    preview: @Composable () -> ImageBitmap?,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)?,
    onFullscreen: ((ImageBitmap) -> Unit)?
) {
    val previewImage = preview()
    val previewModifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 9f)
        .clip(RoundedCornerShape(12.dp))
    if (previewSlot != null) {
        previewSlot(previewModifier, previewImage)
    } else {
        Box(
            modifier = previewModifier
                .background(Color.Black)
                .testTag("stack-preview")
        ) {
            if (previewImage != null) {
                Image(
                    bitmap = previewImage,
                    contentDescription = stringResource(Res.string.observatory_stack_preview),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                if (onFullscreen != null) {
                    IconButton(onClick = { onFullscreen(previewImage) },
                        modifier = Modifier.align(Alignment.TopEnd).testTag("stack-fullscreen-open")) {
                        Icon(Icons.Default.Fullscreen, stringResource(Res.string.observatory_capture_fullscreen),
                            tint = Color.White)
                    }
                }
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Default.Layers,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        stringResource(Res.string.observatory_stack_preview),
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
