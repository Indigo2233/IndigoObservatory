@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.quality.FocusFieldControls
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.CameraCfaDialog
import com.indigo.mobileobservatory.ui.components.CameraEnvironmentCard
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryChoiceRow
import com.indigo.mobileobservatory.ui.components.ObservatoryDivider
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatoryPopupBackHandler
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatoryTextField
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryFilterWheelUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.toMountMotionState
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun ObservatoryEquipmentScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    onOpenDeviceSettings: ((String) -> Unit)? = null,
    deviceSettingsAvailable: (String) -> Boolean = { it != "cooler" },
    deviceSettingsHost: ObservatoryEquipmentSettingsHost? = null,
    deviceSettingsExitBridge: ObservatoryEquipmentSettingsExitBridge? = null,
    onDeviceSettingsExitRequest: (() -> Unit)? = null,
    initialDeviceKey: String? = null,
    onInitialDeviceKeyConsumed: () -> Unit = {},
    onBackFromDetail: (() -> Unit)? = null,
    onDeviceSettingsVisibleChanged: (Boolean) -> Unit = {},
    cameraExtras: (@Composable () -> Unit)? = null
) {
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsKey by rememberSaveable { mutableStateOf<String?>(null) }
    val settingsHost = deviceSettingsHost
    LaunchedEffect(initialDeviceKey) {
        if (initialDeviceKey != null) {
            selectedKey = initialDeviceKey
            onInitialDeviceKeyConsumed()
        }
    }
    val openSettingsKey = settingsKey?.takeIf { settingsHost != null }
    val deviceSettingsVisible = openSettingsKey != null
    LaunchedEffect(settingsHost) {
        if (settingsHost == null) settingsKey = null
    }
    LaunchedEffect(deviceSettingsVisible) {
        onDeviceSettingsVisibleChanged(deviceSettingsVisible)
    }
    if (openSettingsKey != null && settingsHost != null) {
        ObservatoryEquipmentSettingsPage(
            deviceKey = openSettingsKey,
            canControl = state.canControl,
            mountMotion = state.mount.toMountMotionState(),
            onStopMount = actions.mount::stopMountMotion,
            host = settingsHost,
            onBack = { settingsKey = null },
            externalExit = deviceSettingsExitBridge,
            requestExternalExit = onDeviceSettingsExitRequest,
            modifier = modifier
        )
        return
    }
    ObservatoryPopupBackHandler(enabled = selectedKey != null) {
        if (onBackFromDetail != null) onBackFromDetail() else selectedKey = null
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!state.canControl && selectedKey != "mount") {
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_read_only),
                body = state.control.reason ?: stringResource(Res.string.observatory_read_only),
                tone = NoticeTone.WARNING
            )
        }
        val key = selectedKey
        if (key == null) {
            EquipmentList(
                state = state,
                actions = actions,
                onOpen = { selectedKey = it }
            )
        } else {
            EquipmentDetail(
                deviceKey = key,
                state = state,
                actions = actions,
                onBack = { selectedKey = null },
                cameraExtras = cameraExtras,
                onOpenDeviceSettings = when {
                    settingsHost != null -> {
                        if (settingsHost.isAvailable(key)) {
                            { settingsKey = key }
                        } else null
                    }
                    onOpenDeviceSettings != null && deviceSettingsAvailable(key) -> {
                        { onOpenDeviceSettings(key) }
                    }
                    else -> null
                }
            )
        }
    }
}

