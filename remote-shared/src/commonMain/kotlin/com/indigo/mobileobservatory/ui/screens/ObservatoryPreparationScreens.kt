package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryPreparationScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatoryCard(title = stringResource(Res.string.observatory_sky_prepare)) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_find_with_scope),
                onClick = actions.navigation::openStarMap,
                enabled = state.capabilities.starMap,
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

@Composable
fun ObservatoryPointingCalibrationScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier
) {
    val canControl = state.canControl && state.capabilities.plateSolve
    val hints = state.plateSolve.hints
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatoryCard(title = stringResource(Res.string.observatory_sky_calibration)) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_mount),
                if (state.mount.connected) stringResource(Res.string.observatory_equipment_device_connected)
                else stringResource(Res.string.observatory_mount_disconnected)
            )
            ObservatoryItemLine(
                stringResource(Res.string.observatory_camera),
                if (state.camera.connected) state.camera.name ?: state.camera.state
                else stringResource(Res.string.observatory_camera_disconnected)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_solve_current),
                onClick = {
                    actions.tasks.captureAndSolveCurrentFrame(
                        focalLengthMm = hints.focalLengthMm,
                        pixelSizeUm = hints.pixelSizeUm,
                        blindFallback = false,
                        searchRadiusDeg = 30.0
                    )
                },
                enabled = canControl && state.camera.connected,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_tool_plate_solve),
                onClick = actions.navigation::openPlateSolve,
                enabled = state.capabilities.plateSolve,
                modifier = Modifier.fillMaxWidth()
            )
        }
        SolveResultCard(state.plateSolve)
    }
}

