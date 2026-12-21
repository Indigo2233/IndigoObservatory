package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

data class ObservatoryCalibrationBlockerUi(
    val message: String,
    val testTag: String? = null,
    val onClick: (() -> Unit)? = null
)

/** Shared blocker control used by the native calibration wizard and remote measurement page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObservatoryCalibrationBlockerList(
    blockers: List<ObservatoryCalibrationBlockerUi>,
    modifier: Modifier = Modifier
) {
    if (blockers.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blockers.forEach { blocker ->
            val tagModifier = if (blocker.testTag == null) Modifier else Modifier.testTag(blocker.testTag)
            if (blocker.onClick == null) {
                Text(
                    blocker.message,
                    color = MaterialTheme.colorScheme.error,
                    modifier = tagModifier
                )
            } else {
                OutlinedButton(
                    onClick = blocker.onClick,
                    modifier = tagModifier,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(blocker.message)
                }
            }
        }
    }
}

@Composable
fun ObservatoryPreparationScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onOpenHorizonProfile: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatoryCard(title = stringResource(Res.string.observatory_sky_prepare)) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_find_with_scope),
                onClick = actions.navigation::openFindWithScope,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_tool_plate_solve),
                onClick = actions.navigation::openPlateSolve,
                enabled = state.capabilities.plateSolve,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_tool_polar_alignment),
                onClick = actions.navigation::openPolarSolve,
                enabled = state.capabilities.polarSolve,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_sky_calibration),
                onClick = actions.navigation::openPointingCalibration,
                modifier = Modifier.fillMaxWidth()
            )
            onOpenHorizonProfile?.let { openHorizon ->
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_tool_horizon_profile),
                    onClick = openHorizon,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_mount)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_connected),
                if (state.mount.connected) stringResource(Res.string.observatory_equipment_device_connected)
                else stringResource(Res.string.observatory_mount_disconnected)
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_tracking),
                if (state.mount.trackingEnabled == true) stringResource(Res.string.observatory_mount_tracking_on)
                else stringResource(Res.string.observatory_mount_tracking_off)
            )
        }
    }
}

/** Shared top bar and return contract for the native calibration wizard and remote measurement page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObservatoryPointingCalibrationTaskScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit
) {
    val background = MaterialTheme.colorScheme.background
    val foreground = MaterialTheme.colorScheme.onBackground
    Scaffold(
        modifier = modifier,
        containerColor = background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background,
                    titleContentColor = foreground,
                    navigationIconContentColor = foreground
                ),
                title = {
                    Text(
                        title,
                        maxLines = 1,
                        fontWeight = FontWeight.Bold,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, stringResource(Res.string.observatory_back))
                    }
                }
            )
        },
        content = content
    )
}

@Composable
fun ObservatoryPointingCalibrationPage(
    title: String,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    ObservatoryPointingCalibrationTaskScaffold(
        title = title,
        onBack = onBack,
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ObservatoryPointingCalibrationScreen(state = state, actions = actions)
        }
    }
}

@Composable
fun ObservatoryPointingCalibrationScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    val plate = state.plateSolve
    val tracker = remember(state.mount.sessionId, state.mount.controlEpoch) {
        ObservatoryPushToRequestTracker(ObservatoryPushToScope(
            sessionKey = state.mount.sessionId,
            controlEpoch = state.mount.controlEpoch,
            pageId = null,
            targetKey = "pointing-calibration"
        ))
    }
    ObservatoryTrackPushToRequest(tracker = tracker, plate = plate, canControl = state.canControl)
    val blocker = state.solveBlocker(ownRequestInProgress = tracker.pending)
    val blockerMessage = if (blocker != null) blocker.message() else null
    val blockerList = if (blocker != null && blockerMessage != null) {
        listOf(ObservatoryCalibrationBlockerUi(
            message = blockerMessage,
            testTag = "pointing-blocker-${blocker.name}"
        ))
    } else emptyList()
    val busy = tracker.pending
    val hints = plate.hints
    val result = when {
        tracker.failure != null || tracker.failureMessage != null -> ObservatoryPushToResultUi(
            state = ObservatoryPushToSolveState.FAILED,
            message = tracker.failure.message(tracker.failureMessage),
            fresh = false
        )
        tracker.matches(plate.sequence, plate.status) -> plate.toPushToResultUi()
        else -> ObservatoryPushToResultUi()
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatoryCard(title = stringResource(Res.string.observatory_sky_calibration)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_pointing_host_camera),
                if (state.camera.connected) state.camera.name ?: stringResource(Res.string.observatory_equipment_device_connected)
                else stringResource(Res.string.observatory_camera_disconnected)
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount),
                if (state.mount.connected) stringResource(Res.string.observatory_equipment_device_connected)
                else stringResource(Res.string.observatory_mount_disconnected)
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount_tracking),
                if (state.mount.trackingEnabled == true) stringResource(Res.string.observatory_mount_tracking_on)
                else stringResource(Res.string.observatory_mount_tracking_off)
            )
            hints.focalLengthMm?.let { focal ->
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_solve_focal),
                    "${formatDecimal(focal, 2)} mm"
                )
            }
            ObservatoryCalibrationBlockerList(blockerList)
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    stringResource(Res.string.observatory_pointing_solving),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_solve_current),
                onClick = {
                    if (blocker == null && !tracker.pending) {
                        val generation = tracker.begin()
                        actions.requestCurrentFrameSolve(
                            state = state,
                            searchRadiusDeg = 30.0,
                            onStarted = { sequence -> tracker.dispatched(generation, sequence) },
                            onUnconfirmed = {
                                tracker.fail(generation, ObservatoryPushToFailure.UNCONFIRMED)
                            }
                        )
                    }
                },
                enabled = blocker == null && !busy,
                busy = busy,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth().testTag("pointing-solve")
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_tool_plate_solve),
                onClick = actions.navigation::openPlateSolve,
                enabled = state.capabilities.plateSolve,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (result.hasResult) {
            ObservatoryPushToResultCard(result)
        } else {
            ObservatoryCard(title = stringResource(Res.string.observatory_solve_result)) {
                Text(
                    stringResource(Res.string.observatory_solve_no_result),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        ObservatoryCard(title = stringResource(Res.string.observatory_pointing_calibration_steps)) {
            Text(
                stringResource(Res.string.observatory_pointing_step_measure),
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                stringResource(Res.string.observatory_pointing_measure_only),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(Res.string.observatory_pointing_step_save),
                style = MaterialTheme.typography.titleSmall
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_pointing_save),
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth().testTag("pointing-save-unavailable")
            )
            Text(
                stringResource(Res.string.observatory_pointing_save_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                stringResource(Res.string.observatory_pointing_host_reference),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            hints.pixelSizeUm?.let { pixel ->
                Text(
                    "${stringResource(Res.string.observatory_solve_sensor_pixel_size_um)}: " +
                        "${formatDecimal(pixel, 3)} µm",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
