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

@Composable
fun observatoryDeviceStatuses(state: ObservatorySessionUi): List<DeviceStatus> {
    val camera = state.camera
    val mount = state.mount
    val guide = state.guide
    val filter = state.equipment.filterWheel
    val focuser = state.equipment.focuser
    val cameraCode = when {
        !camera.connected && camera.connecting -> DeviceStatusCode.CONNECTING
        !camera.connected && !camera.error.isNullOrBlank() -> DeviceStatusCode.ERROR
        !camera.connected -> DeviceStatusCode.OFF
        camera.recording.active -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    val mountCode = when {
        !mount.connected && mount.connecting -> DeviceStatusCode.CONNECTING
        !mount.connected && !mount.error.isNullOrBlank() -> DeviceStatusCode.ERROR
        !mount.connected -> DeviceStatusCode.OFF
        mount.moving || mount.manualDirection != null || mount.trackingEnabled == true -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    val guideCode = when {
        !guide.connected && guide.connecting -> DeviceStatusCode.CONNECTING
        !guide.connected -> DeviceStatusCode.OFF
        guide.running || guide.calibrating -> DeviceStatusCode.ACTIVE
        else -> DeviceStatusCode.READY
    }
    return listOfNotNull(
        DeviceStatus(
            key = "camera",
            label = stringResource(Res.string.observatory_device_main_camera),
            value = when {
                camera.recording.active -> "REC ${camera.recording.frameCount}"
                camera.connected -> "${formatDecimal(camera.fps.toDouble(), 1)} fps"
                else -> null
            },
            code = cameraCode,
            icon = Icons.Default.CameraAlt
        ),
        DeviceStatus(
            key = "mount",
            label = stringResource(Res.string.observatory_device_mount),
            value = when {
                mount.manualDirection != null -> mount.manualDirection
                mount.motionLabel.isNotBlank() -> mount.motionLabel
                mount.trackingEnabled == true -> stringResource(Res.string.observatory_mount_tracking_on)
                mount.connected -> stringResource(Res.string.observatory_equipment_device_connected)
                else -> null
            },
            code = mountCode,
            icon = Icons.Default.Explore
        ),
        DeviceStatus(
            key = "guide",
            label = stringResource(Res.string.observatory_device_guide_camera),
            value = when {
                guide.running -> stringResource(Res.string.observatory_capture_guide_running)
                guide.connected -> "${formatDecimal(guide.totalRmsPx, 2)} px"
                else -> null
            },
            code = guideCode,
            icon = Icons.Default.CenterFocusWeak
        ),
        DeviceStatus(
            key = "cooler",
            label = stringResource(Res.string.observatory_device_cooler),
            value = camera.sensorTempC?.takeIf { camera.coolerOn || camera.connected }?.let {
                "${formatDecimal(it, 1)} °C"
            },
            code = when {
                !camera.connected || !camera.coolingSupported -> DeviceStatusCode.OFF
                camera.coolerOn -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.AcUnit
        ),
        DeviceStatus(
            key = "filter",
            label = stringResource(Res.string.observatory_device_filter_wheel),
            value = if (filter.connected) {
                filter.slotNames.getOrNull(filter.position)?.takeIf(String::isNotBlank)
                    ?: "${filter.position + 1}"
            } else null,
            code = when {
                !filter.connected -> DeviceStatusCode.OFF
                filter.moving -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.FilterAlt
        ),
        DeviceStatus(
            key = "focuser",
            label = stringResource(Res.string.observatory_device_focuser),
            value = if (focuser.connected) focuser.position.toString() else null,
            code = when {
                !focuser.connected -> DeviceStatusCode.OFF
                focuser.moving -> DeviceStatusCode.ACTIVE
                else -> DeviceStatusCode.READY
            },
            icon = Icons.Default.Tune
        )
    )
}