@Composable
private fun EquipmentList(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onOpen: (String) -> Unit
) {
    val equipment = state.equipment
    ObservatoryCard(
        title = stringResource(Res.string.observatory_equipment_title),
        subtitle = if (equipment.scanning) stringResource(Res.string.observatory_equipment_scanning) else null
    ) {
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_scan),
            onClick = actions.equipment::scanEquipment,
            enabled = state.canControl && !equipment.scanning,
            busy = equipment.scanning,
            modifier = Modifier.fillMaxWidth()
        )
        equipment.scanError?.takeIf(String::isNotBlank)?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        equipment.devices.forEachIndexed { index, device ->
            if (index > 0) ObservatoryDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(device.key) }
                    .padding(vertical = 10.dp)
                    .testTag("equipment-${device.key}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        equipmentDeviceLabel(device.key, device.label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        buildString {
                            append(
                                stringResource(
                                    if (device.connected) Res.string.observatory_equipment_device_connected
                                    else Res.string.observatory_equipment_device_disconnected
                                )
                            )
                            device.detail?.takeIf(String::isNotBlank)?.let { append(" · $it") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (state.capabilities.targetLibrary && equipment.devices.isNotEmpty()) {
            ObservatoryDivider()
        }
        if (state.capabilities.targetLibrary) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { actions.navigation.openPointingCalibration() }
                    .padding(vertical = 10.dp)
                    .testTag("equipment-optical"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(Res.string.observatory_equipment_optical_path),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        stringResource(Res.string.observatory_equipment_calibration_configure),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EquipmentDetail(
    deviceKey: String,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onBack: () -> Unit,
    onOpenDeviceSettings: (() -> Unit)?,
    cameraExtras: (@Composable () -> Unit)? = null
) {
    val device = state.equipment.devices.firstOrNull { it.key == deviceKey }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_back),
            onClick = onBack,
        )
        Text(
            equipmentDeviceLabel(deviceKey, device?.label),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
    }
    when (deviceKey) {
        "main_camera" -> {
            MainCameraEquipment(state, actions, device)
            if (state.camera.coolingSupported || state.camera.coolerOn || state.camera.sensorTempC != null) {
                CameraCoolingEquipment(state, actions)
            }
            CameraEnvironmentCard(
                environment = state.camera.environment,
                supported = state.capabilities.cameraEnvironment,
                enabled = state.canControl,
                onHeaterLevelChange = actions.equipment::setHeaterLevel,
                onFanLevelChange = actions.equipment::setFanLevel
            )
            if (cameraExtras != null) cameraExtras()
        }
        "guide_camera" -> GuideCameraEquipment(state, actions, device)
        "mount" -> MountControlScreen(mount = state.mount, actions = actions.mount)
        "cooler" -> CameraCoolingEquipment(state, actions)
        "filter_wheel" -> FilterWheelEquipment(state, actions, device)
        "focuser" -> FocuserEquipment(state, actions, device)
        "cover" -> CoverEquipment(state, actions, device)
        "rotator" -> RotatorEquipment(state, actions, device)
        "power_box" -> PowerBoxEquipment(state, actions, device)
        else -> ObservatoryCard {
            Text(
                device?.detail?.ifBlank { null } ?: stringResource(Res.string.observatory_equipment_device_info),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
    if (onOpenDeviceSettings != null && deviceKey != "mount") {
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_equipment_settings),
            onClick = onOpenDeviceSettings,
            enabled = state.canControl,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun DeviceConnectionCard(
    device: ObservatoryEquipmentDevice?,
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    allowDisconnect: Boolean = true,
    onScan: (() -> Unit)? = null
) {
    val connected = device?.connected == true
    val statusText = stringResource(
        if (connected) Res.string.observatory_equipment_device_connected
        else Res.string.observatory_equipment_device_disconnected
    )
    val detailText = device?.detail?.takeIf(String::isNotBlank)
    ObservatoryCard(
        title = if (connected && detailText != null) detailText else statusText,
        subtitle = if (connected && detailText != null) statusText else null
    ) {
        if (!connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_scan),
                    onClick = onScan ?: actions.equipment::scanEquipment,
                    enabled = state.canControl,
                    modifier = Modifier.weight(1f)
                )
            }
            val candidates = device?.candidates.orEmpty()
            if (candidates.isEmpty()) {
                Text(
                    stringResource(Res.string.observatory_equipment_scan_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                candidates.forEach { candidate ->
                    ObservatoryActionButton(
                        text = candidate.label,
                        onClick = { device?.key?.let { actions.equipment.connectDevice(it, candidate) } },
                        enabled = state.canControl,
                        tone = ObservatoryButtonTone.PRIMARY,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else if (allowDisconnect) {
            device?.key?.let { key ->
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_disconnect),
                    onClick = { actions.equipment.disconnectDevice(key) },
                    enabled = state.canControl,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun MainCameraEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val camera = state.camera
    var showCfaDialog by rememberSaveable { mutableStateOf(false) }
    DeviceConnectionCard(device, state, actions)
    ObservatoryCard {
        camera.sensorName?.let {
            ObservatoryItemLine(stringResource(Res.string.observatory_solve_sensor_custom), it)
        }
        if (camera.imagingWidth > 0 && camera.imagingHeight > 0) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_capture_binning),
                "${camera.imagingWidth} × ${camera.imagingHeight} · ${camera.binning}×${camera.binning}"
            )
        }
        val canControl = state.canControl && camera.connected
        ObservatorySectionHeader(stringResource(Res.string.observatory_capture_binning))
        ObservatoryChoiceRow(
            options = listOf("1", "2", "3", "4").map { "$it×$it" to "$it×$it" },
            selected = camera.binning.toString(),
            onSelect = { actions.capture.setBinning(it.toIntOrNull() ?: 1) },
            enabled = canControl
        )
        if (camera.supportedPixelFormats.isNotEmpty()) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_pixel_format))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                camera.supportedPixelFormats.forEach { format ->
                    val active = format == camera.pixelFormat
                    Surface(
                        selected = active,
                        onClick = { actions.capture.setPixelFormat(format) },
                        enabled = canControl,
                        color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            format,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
        if (camera.supportedReadoutModes.isNotEmpty()) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_capture_readout_mode))
            ObservatoryChoiceRow(
                options = camera.supportedReadoutModes.map { it to it },
                selected = camera.readoutMode,
                onSelect = actions.capture::setReadoutMode,
                enabled = canControl
            )
        }
        if (camera.connected) {
            ObservatoryItemLine(
                stringResource(Res.string.panel_camera_cfa_title),
                camera.cfa.ifBlank { "AUTO" }
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.panel_camera_cfa_title),
                onClick = {
                    if (!actions.capture.openCfaSettings()) showCfaDialog = true
                },
                enabled = canControl,
                modifier = Modifier.fillMaxWidth()
            )
        }
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_equipment_open_capture),
            onClick = actions.navigation::openCapture,
            modifier = Modifier.fillMaxWidth().testTag("equipment-open-capture")
        )
    }
    if (showCfaDialog && state.canControl && camera.connected) {
        CameraCfaDialog(
            selection = camera.cfa,
            rawAvailable = !camera.pixelFormat.startsWith("RGB", ignoreCase = true),
            requiresStackReset = state.stack.active || state.stack.accepted > 0,
            applying = false,
            issue = { null },
            onApply = { mode, reset ->
                if (mode != camera.cfa) actions.capture.setCameraCfa(mode, reset)
                showCfaDialog = false
            },
            onDismiss = { showCfaDialog = false }
        )
    }
}

@Composable
private fun GuideCameraEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val guide = state.guide
    DeviceConnectionCard(
        device = device,
        state = state,
        actions = actions,
        onScan = actions.guide::scanGuideCamera
    )
    ObservatoryCard {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_capture_guide_rms),
            "${formatDecimal(guide.totalRmsPx, 2)} px"
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_capture_guide_stars),
            guide.starCount.toString()
        )
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_equipment_open_guide),
            onClick = actions.navigation::openGuide,
            enabled = state.capabilities.guide,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CameraCoolingEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions
) {
    val camera = state.camera
    var targetText by remember(camera.targetTempTenths) {
        mutableStateOf(formatDecimal(camera.targetTempTenths / 10.0, 1))
    }
    val targetTenths = targetText.toDoubleOrNull()?.let { (it * 10.0).roundToInt() }
    val enabled = state.canControl && camera.connected && camera.coolingSupported
    ObservatoryCard {
        if (!camera.coolingSupported) {
            Text(
                stringResource(Res.string.observatory_capture_cooling_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@ObservatoryCard
        }
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_capture_cooling_on),
            checked = camera.coolerOn,
            onCheckedChange = actions.capture::setCooler,
            enabled = enabled
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_cooler_temperature),
            camera.sensorTempC?.let { "${formatDecimal(it, 1)} °C" } ?: "--"
        )
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_cooler_power),
            "${formatDecimal(camera.coolingPowerPct, 0)}%"
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth()
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_equipment_cooler_target),
                value = targetText,
                onValueChange = { targetText = it },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_cooler_apply),
                onClick = { targetTenths?.let(actions.capture::setTargetTemperature) },
                enabled = enabled && targetTenths != null,
                modifier = Modifier.weight(1f).height(56.dp)
            )
        }
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_capture_ramp_stop),
            onClick = actions.capture::stopCoolingRamp,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun FilterWheelEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val wheel = state.equipment.filterWheel
    var showConfig by remember { mutableStateOf(false) }
    if (showConfig) {
        FilterWheelConfigDialog(
            wheel = wheel,
            onSave = { count, names ->
                val normalized = (0 until count).map { index ->
                    names.getOrNull(index)?.trim()?.takeIf(String::isNotEmpty) ?: "${index + 1}"
                }
                actions.equipment.configureFilterWheel(count, wheel.bidirectional, normalized)
                showConfig = false
            },
            onDismiss = { showConfig = false }
        )
    }
    DeviceConnectionCard(device, state, actions)
    if (!wheel.connected) return
    ObservatoryCard {
        val count = maxOf(wheel.slotCount, wheel.slotNames.size)
        if (count > 0) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_equipment_filter_slots))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (0 until count).forEach { index ->
                    val active = index == wheel.position
                    Surface(
                        selected = active,
                        onClick = { actions.equipment.setFilterWheelPosition(index) },
                        enabled = state.canControl && !wheel.moving,
                        color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = wheel.slotNames.getOrNull(index)?.takeIf(String::isNotBlank)
                                ?: "${index + 1}",
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_equipment_filter_bidirectional),
            checked = wheel.bidirectional,
            onCheckedChange = actions.equipment::setFilterWheelBidirectional,
            enabled = state.canControl && !wheel.moving
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_filter_reset),
                onClick = actions.equipment::resetFilterWheel,
                enabled = state.canControl && !wheel.moving,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_filter_configure),
                onClick = { showConfig = true },
                enabled = state.canControl,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun FilterWheelConfigDialog(
    wheel: ObservatoryFilterWheelUi,
    onSave: (Int, List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var countText by remember(wheel.slotCount) { mutableStateOf(wheel.slotCount.coerceAtLeast(1).toString()) }
    val initialCount = countText.toIntOrNull()?.coerceIn(1, 16) ?: maxOf(1, wheel.slotCount)
    val names = remember(wheel.slotCount, wheel.slotNames) {
        mutableStateListOf<String>().apply {
            repeat(16) { index -> add(wheel.slotNames.getOrNull(index).orEmpty()) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.observatory_equipment_filter_configure)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_equipment_filter_slot_count),
                    value = countText,
                    onValueChange = { countText = it.filter(Char::isDigit).take(2) },
                    modifier = Modifier.fillMaxWidth()
                )
                repeat(initialCount) { index ->
                    ObservatoryTextField(
                        label = stringResource(Res.string.observatory_equipment_filter_slot_name, index + 1),
                        value = names[index],
                        onValueChange = { names[index] = it.take(64) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val count = countText.toIntOrNull()?.coerceIn(1, 16) ?: return@TextButton
                    onSave(count, names.take(count))
                }
            ) { Text(stringResource(Res.string.observatory_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.observatory_cancel)) }
        }
    )
}

