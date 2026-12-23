package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.indigo.mobileobservatory.mount.MountConnectionState
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.ui.components.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import com.indigo.mobileobservatory.R

@Composable
internal fun ObservatoryDeviceBar(viewModel: CameraViewModel, redNightMode: Boolean,
    onRedNightModeChange: (Boolean) -> Unit, onSettings: () -> Unit, onDevice: (String) -> Unit,
    onAssistant: (() -> Unit)? = null) {
    val connectionState by viewModel.connectionState.collectAsStateWithPageLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithPageLifecycle()
    val recordingFrameCount by viewModel.recordingFrameCount.collectAsStateWithPageLifecycle()
    val fps by viewModel.fps.collectAsStateWithPageLifecycle()
    val globalMountMotionState by viewModel.mountMotionState.collectAsStateWithPageLifecycle()
    val mountConnectionState by viewModel.mountConnectionState.collectAsStateWithPageLifecycle()
    val mountTrackingEnabled by viewModel.mountTrackingEnabled.collectAsStateWithPageLifecycle()
    val coolerOn by viewModel.coolerOn.collectAsStateWithPageLifecycle()
    val coolingInfo by viewModel.coolingInfo.collectAsStateWithPageLifecycle()
    val sensorTempTenths by viewModel.sensorTempTenths.collectAsStateWithPageLifecycle()
    val remoteClient by viewModel.remoteClient.state.collectAsStateWithPageLifecycle()
    val fwConnected by viewModel.filterWheelConnected.collectAsStateWithPageLifecycle()
    val fwPosition by viewModel.filterWheelPosition.collectAsStateWithPageLifecycle()
    val fwMoving by viewModel.filterWheelMoving.collectAsStateWithPageLifecycle()
    val fwSlotNames by viewModel.filterWheelSlotNames.collectAsStateWithPageLifecycle()
    val eafConnected by viewModel.eafConnected.collectAsStateWithPageLifecycle()
    val eafPosition by viewModel.eafPosition.collectAsStateWithPageLifecycle()
    val eafMoving by viewModel.eafMoving.collectAsStateWithPageLifecycle()
    // Global status strip: one glance shows what the rig is doing right now.
    val guideConnectionState by viewModel.guideConnectionState.collectAsStateWithPageLifecycle()
    val guideRunning by viewModel.guideRunning.collectAsStateWithPageLifecycle()
    val guideCalibrating by viewModel.guideCalibrating.collectAsStateWithPageLifecycle()
    val guideTotalRmsPx by viewModel.guideTotalRmsPx.collectAsStateWithPageLifecycle()
    val remoteStatus = if (remoteClient.isRemoteActive) {
        DeviceStatus(
            key = "remote",
            label = stringResource(R.string.remote_badge_label),
            value = when {
                remoteClient.phase == com.indigo.mobileobservatory.remote.RemoteClientPhase.RECONNECTING ->
                    stringResource(R.string.remote_badge_reconnecting)
                remoteClient.isController -> stringResource(R.string.remote_badge_controlling)
                else -> stringResource(R.string.remote_badge_waiting)
            },
            code = when {
                remoteClient.phase == com.indigo.mobileobservatory.remote.RemoteClientPhase.RECONNECTING ->
                    DeviceStatusCode.CONNECTING
                remoteClient.isController -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.Link
        )
    } else null
    val statusDevices = listOfNotNull(remoteStatus) + observatoryDeviceStatuses(
        ObservatoryDeviceStatusSnapshot(
            cameraConnected = connectionState is ConnectionState.Connected,
            cameraConnecting = connectionState is ConnectionState.Connecting ||
                connectionState is ConnectionState.Enumerating,
            cameraError = connectionState is ConnectionState.Error,
            cameraRecording = isRecording,
            cameraRecordedFrames = recordingFrameCount,
            cameraFps = fps,
            mountConnected = mountConnectionState is MountConnectionState.Connected,
            mountConnecting = mountConnectionState is MountConnectionState.Connecting,
            mountError = mountConnectionState is MountConnectionState.Error,
            mountMoving = globalMountMotionState.isActive,
            mountManualDirection = globalMountMotionState.manualDirection?.name,
            mountMotionLabel = globalMountMotionState.label,
            mountTracking = mountTrackingEnabled,
            guideConnected = guideConnectionState is ConnectionState.Connected,
            guideConnecting = guideConnectionState is ConnectionState.Connecting ||
                guideConnectionState is ConnectionState.Enumerating,
            guideError = guideConnectionState is ConnectionState.Error,
            guideRunning = guideRunning,
            guideCalibrating = guideCalibrating,
            guideTotalRmsPx = guideTotalRmsPx.toDouble(),
            coolerSupported = coolingInfo?.hasTec == true,
            coolerOn = coolerOn,
            sensorTempC = if (coolingInfo != null || coolerOn) sensorTempTenths / 10.0 else null,
            filterConnected = fwConnected,
            filterMoving = fwMoving,
            filterPosition = fwPosition,
            filterSlotNames = fwSlotNames,
            focuserConnected = eafConnected,
            focuserMoving = eafMoving,
            focuserPosition = eafPosition
        )
    )

    ObservatoryStatusBar(devices = statusDevices, redNightMode = redNightMode, modifier = Modifier.testTag("observatory-device-strip"),
        onToggleRedNight = onRedNightModeChange, onOpenSettings = onSettings,
        onDeviceClick = { if (it.key != "remote") onDevice(it.key) },
        assistantButton = onAssistant?.let { click -> { IrisLauncher(redNightMode, click) } })
}
