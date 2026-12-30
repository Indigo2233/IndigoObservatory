package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.*
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource

@Composable
fun HostCenterRepair(issue: CenteringIssue, onDismiss: () -> Unit, onGuide: () -> Unit) {
    val canGuide = issue in setOf(CenteringIssue.PREVIEW, CenteringIssue.GUIDING,
        CenteringIssue.EXPOSURE, CenteringIssue.SAME_CAMERA)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(issue.label()) },
        text = if (!canGuide) ({ Text(stringResource(Res.string.aux_on_host)) }) else null,
        confirmButton = {
            TextButton(onClick = if (canGuide) onGuide else onDismiss) {
                Text(stringResource(if (canGuide) Res.string.guiding else Res.string.ok))
            }
        },
        dismissButton = if (canGuide) ({
            TextButton(onDismiss) { Text(stringResource(Res.string.cancel)) }
        }) else null
    )
}

/** Show an exposure snapshot, never a live arrival or an instruction calculated by the client. */
@Composable
private fun AuxiliaryPushSampleUi.asGuideResult(): ObservatoryPushToResultUi {
    val horizontal = if (deltaAzDeg == null) stringResource(Res.string.aux_zenith)
        else stringResource(if (deltaAzDeg < 0) Res.string.aux_toward_left else Res.string.aux_toward_right,
            formatDecimal(abs(deltaAzDeg), 2))
    val vertical = stringResource(if (deltaAltDeg < 0) Res.string.aux_down else Res.string.aux_up,
        formatDecimal(abs(deltaAltDeg), 2))
    return ObservatoryPushToResultUi(
        state = ObservatoryPushToSolveState.READY, fresh = false,
        timeText = formatStarMapTime(utcMs),
        separationText = formatDecimal(separationDeg, 2) + "° ± " + formatDecimal(uncertaintyDeg, 2) + "°",
        message = horizontal + " · " + vertical + "\n" + stringResource(Res.string.aux_retake)
    )
}

@Composable
fun HostAuxiliaryPushTo(
    scope: ObservatoryPushToScope,
    projection: AuxiliaryPointingUi,
    target: ObservatoryTargetUi?,
    plate: ObservatoryPlateSolveUi,
    trackingEnabled: Boolean?,
    canControl: Boolean,
    onBack: () -> Unit,
    onChangeTarget: () -> Unit,
    onGuide: () -> Unit,
    dispatch: (Boolean, (Long?) -> Unit) -> Unit,
    settingsContent: @Composable () -> Unit,
    exposureUs: Float? = null,
    notice: (@Composable () -> Unit)? = null,
    controls: @Composable (Boolean) -> Unit
) {
    var tracking by remember(scope, trackingEnabled) { mutableStateOf(trackingEnabled == true) }
    var repair by remember(scope, canControl) { mutableStateOf<CenteringIssue?>(null) }
    val tracker = remember(scope, projection.camera, tracking, canControl) { ObservatoryPushToRequestTracker(scope) }
    ObservatoryTrackPushToRequest(tracker, plate, canControl)
    val result = when {
        tracker.failure != null || tracker.failureMessage != null -> ObservatoryPushToResultUi(
            state = ObservatoryPushToSolveState.FAILED, message = tracker.failure.message(tracker.failureMessage), fresh = false)
        tracker.matches(plate.sequence, plate.status) && plate.auxiliaryCamera == projection.camera -> {
            if (plate.status == "READY") plate.pushSample?.asGuideResult() ?: ObservatoryPushToResultUi()
            else plate.toPushToResultUi()
        }
        tracker.pending -> ObservatoryPushToResultUi(state = ObservatoryPushToSolveState.SOLVING)
        else -> ObservatoryPushToResultUi()
    }
    repair?.let { HostCenterRepair(it, { repair = null }, { repair = null; onGuide() }) }
    val issue = projection.pushIssue.takeUnless { tracker.pending }
    val blockers = when {
        target?.hasPosition != true -> listOf(ObservatoryPushToNotice(stringResource(Res.string.observatory_push_to_no_position),
            stringResource(Res.string.observatory_push_to_change_target), onChangeTarget))
        issue != null && issue != CenteringIssue.BUSY ->
            listOf(ObservatoryPushToNotice(projection.camera, issue.label()) { repair = issue })
        issue != null -> listOf(ObservatoryPushToNotice(issue.label()))
        else -> emptyList()
    }
    val enabled = blockers.isEmpty() && !tracker.pending && canControl &&
        plate.status != "SOLVING" && plate.status != "CAPTURING"
    ObservatoryMainCameraPushToScreen(
        title = target?.name.orEmpty(), result = result, blockers = blockers, onBack = onBack,
        onChangeTarget = onChangeTarget, solving = tracker.pending, canSolve = enabled,
        onSolve = {
            if (enabled && !tracker.pending) {
                val generation = tracker.begin()
                dispatch(tracking) { sequence ->
                    if (sequence != null && sequence > 0) tracker.dispatched(generation, sequence)
                    else tracker.fail(generation, ObservatoryPushToFailure.UNCONFIRMED)
                }
            }
        },
        modifier = Modifier.fillMaxSize(), notice = notice,
        notices = if (issue == null) listOf(ObservatoryPushToNotice(projection.camera)) else emptyList(),
        solveLabel = stringResource(if (result.hasResult) Res.string.observatory_push_to_retake else Res.string.aux_camera_measure),
        emptyHint = stringResource(Res.string.aux_hold_still),
        mountControls = { controls(tracker.pending) },
        settingsContent = {
            settingsContent()
            ObservatoryPushToTargetCard(target = target, onClick = null)
            AuxiliaryPushSettings(exposureUs, tracking, enabled = canControl && !tracker.pending,
                onTrackingChange = { tracking = it }, onGuide = onGuide)
        }
    )
}

/** Keep the same settings order. Hosts without idle-only writes edit exposure in the guide page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AuxiliaryPushSettings(
    exposureUs: Float?,
    tracking: Boolean,
    enabled: Boolean,
    onTrackingChange: (Boolean) -> Unit,
    onIdleExposure: ((Float) -> Unit)? = null,
    exposureEnabled: Boolean = true,
    onGuide: (() -> Unit)? = null
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val duration = exposureUs?.takeIf { it > 0f }?.let { " · " + formatDecimal(it / 1_000_000.0, 2) + " s" }
        Text(stringResource(Res.string.guide_exposure) + duration.orEmpty(), Modifier.padding(vertical = 10.dp))
        if (onIdleExposure != null) {
            listOf(.5f, 1f, 2f).forEach { seconds ->
                FilterChip(exposureUs != null && abs(exposureUs / 1_000_000f - seconds) < .01f,
                    { onIdleExposure(seconds * 1_000_000f) }, enabled = enabled && exposureEnabled,
                    label = { Text("${seconds}s") }, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("aux-exposure-$seconds"))
            }
        } else if (onGuide != null) {
            TextButton(onClick = onGuide, enabled = enabled, modifier = Modifier.testTag("aux-open-guide")) {
                Text(stringResource(Res.string.guiding))
            }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("aux-tracking").toggleable(
        tracking, enabled = enabled, role = Role.Checkbox, onValueChange = onTrackingChange
    ), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(tracking, onCheckedChange = null, enabled = enabled)
        Text(stringResource(Res.string.aux_tracking), Modifier.padding(8.dp))
    }
}