@Composable
private fun FocuserEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val focuser = state.equipment.focuser
    DeviceConnectionCard(device, state, actions)
    if (!focuser.connected) {
        if (state.canControl) FocusFieldControls(running = false, allowRecording = false)
        return
    }
    var targetText by remember(focuser.position) { mutableStateOf(focuser.position.toString()) }
    val targetPosition = targetText.toIntOrNull()?.takeIf { it in focuser.minPosition..focuser.maxPosition }
    val enabled = state.canControl && !focuser.moving
    ObservatoryCard(
        subtitle = focuser.temperatureC?.let { "${formatDecimal(it, 1)} °C" }
    ) {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_focuser_position),
            "${focuser.position} / ${focuser.maxPosition}"
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = "−100",
                onClick = { actions.equipment.moveFocuserRelative(-100) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = "−10",
                onClick = { actions.equipment.moveFocuserRelative(-10) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = "■",
                onClick = actions.equipment::stopFocuser,
                enabled = state.canControl,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = "+10",
                onClick = { actions.equipment.moveFocuserRelative(10) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = "+100",
                onClick = { actions.equipment.moveFocuserRelative(100) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth()
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_equipment_focuser_move_to),
                value = targetText,
                onValueChange = { targetText = it.filter(Char::isDigit) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_focuser_move),
                onClick = { targetPosition?.let(actions.equipment::moveFocuserAbsolute) },
                enabled = enabled && targetPosition != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.weight(1f).height(56.dp)
            )
        }
    }
    ObservatoryCard(
        title = stringResource(Res.string.autofocus_title)
    ) {
        SharedAutofocusPanel(state = state, actions = actions)
    }
}

