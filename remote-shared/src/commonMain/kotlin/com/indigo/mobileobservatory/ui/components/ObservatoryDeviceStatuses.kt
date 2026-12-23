package com.indigo.mobileobservatory.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

/** Platform-independent device strip values used by Android local and remote/Web sessions. */
data class ObservatoryDeviceStatusSnapshot(
    val cameraConnected: Boolean = false,
    val cameraConnecting: Boolean = false,
    val cameraError: Boolean = false,
    val cameraRecording: Boolean = false,
    val cameraRecordedFrames: Int = 0,
    val cameraFps: Float = 0f,
    val mountConnected: Boolean = false,
    val mountConnecting: Boolean = false,
    val mountError: Boolean = false,
    val mountMoving: Boolean = false,
    val mountManualDirection: String? = null,
    val mountMotionLabel: String = "",
    val mountTracking: Boolean? = null,
    val guideConnected: Boolean = false,
    val guideConnecting: Boolean = false,
    val guideError: Boolean = false,
    val guideRunning: Boolean = false,
    val guideCalibrating: Boolean = false,
    val guideTotalRmsPx: Double = 0.0,
    val coolerSupported: Boolean = false,
    val coolerOn: Boolean = false,
    val sensorTempC: Double? = null,
    val filterConnected: Boolean = false,
    val filterMoving: Boolean = false,
    val filterPosition: Int = 0,
    val filterSlotNames: List<String> = emptyList(),
    val focuserConnected: Boolean = false,
    val focuserMoving: Boolean = false,
    val focuserPosition: Int = 0
)

@Composable
fun observatoryDeviceStatuses(state: ObservatorySessionUi): List<DeviceStatus> {
    val camera = state.camera
    val mount = state.mount
    val guide = state.guide
    val filter = state.equipment.filterWheel
    val focuser = state.equipment.focuser
    return observatoryDeviceStatuses(
        ObservatoryDeviceStatusSnapshot(
            cameraConnected = camera.connected,
            cameraConnecting = camera.connecting,
            cameraError = !camera.error.isNullOrBlank(),
            cameraRecording = camera.recording.active,
            cameraRecordedFrames = camera.recording.frameCount,
            cameraFps = camera.fps,
            mountConnected = mount.connected,
            mountConnecting = mount.connecting,
            mountError = !mount.error.isNullOrBlank(),
            mountMoving = mount.moving,
            mountManualDirection = mount.manualDirection,
            mountMotionLabel = mount.motionLabel,
            mountTracking = mount.trackingEnabled,
            guideConnected = guide.connected,
            guideConnecting = guide.connecting,
            guideError = !guide.error.isNullOrBlank(),
            guideRunning = guide.running,
            guideCalibrating = guide.calibrating,
            guideTotalRmsPx = guide.totalRmsPx,
            coolerSupported = camera.coolingSupported,
            coolerOn = camera.coolerOn,
            sensorTempC = camera.sensorTempC,
            filterConnected = filter.connected,
            filterMoving = filter.moving,
            filterPosition = filter.position,
            filterSlotNames = filter.slotNames,
            focuserConnected = focuser.connected,
            focuserMoving = focuser.moving,
            focuserPosition = focuser.position
        )
    )
}

@Composable
fun observatoryDeviceStatuses(snapshot: ObservatoryDeviceStatusSnapshot): List<DeviceStatus> {
    val manualDirection = snapshot.mountManualDirection
    val filterValue = if (snapshot.filterConnected) {
        snapshot.filterSlotNames.getOrNull(snapshot.filterPosition)?.takeIf(String::isNotBlank)
            ?: "${snapshot.filterPosition + 1}"
    } else null
    val cameraCode = when {
        !snapshot.cameraConnected && snapshot.cameraConnecting -> DeviceStatusCode.CONNECTING
        !snapshot.cameraConnected && snapshot.cameraError -> DeviceStatusCode.ERROR
        !snapshot.cameraConnected -> DeviceStatusCode.OFF
        snapshot.cameraRecording -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    val mountCode = when {
        !snapshot.mountConnected && snapshot.mountConnecting -> DeviceStatusCode.CONNECTING
        !snapshot.mountConnected && snapshot.mountError -> DeviceStatusCode.ERROR
        !snapshot.mountConnected -> DeviceStatusCode.OFF
        snapshot.mountMoving || manualDirection != null || snapshot.mountTracking == true -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    val guideCode = when {
        !snapshot.guideConnected && snapshot.guideConnecting -> DeviceStatusCode.CONNECTING
        !snapshot.guideConnected && snapshot.guideError -> DeviceStatusCode.ERROR
        !snapshot.guideConnected -> DeviceStatusCode.OFF
        snapshot.guideRunning || snapshot.guideCalibrating -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    return listOfNotNull(
        DeviceStatus(
            key = "camera",
            label = stringResource(Res.string.observatory_device_main_camera),
            value = when {
                snapshot.cameraRecording -> "REC ${snapshot.cameraRecordedFrames}"
                snapshot.cameraConnected -> "${formatDecimal(snapshot.cameraFps.toDouble(), 1)} fps"
                else -> null
            },
            code = cameraCode,
            icon = Icons.Default.CameraAlt
        ),
        DeviceStatus(
            key = "mount",
            label = stringResource(Res.string.observatory_device_mount),
            value = when {
                manualDirection != null -> manualDirection
                snapshot.mountMotionLabel.isNotBlank() -> snapshot.mountMotionLabel
                snapshot.mountTracking == true -> stringResource(Res.string.observatory_mount_tracking_on)
                snapshot.mountConnected -> stringResource(Res.string.observatory_equipment_device_connected)
                else -> null
            },
            code = mountCode,
            icon = Icons.Default.Explore
        ),
        DeviceStatus(
            key = "guide",
            label = stringResource(Res.string.observatory_device_guide_camera),
            value = when {
                snapshot.guideRunning -> stringResource(Res.string.observatory_capture_guide_running)
                snapshot.guideConnected -> "${formatDecimal(snapshot.guideTotalRmsPx, 2)} px"
                else -> null
            },
            code = guideCode,
            icon = Icons.Default.CenterFocusWeak
        ),
        DeviceStatus(
            key = "cooler",
            label = stringResource(Res.string.observatory_device_cooler),
            value = snapshot.sensorTempC?.takeIf { snapshot.coolerOn || snapshot.cameraConnected }?.let {
                "${formatDecimal(it, 1)} °C"
            },
            code = when {
                !snapshot.cameraConnected || !snapshot.coolerSupported -> DeviceStatusCode.OFF
                snapshot.coolerOn -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.AcUnit
        ),
        DeviceStatus(
            key = "filter",
            label = stringResource(Res.string.observatory_device_filter_wheel),
            value = filterValue,
            code = when {
                !snapshot.filterConnected -> DeviceStatusCode.OFF
                snapshot.filterMoving -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.FilterAlt
        ),
        DeviceStatus(
            key = "focuser",
            label = stringResource(Res.string.observatory_device_focuser),
            value = if (snapshot.focuserConnected) snapshot.focuserPosition.toString() else null,
            code = when {
                !snapshot.focuserConnected -> DeviceStatusCode.OFF
                snapshot.focuserMoving -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.Tune
        )
    )
}