@Composable
internal fun SharedAutofocusPanel(
    state: ObservatorySessionUi,
    actions: ObservatoryActions
) {
    val focuser = state.equipment.focuser
    val camera = state.camera
    val progress = state.sequence.autofocusProgress
    val running = progress?.running == true
    var exposureText by rememberSaveable { mutableStateOf("2.0") }
    var stepText by rememberSaveable { mutableStateOf("40") }
    var offsetText by rememberSaveable { mutableStateOf("4") }
    var framesText by rememberSaveable { mutableStateOf("1") }
    val exposure = exposureText.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.001..120.0 }
    val stepSize = stepText.trim().toIntOrNull()?.takeIf { it in 1..100_000 }
    val offsetSteps = offsetText.trim().toIntOrNull()?.takeIf { it in 2..8 }
    val framesPerPos = framesText.trim().toIntOrNull()?.takeIf { it in 1..5 }
    val paramsValid = exposure != null && stepSize != null && offsetSteps != null && framesPerPos != null
    val canStart = state.canControl && focuser.connected && camera.connected && !focuser.moving && !running && paramsValid

    if (!camera.connected) {
        Text(
            text = stringResource(Res.string.autofocus_need_camera),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (progress != null && !progress.phase.equals("IDLE", ignoreCase = true)) {
        val statusDetail = buildString {
            append(progress.phase)
            if (progress.plannedPositions > 0) {
                append(" · ${progress.sampledPositions}/${progress.plannedPositions}")
            }
            progress.target?.let { target ->
                append(" · pos=$target")
            }
            progress.fit?.rSquared?.let { r2 ->
                append(" · R²=${formatDecimal(r2, 3)}")
            }
            progress.fit?.rejectedPositions?.takeIf { it.isNotEmpty() }?.let { rejected ->
                append(" · -${rejected.size} outlier")
            }
            progress.validation?.let { v ->
                append(" · HFR=${formatDecimal(v.hfr, 2)}")
            }
            progress.detail?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
        }
        ObservatoryNotice(
            title = stringResource(Res.string.autofocus_title),
            body = statusDetail,
            tone = if (progress.failed) NoticeTone.ERROR else NoticeTone.INFO
        )
        if (progress.samples.isNotEmpty()) {
            AutofocusCurveChart(progress = progress)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ObservatoryNumberField(
            label = stringResource(Res.string.autofocus_exposure_s),
            value = exposureText,
            onValueChange = { exposureText = it },
            enabled = !running,
            modifier = Modifier.weight(1f)
        )
        ObservatoryNumberField(
            label = stringResource(Res.string.autofocus_step_size),
            value = stepText,
            onValueChange = { stepText = it.filter(Char::isDigit) },
            enabled = !running,
            modifier = Modifier.weight(1f)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ObservatoryNumberField(
            label = stringResource(Res.string.autofocus_offset_steps),
            value = offsetText,
            onValueChange = { offsetText = it.filter(Char::isDigit) },
            enabled = !running,
            modifier = Modifier.weight(1f)
        )
        ObservatoryNumberField(
            label = stringResource(Res.string.autofocus_frames_per_pos),
            value = framesText,
            onValueChange = { framesText = it.filter(Char::isDigit) },
            enabled = !running,
            modifier = Modifier.weight(1f)
        )
    }
    if (running) {
        ObservatoryActionButton(
            text = stringResource(Res.string.autofocus_stop),
            onClick = actions.equipment::stopAutofocus,
            enabled = state.canControl,
            tone = ObservatoryButtonTone.DANGER,
            modifier = Modifier.fillMaxWidth().testTag("shared-autofocus-stop")
        )
    } else {
        ObservatoryActionButton(
            text = stringResource(Res.string.autofocus_start),
            onClick = {
                if (exposure != null && stepSize != null && offsetSteps != null && framesPerPos != null) {
                    actions.equipment.startAutofocus(exposure, stepSize, offsetSteps, framesPerPos)
                }
            },
            enabled = canStart,
            tone = ObservatoryButtonTone.PRIMARY,
            modifier = Modifier.fillMaxWidth().testTag("shared-autofocus-start")
        )
    }
    if (state.canControl) FocusFieldControls(running)
}

@Composable
private fun CoverEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val cover = state.equipment.cover
    DeviceConnectionCard(device, state, actions)
    if (!cover.connected) return
    var brightnessText by remember(cover.brightness) { mutableStateOf(cover.brightness.toString()) }
    val brightness = brightnessText.toIntOrNull()?.takeIf { it in 0..100_000 }
    val enabled = state.canControl
    ObservatoryCard {
        ObservatoryItemLine(stringResource(Res.string.observatory_equipment_cover_state), cover.coverState)
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_calibrator_state),
            cover.calibratorState
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_cover_open),
                onClick = actions.equipment::openCover,
                enabled = enabled,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_cover_close),
                onClick = actions.equipment::closeCover,
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_cover_halt),
                onClick = actions.equipment::haltCover,
                enabled = enabled,
                tone = ObservatoryButtonTone.WARNING,
                modifier = Modifier.weight(1f)
            )
        }
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_brightness),
            cover.brightness.toString() + if (cover.maxBrightness > 0) " / ${cover.maxBrightness}" else ""
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_equipment_brightness),
                value = brightnessText,
                onValueChange = { brightnessText = it.filter(Char::isDigit).take(6) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_brightness_apply),
                onClick = { brightness?.let(actions.equipment::setCalibratorBrightness) },
                enabled = enabled && brightness != null,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_calibrator_off),
                onClick = actions.equipment::turnOffCalibrator,
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun RotatorEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val rotator = state.equipment.rotator
    DeviceConnectionCard(device, state, actions)
    if (!rotator.connected) return
    var angleText by remember(rotator.angleDegrees) {
        mutableStateOf(formatDecimal(rotator.angleDegrees, 2))
    }
    val angle = angleText.toDoubleOrNull()?.takeIf { it in -360.0..360.0 }
    val enabled = state.canControl && !rotator.moving
    ObservatoryCard {
        ObservatoryItemLine(
            stringResource(Res.string.observatory_equipment_rotator_angle),
            "${formatDecimal(rotator.angleDegrees, 2)}°"
        )
        ObservatoryToggleRow(
            label = stringResource(Res.string.observatory_equipment_rotator_reversed),
            checked = rotator.reversed,
            onCheckedChange = actions.equipment::setRotatorReversed,
            enabled = enabled
        )
        if (rotator.supportsHold) {
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_equipment_rotator_hold),
                checked = rotator.hold,
                onCheckedChange = actions.equipment::setRotatorHold,
                enabled = enabled
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth()
        ) {
            ObservatoryNumberField(
                label = stringResource(Res.string.observatory_equipment_rotator_target),
                value = angleText,
                onValueChange = { angleText = it },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_rotator_move),
                onClick = { angle?.let(actions.equipment::moveRotatorTo) },
                enabled = enabled && angle != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.weight(1f).height(56.dp)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = "−15°",
                onClick = { actions.equipment.moveRotatorRelative(-15.0) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = "+15°",
                onClick = { actions.equipment.moveRotatorRelative(15.0) },
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_stop),
                onClick = actions.equipment::haltRotator,
                enabled = state.canControl,
                tone = ObservatoryButtonTone.DANGER,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_rotator_home),
                onClick = actions.equipment::homeRotator,
                enabled = enabled,
                modifier = Modifier.weight(1f)
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_equipment_rotator_zero),
                onClick = actions.equipment::zeroRotator,
                enabled = state.canControl,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun AutofocusCurveChart(
    progress: com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusProgressUi
) {
    val samples = progress.samples
    if (samples.isEmpty()) return
    val fit = progress.fit
    val rejected = fit?.rejectedPositions?.toSet().orEmpty()
    val minPos = samples.minOf { it.position }.toDouble()
    val maxPos = samples.maxOf { it.position }.toDouble()
    val posSpan = (maxPos - minPos).coerceAtLeast(1.0)
    val fitMinHfr = fit?.let {
        val y = if (it.model.equals("quadratic", ignoreCase = true)) {
            if (it.a > 0.0) it.c - (it.b * it.b) / (4.0 * it.a) else it.c
        } else {
            it.a
        }
        if (y.isFinite() && y > 0.0) y else null
    } ?: Double.POSITIVE_INFINITY
    val minHfr = (samples.minOf { (it.hfr - it.uncertainty).coerceAtLeast(0.0) }
        .coerceAtMost(fitMinHfr) * 0.90).coerceAtLeast(0.0)
    val maxHfr = (samples.maxOf { it.hfr + it.uncertainty } * 1.10).coerceAtLeast(minHfr + 0.5)
    val hfrSpan = (maxHfr - minHfr).coerceAtLeast(0.5)

    val bgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val curveColor = MaterialTheme.colorScheme.primary
    val pointColor = Color(0xFF38BDF8)
    val outlierColor = Color(0xFFF59E0B)
    val bestColor = Color(0xFF4ADE80)

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
            ) {
                val padLeft = 10.dp.toPx()
                val padRight = 10.dp.toPx()
                val padTop = 10.dp.toPx()
                val padBottom = 10.dp.toPx()
                val plotW = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                fun xOf(pos: Double): Float =
                    padLeft + (((pos - minPos) / posSpan).toFloat().coerceIn(0f, 1f) * plotW)
                fun yOf(hfr: Double): Float =
                    padTop + ((1.0 - ((hfr - minHfr) / hfrSpan)).toFloat().coerceIn(0f, 1f) * plotH)

                // Subtle horizontal & vertical grid lines
                for (i in 0..3) {
                    val gy = padTop + plotH * i / 3f
                    drawLine(gridColor, Offset(padLeft, gy), Offset(padLeft + plotW, gy), strokeWidth = 1f)
                }
                for (i in 0..4) {
                    val gx = padLeft + plotW * i / 4f
                    drawLine(gridColor, Offset(gx, padTop), Offset(gx, padTop + plotH), strokeWidth = 1f)
                }

                // Fitted hyperbolic (or quadratic) curve
                if (fit != null && fit.scale > 0.0 && fit.a > 0.0) {
                    val path = Path()
                    val steps = 72
                    for (s in 0..steps) {
                        val pos = minPos + posSpan * s / steps.toDouble()
                        val hfr = if (fit.model.equals("quadratic", ignoreCase = true)) {
                            val u = (pos - fit.center) / fit.scale
                            (fit.a * u + fit.b) * u + fit.c
                        } else {
                            (fit.a / fit.scale) * hypot(pos - fit.center, fit.scale)
                        }
                        val px = xOf(pos)
                        val py = yOf(hfr)
                        if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    drawPath(path, color = curveColor, style = Stroke(width = 2.5.dp.toPx()))
                }

                // Vertical dashed line at best focus position
                val bestPos = progress.target?.toDouble() ?: fit?.center
                if (bestPos != null && bestPos in minPos..maxPos) {
                    val bx = xOf(bestPos)
                    drawLine(
                        color = bestColor,
                        start = Offset(bx, padTop),
                        end = Offset(bx, padTop + plotH),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                }

                // Sample points with uncertainty error bars; rejected outliers rendered as X
                val r = 4.dp.toPx()
                samples.forEach { sample ->
                    val cx = xOf(sample.position.toDouble())
                    val cy = yOf(sample.hfr)
                    val isOutlier = sample.position in rejected
                    val color = if (isOutlier) outlierColor else pointColor
                    val yTop = yOf(sample.hfr + sample.uncertainty)
                    val yBot = yOf((sample.hfr - sample.uncertainty).coerceAtLeast(0.0))
                    drawLine(color.copy(alpha = 0.65f), Offset(cx, yTop), Offset(cx, yBot), strokeWidth = 1.5f)
                    if (isOutlier) {
                        drawLine(color, Offset(cx - r, cy - r), Offset(cx + r, cy + r), strokeWidth = 2.dp.toPx())
                        drawLine(color, Offset(cx - r, cy + r), Offset(cx + r, cy - r), strokeWidth = 2.dp.toPx())
                    } else {
                        drawCircle(color = color, radius = r, center = Offset(cx, cy))
                    }
                }

                // Validation point (final verified focus measurement)
                val valMeas = progress.validation
                if (valMeas != null && bestPos != null && bestPos in minPos..maxPos) {
                    drawCircle(
                        color = bestColor,
                        radius = 5.dp.toPx(),
                        center = Offset(xOf(bestPos), yOf(valMeas.hfr))
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${minPos.roundToInt()} – ${maxPos.roundToInt()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "HFR ${formatDecimal(minHfr, 2)}–${formatDecimal(maxHfr, 2)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PowerBoxEquipment(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    device: ObservatoryEquipmentDevice?
) {
    val power = state.equipment.powerBox
    DeviceConnectionCard(device, state, actions)
    if (!power.connected) return
    val enabled = state.canControl
    ObservatoryCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_equipment_power_voltage),
                value = power.inputVoltageV?.let { "${formatDecimal(it, 1)} V" } ?: "--",
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_equipment_power_output),
                value = power.outputPowerW?.let { "${formatDecimal(it, 1)} W" } ?: "--",
                modifier = Modifier.weight(1f)
            )
            ObservatoryMetric(
                label = stringResource(Res.string.observatory_equipment_power_ambient),
                value = power.ambientTemperatureC?.let { "${formatDecimal(it, 1)} °C" } ?: "--",
                modifier = Modifier.weight(1f)
            )
        }
        if (power.deviceTemperatureC != null || power.humidityPercent != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                power.deviceTemperatureC?.let {
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_equipment_power_device_temp),
                        value = "${formatDecimal(it, 1)} °C",
                        modifier = Modifier.weight(1f)
                    )
                }
                power.humidityPercent?.let {
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_equipment_power_humidity),
                        value = "${formatDecimal(it, 0)}%",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (power.dcOutputs.isNotEmpty()) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_equipment_power_dc))
            power.dcOutputs.forEachIndexed { index, on ->
                ObservatoryToggleRow(
                    label = stringResource(Res.string.observatory_equipment_power_output_number, index + 1),
                    checked = on,
                    onCheckedChange = { actions.equipment.setPowerDcOutput(index, it) },
                    enabled = enabled
                )
            }
        }
        if (power.usbMasterSupported || power.usbMasterEnabled != null) {
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_equipment_power_usb_master),
                checked = power.usbMasterEnabled == true,
                onCheckedChange = actions.equipment::setPowerUsbMaster,
                enabled = enabled
            )
        }
        if (power.usbOutputs.isNotEmpty()) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_equipment_power_usb))
            power.usbOutputs.forEachIndexed { index, on ->
                ObservatoryToggleRow(
                    label = stringResource(Res.string.observatory_equipment_power_output_number, index + 1),
                    checked = on,
                    onCheckedChange = { actions.equipment.setPowerUsbOutput(index, it) },
                    enabled = enabled
                )
            }
        }
        if (power.dewHeaters.isNotEmpty()) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_equipment_power_dew))
            power.dewHeaters.forEach { heater ->
                Text(
                    stringResource(Res.string.observatory_equipment_power_dew_number, heater.index + 1),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (heater.supportedModes.isNotEmpty()) {
                    ObservatoryChoiceRow(
                        options = heater.supportedModes.map { mode ->
                            mode to when {
                                mode.equals("AUTOMATIC", ignoreCase = true) ->
                                    stringResource(Res.string.observatory_equipment_power_dew_auto)
                                mode.equals("MANUAL_PWM", ignoreCase = true) ->
                                    stringResource(Res.string.observatory_equipment_power_dew_manual)
                                mode.equals("BINARY_SWITCH", ignoreCase = true) ->
                                    stringResource(Res.string.observatory_equipment_power_dew_switch)
                                else -> mode
                            }
                        },
                        selected = heater.mode,
                        onSelect = { actions.equipment.setPowerDewMode(heater.index, it) },
                        enabled = enabled
                    )
                }
                if (heater.supportsEnabledSwitch) {
                    ObservatoryToggleRow(
                        label = "${formatDecimal(heater.outputValue, 0)}%",
                        checked = heater.enabled,
                        onCheckedChange = { actions.equipment.setPowerDewEnabled(heater.index, it) },
                        enabled = enabled
                    )
                }
                ObservatoryChoiceRow(
                    options = listOf(0, 25, 50, 100).map { "$it%" to "$it%" },
                    selected = "${heater.outputValue.roundToInt()}%",
                    onSelect = { percent ->
                        percent.removeSuffix("%").toIntOrNull()?.let {
                            actions.equipment.setPowerDewPower(heater.index, it)
                        }
                    },
                    enabled = enabled
                )
            }
        }
        if (power.dcOutputs.isEmpty() && power.usbOutputs.isEmpty() && power.dewHeaters.isEmpty() &&
            !power.usbMasterSupported && power.usbMasterEnabled == null
        ) {
            Text(
                stringResource(Res.string.observatory_equipment_power_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun equipmentDeviceLabel(key: String, fallback: String?): String = stringResource(
    when (key) {
        "main_camera" -> Res.string.observatory_device_main_camera
        "guide_camera" -> Res.string.observatory_device_guide_camera
        "mount" -> Res.string.observatory_device_mount
        "cooler" -> Res.string.observatory_device_cooler
        "filter_wheel" -> Res.string.observatory_device_filter_wheel
        "focuser" -> Res.string.observatory_device_focuser
        "cover" -> Res.string.observatory_device_cover
        "rotator" -> Res.string.observatory_device_rotator
        "power_box" -> Res.string.observatory_device_power_box
        else -> Res.string.observatory_equipment_device_info
    }
).ifBlank { fallback.orEmpty() }

