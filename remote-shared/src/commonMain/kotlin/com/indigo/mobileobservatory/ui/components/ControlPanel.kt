package com.indigo.mobileobservatory.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.camera.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import com.indigo.mobileobservatory.ui.theme.ObservatoryType
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCaptureActions
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Shared Android camera drawer. The caller owns the draft region and commits only on Apply. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ControlPanel(
    camera: ObservatoryCameraUi,
    actions: ObservatoryCaptureActions,
    canControl: Boolean,
    activeSection: ControlPanelSection,
    onSectionChange: (ControlPanelSection) -> Unit,
    roi: Roi,
    appliedRoi: Roi,
    limits: RoiEditingLimits,
    onRoiChange: (Roi) -> Unit,
    onApplyRoi: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onRotation: (Int) -> Unit,
    onSwitchCamera: () -> Unit,
    onScanDevices: () -> Unit,
    mountControls: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    captureSettingsOnly: Boolean = false,
    manualRoi: Boolean = true,
    onToggleManualRoi: () -> Unit = {},
    roiBudgetControls: (@Composable () -> Unit)? = null,
    histogram: (@Composable () -> Unit)? = null,
    tempHistory: List<TempHistoryPoint> = emptyList(),
    coolingChart: (@Composable () -> Unit)? = null,
    cameraPicker: (@Composable () -> Unit)? = null
) {
    val enabled = canControl && camera.connected
    val manual = enabled && camera.autoExposureMode == "OFF"
    val showHostRoi = camera.supportsRoi && limits.sensorWidth > 0 && limits.sensorHeight > 0
    val sensorWidth = limits.sensorWidth
    val sensorHeight = limits.sensorHeight
    val usbBandwidth = camera.usbBandwidth
    val usbBandwidthRange = camera.usbBandwidthRange
    val coolerOn = camera.coolerOn
    val sensorTempTenths = camera.sensorTempC?.let { (it * 10.0).roundToInt() } ?: 0
    val targetTempTenths = camera.targetTempTenths
    val rampStatus = camera.rampStatus
    val longExposureProgress = camera.longExposureProgress
    val binning = camera.binning
    val pixelFormat = camera.pixelFormat
    val detectedBitDepth = camera.detectedBitDepth
    val rotation = camera.rotationDegrees
    val availableSections = controlPanelSections(
        showHostRoi = showHostRoi || camera.supportsBinning,
        hasCameraInfo = camera.name != null
    ).filter { !captureSettingsOnly || it in setOf(ControlPanelSection.CAPTURE, ControlPanelSection.IMAGE, ControlPanelSection.ROI) }
    LaunchedEffect(availableSections) {
        if (activeSection !in availableSections) {
            onSectionChange(ControlPanelSection.CAPTURE)
        }
    }
    var mountExpanded by remember { mutableStateOf(true) }
    val decreaseCoolingDurationDescription = stringResource(Res.string.panel_decrease_cooling_duration)
    val increaseCoolingDurationDescription = stringResource(Res.string.panel_increase_cooling_duration)
    val decreaseWarmingDurationDescription = stringResource(Res.string.panel_decrease_warming_duration)
    val increaseWarmingDurationDescription = stringResource(Res.string.panel_increase_warming_duration)
    val decreaseRoiXDescription = stringResource(Res.string.panel_decrease_roi_x)
    val increaseRoiXDescription = stringResource(Res.string.panel_increase_roi_x)
    val decreaseRoiYDescription = stringResource(Res.string.panel_decrease_roi_y)
    val increaseRoiYDescription = stringResource(Res.string.panel_increase_roi_y)

    Column(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(280.dp))
            .then(if (captureSettingsOnly) Modifier else Modifier.fillMaxHeight())
            .verticalScroll(rememberScrollState())
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Capture already has editable readouts. Avoid duplicating them above the slider.
        if (!captureSettingsOnly && activeSection != ControlPanelSection.CAPTURE &&
            LocalDensity.current.fontScale <= 1.2f) PanelQuickStrip(
            fps = camera.fps,
            exposureUs = camera.exposureUs,
            gain = camera.gain,
            coolerOn = coolerOn,
            sensorTempTenths = sensorTempTenths,
            targetTempTenths = targetTempTenths,
            onJumpTo = onSectionChange
        )

        PanelSectionTabs(
            sections = availableSections,
            active = activeSection,
            onSelect = onSectionChange
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // ── Device ───────
        if (activeSection == ControlPanelSection.DEVICE) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Camera
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(Res.string.panel_camera), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(camera.name.orEmpty(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = onSwitchCamera,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 32.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Icon(Icons.Default.CameraAlt, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(Res.string.panel_switch_camera), fontSize = 10.sp)
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                cameraPicker?.invoke()
                SectionHeader(stringResource(Res.string.panel_telescope), mountExpanded) { mountExpanded = !mountExpanded }
                AnimatedVisibility(visible = mountExpanded) { mountControls() }

                // Cooler
                if (camera.coolingSupported || camera.sensorTempC != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Text(stringResource(Res.string.panel_cooler), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)

                    // Temperature & Power display
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${formatDecimal(sensorTempTenths / 10.0, 1)}°C",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace
                        )
                        if (camera.coolingSupported && coolerOn) {
                            Text(
                                "${formatDecimal(camera.coolingPowerPct, 0)}%",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    if (coolingChart != null) coolingChart() else CameraCoolingChart(tempHistory)

                    if (camera.canSetTarget) {
                        val minTenths = camera.targetTempMinTenths ?: -500
                        val maxTenths = (camera.targetTempMaxTenths ?: 500).coerceAtLeast(minTenths)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(Res.string.panel_tec), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Switch(
                                checked = coolerOn,
                                enabled = enabled,
                                onCheckedChange = { actions.setCooler(it) },
                                modifier = Modifier.height(24.dp)
                            )
                        }

                        if (coolerOn) {
                            var userTargetText by remember(targetTempTenths) { mutableStateOf((targetTempTenths / 10).toString()) }

                            Text(
                                stringResource(Res.string.panel_sensor_temp, formatDecimal(sensorTempTenths / 10.0, 1)),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = userTargetText,
                                    enabled = enabled,
                                    onValueChange = { v ->
                                        userTargetText = v.filter { c -> c.isDigit() || c == '-' }
                                    },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    label = { Text(stringResource(Res.string.panel_target_temp_label), fontSize = 9.sp) },
                                    suffix = { Text(stringResource(Res.string.panel_celsius_suffix), fontSize = 9.sp) }
                                )
                                FilledTonalButton(
                                    enabled = enabled,
                                    onClick = {
                                        userTargetText.toIntOrNull()?.let { t ->
                                            val clamped = t.coerceIn(
                                                minTenths / 10,
                                                maxTenths / 10
                                            )
                                            userTargetText = clamped.toString()
                                            actions.setTargetTemperature(clamped * 10)
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    shape = MaterialTheme.shapes.small
                                ) { Text(stringResource(Res.string.panel_set), fontSize = 10.sp) }
                            }

                            val presets = listOf(-20, -15, -10, -5, 0, 5, 10).filter { t ->
                                t * 10 in minTenths..maxTenths
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                presets.forEach { preset ->
                                    val isSelected = userTargetText.toIntOrNull() == preset
                                    FilterChip(
                                        selected = isSelected,
                                        enabled = enabled,
                                        onClick = {
                                            userTargetText = preset.toString()
                                            actions.setTargetTemperature(preset * 10)
                                        },
                                        label = { Text("${preset}°", fontSize = 9.sp) },
                                        modifier = Modifier.heightIn(min = 32.dp),
                                        shape = MaterialTheme.shapes.small
                                    )
                                }
                            }

                            // Cool-down ramp
                            var coolDuration by remember { mutableIntStateOf(5) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilledTonalButton(
                                    enabled = enabled,
                                    onClick = {
                                        val target = userTargetText.toIntOrNull() ?: return@FilledTonalButton
                                        val clamped = target.coerceIn(
                                            minTenths / 10,
                                            maxTenths / 10
                                        )
                                        actions.startCoolDown(clamped * 10, coolDuration)
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 32.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(Icons.Default.AcUnit, null, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text(stringResource(Res.string.panel_cool), fontSize = 9.sp)
                                }
                                IconButton(enabled = enabled, onClick = { coolDuration = (coolDuration - 1).coerceAtLeast(1) },
                                    modifier = Modifier.size(24.dp).semantics { contentDescription = decreaseCoolingDurationDescription }) {
                                    Icon(Icons.Default.Remove, null, modifier = Modifier.size(14.dp))
                                }
                                Text("${coolDuration}m", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                IconButton(enabled = enabled, onClick = { coolDuration = (coolDuration + 1).coerceAtMost(30) },
                                    modifier = Modifier.size(24.dp).semantics { contentDescription = increaseCoolingDurationDescription }) {
                                    Icon(Icons.Default.Add, null, modifier = Modifier.size(14.dp))
                                }
                            }

                            // Warm-up ramp
                            var warmDuration by remember { mutableIntStateOf(5) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilledTonalButton(
                                    enabled = enabled,
                                    onClick = { actions.startWarmUp(warmDuration) },
                                    modifier = Modifier.weight(1f).heightIn(min = 32.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                                    ),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Icon(Icons.Default.Whatshot, null, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text(stringResource(Res.string.panel_warm), fontSize = 9.sp)
                                }
                                IconButton(enabled = enabled, onClick = { warmDuration = (warmDuration - 1).coerceAtLeast(1) },
                                    modifier = Modifier.size(24.dp).semantics { contentDescription = decreaseWarmingDurationDescription }) {
                                    Icon(Icons.Default.Remove, null, modifier = Modifier.size(14.dp))
                                }
                                Text("${warmDuration}m", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                IconButton(enabled = enabled, onClick = { warmDuration = (warmDuration + 1).coerceAtMost(30) },
                                    modifier = Modifier.size(24.dp).semantics { contentDescription = increaseWarmingDurationDescription }) {
                                    Icon(Icons.Default.Add, null, modifier = Modifier.size(14.dp))
                                }
                            }

                            if (rampStatus.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(rampStatus, fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.tertiary)
                                    TextButton(enabled = enabled, onClick = actions::stopCoolingRamp,
                                        modifier = Modifier.height(24.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                                        Text(stringResource(Res.string.panel_stop), fontSize = 9.sp, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            } else {
                                val diff = kotlin.math.abs(sensorTempTenths - targetTempTenths) / 10.0
                                val statusColor = if (diff <= 1.0)
                                    MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outline
                                Text(
                                    if (diff <= 1.0) stringResource(Res.string.panel_stabilized) else "Δ${formatDecimal(diff, 1)}°C",
                                    fontSize = 10.sp,
                                    color = statusColor
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Scan button
                OutlinedButton(
                    onClick = onScanDevices,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Default.Search, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(Res.string.panel_scan_devices), fontSize = 10.sp)
                }
            }
        }

        // ── Capture Settings ───────
        if (activeSection == ControlPanelSection.CAPTURE) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!captureSettingsOnly) ExposureSlider(
                    exposureUs = camera.exposureUs,
                    minUs = camera.exposureMinUs,
                    maxUs = camera.exposureMaxUs,
                    longExposure = camera.longExposureEnabled,
                    enabled = manual,
                    onExposureChange = actions::setExposure
                )
                if (camera.autoExposureMode != "OFF") {
                    Text(
                        stringResource(Res.string.panel_exposure_locked_by_ae),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(Res.string.panel_long_exp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (longExposureProgress.isNotEmpty()) {
                            Text(
                                longExposureProgress,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Switch(
                            checked = camera.longExposureEnabled,
                            onCheckedChange = actions::setLongExposure,
                            enabled = manual,
                            modifier = Modifier.height(24.dp)
                        )
                    }
                }

                if (!captureSettingsOnly) GainControl(
                    capability = camera.gainCapability ?: GainCapability(min = 0f, max = 0f, defaultValue = 0f, writable = false),
                    gain = camera.gain,
                    onGainChange = actions::setGain,
                    enabled = manual,
                    writeInProgress = camera.gainBusy
                )

                if (camera.offset != null) OffsetControl(camera, enabled, actions)

                if (usbBandwidth != null && usbBandwidthRange != null &&
                    usbBandwidthRange.first < usbBandwidthRange.last
                ) {
                    var pendingUsbBandwidth by remember(usbBandwidth, usbBandwidthRange) {
                        mutableFloatStateOf(
                            usbBandwidth.coerceIn(
                                usbBandwidthRange.first,
                                usbBandwidthRange.last
                            ).toFloat()
                        )
                    }
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(Res.string.panel_usb_bandwidth),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                pendingUsbBandwidth.toInt().toString(),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            enabled = enabled,
                            value = pendingUsbBandwidth,
                            onValueChange = {
                                pendingUsbBandwidth = kotlin.math.round(it)
                            },
                            onValueChangeFinished = {
                                actions.setUsbBandwidth(pendingUsbBandwidth.toInt())
                            },
                            valueRange = usbBandwidthRange.first.toFloat()..usbBandwidthRange.last.toFloat(),
                            steps = (usbBandwidthRange.last - usbBandwidthRange.first - 1)
                                .coerceIn(0, 100),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            stringResource(Res.string.panel_usb_bandwidth_hint),
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                if (camera.supportedPixelFormats.size > 1) {
                    LabeledCameraOptions(stringResource(Res.string.panel_format)) {
                        for (fmt in camera.supportedPixelFormats) {
                            val label = panelFormatName(fmt, if (fmt == pixelFormat) detectedBitDepth else 0)
                            CameraOptionChip(label, pixelFormat == fmt, enabled) { actions.setPixelFormat(fmt) }
                        }
                    }
                }

                if (camera.supportedReadoutModes.size > 1) {
                    LabeledCameraOptions(stringResource(Res.string.panel_readout)) {
                        for (mode in camera.supportedReadoutModes) {
                            val label = when (mode) {
                                "NORMAL" -> "Normal"
                                "LOW_NOISE" -> "Low Noise"
                                else -> mode.replace('_', ' ')
                            }
                            CameraOptionChip(label, camera.readoutMode == mode, enabled) { actions.setReadoutMode(mode) }
                        }
                    }
                }

                LabeledCameraOptions(stringResource(Res.string.panel_auto_exp)) {
                    val modes = listOf("OFF" to Res.string.panel_ae_off, "CONTINUOUS" to Res.string.panel_ae_cont, "SINGLE_SHOT" to Res.string.panel_ae_once)
                    modes.forEach { (mode, label) ->
                        CameraOptionChip(stringResource(label), camera.autoExposureMode == mode, enabled) {
                            actions.setAutoExposureMode(mode)
                        }
                    }
                }

                if (camera.bayer || pixelFormat.startsWith("RGB") || pixelFormat.startsWith("BAYER") ||
                    camera.cfa in listOf("RGGB", "GBRG", "GRBG", "BGGR")
                ) {
                    LabeledCameraOptions(stringResource(Res.string.panel_awb)) {
                        val modes = listOf("OFF" to Res.string.panel_awb_off, "CONTINUOUS" to Res.string.panel_awb_cont, "ONCE" to Res.string.panel_awb_once)
                        modes.forEach { (mode, label) ->
                            CameraOptionChip(stringResource(label), camera.awbMode == mode, enabled) { actions.setAwbMode(mode) }
                        }
                    }
                }
            }
        }

        // ── Image Control ───────
        if (activeSection == ControlPanelSection.IMAGE) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!captureSettingsOnly) histogram?.invoke()

                if (!captureSettingsOnly) Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(Res.string.panel_auto_stretch),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        enabled = enabled,
                        checked = camera.autoStretch,
                        onCheckedChange = actions::setAutoStretch,
                        modifier = Modifier.height(24.dp)
                    )
                }

                LabeledCameraOptions(stringResource(Res.string.panel_flip_rot)) {
                    CameraOptionChip("H", camera.flipHorizontal, onClick = onFlipH)
                    CameraOptionChip("V", camera.flipVertical, onClick = onFlipV)
                    CameraOptionChip("${rotation}°", rotation != 0) { onRotation((rotation + 90) % 360) }
                }
            }
        }

        // ── ROI ───────
        if (activeSection == ControlPanelSection.ROI) {
            var presetsExpanded by rememberSaveable(sensorWidth, sensorHeight) { mutableStateOf(false) }
            var stackRoiExpanded by rememberSaveable(captureSettingsOnly) { mutableStateOf(!captureSettingsOnly) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showHostRoi) Text(
                    "${roi.width} × ${roi.height}  @  (${roi.x}, ${roi.y})",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("capture-roi-summary")
                )

                if (camera.supportsBinning) LabeledCameraOptions(stringResource(Res.string.panel_bin_label)) {
                    CameraBinningOptions.forEach { n ->
                        CameraOptionChip("${n}×${n}", binning == n, enabled) { actions.setBinning(n) }
                    }
                    if (binning > 1 && (camera.binningUsesHardware || camera.binningUsesSdk || camera.binningUsesSoftware)) {
                        val mode = when {
                            camera.binningUsesHardware && camera.binningUsesSoftware -> Res.string.panel_bin_mixed
                            camera.binningUsesHardware -> Res.string.panel_bin_hardware
                            camera.binningUsesSdk && camera.binningUsesSoftware -> Res.string.panel_bin_sdk_mixed
                            camera.binningUsesSdk -> Res.string.panel_bin_sdk
                            else -> Res.string.panel_bin_software
                        }
                        Text(stringResource(mode), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (showHostRoi) {
                    SectionHeader(
                        title = stringResource(Res.string.panel_stack_roi_manual),
                        expanded = manualRoi,
                        modifier = Modifier.testTag("capture-roi-manual-toggle"),
                        onClick = onToggleManualRoi
                    )
                    if (manualRoi) {
                        TextButton(
                            onClick = { presetsExpanded = !presetsExpanded },
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .testTag("capture-roi-presets-toggle"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Text(stringResource(Res.string.panel_roi_resolution_presets), fontSize = 11.sp)
                            Icon(
                                if (presetsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        if (presetsExpanded) {
                            val presets = buildList {
                                add(stringResource(Res.string.panel_roi_full) to Roi(0, 0, sensorWidth, sensorHeight))
                                fun centered(w: Int, h: Int): Roi {
                                    val cw = w.coerceAtMost(sensorWidth)
                                    val ch = h.coerceAtMost(sensorHeight)
                                    return Roi((sensorWidth - cw) / 2, (sensorHeight - ch) / 2, cw, ch)
                                }
                                fun canFit(w: Int, h: Int) = sensorWidth >= w && sensorHeight >= h
                                if (canFit(3840, 2160) && (sensorWidth > 3840 || sensorHeight > 2160)) add("3840x2160" to centered(3840, 2160))
                                if (canFit(2560, 1440)) add("2560x1440" to centered(2560, 1440))
                                if (canFit(2160, 2160)) add("2160x2160" to centered(2160, 2160))
                                if (canFit(1920, 1080)) add("1920x1080" to centered(1920, 1080))
                                if (canFit(1200, 1200)) add("1200x1200" to centered(1200, 1200))
                                if (canFit(1280, 960))  add("1280x960" to centered(1280, 960))
                                if (canFit(1280, 720))  add("1280x720" to centered(1280, 720))
                                if (canFit(1024, 768))  add("1024x768" to centered(1024, 768))
                                if (canFit(960, 960))   add("960x960" to centered(960, 960))
                                if (canFit(640, 480))   add("640x480" to centered(640, 480))
                                if (canFit(480, 480))   add("480x480" to centered(480, 480))
                                if (canFit(320, 240))   add("320x240" to centered(320, 240))
                                if (canFit(320, 320))   add("320x320" to centered(320, 320))
                                if (canFit(1920, 128))  add("1920x128" to centered(1920, 128))
                                if (canFit(1920, 64))   add("1920x64" to centered(1920, 64))
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .testTag("capture-roi-presets"),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                presets.forEach { (label, preset) ->
                                    FilterChip(
                                        enabled = enabled,
                                        selected = roi.width == preset.width && roi.height == preset.height,
                                        onClick = { onRoiChange(RoiEditing.normalize(preset, limits)) },
                                        label = { Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false) },
                                        shape = MaterialTheme.shapes.small
                                    )
                                }
                            }
                        }

                        RoiSliderGrid(
                            roi = roi,
                            limits = limits,
                            sensorWidth = sensorWidth,
                            sensorHeight = sensorHeight,
                            enabled = enabled,
                            paired = captureSettingsOnly && LocalDensity.current.fontScale <= 1.3f,
                            decreaseRoiXDescription = decreaseRoiXDescription,
                            increaseRoiXDescription = increaseRoiXDescription,
                            decreaseRoiYDescription = decreaseRoiYDescription,
                            increaseRoiYDescription = increaseRoiYDescription,
                            onRoiChange = onRoiChange
                        )
                    }
                    if (manualRoi || roi != appliedRoi) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(enabled = enabled, onClick = { onRoiChange(RoiEditing.fullFrame(limits)) }) {
                                Text(stringResource(Res.string.panel_reset_roi), fontSize = 11.sp)
                            }
                            Button(
                                onClick = onApplyRoi,
                                enabled = enabled && !camera.roiApplying && roi != appliedRoi,
                                modifier = Modifier.weight(1f).heightIn(min = 36.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(Res.string.panel_roi_apply_current), fontSize = 11.sp)
                            }
                        }
                    }
                    if (roiBudgetControls != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SectionHeader(
                            title = stringResource(Res.string.stack_roi_title),
                            expanded = stackRoiExpanded,
                            modifier = Modifier.testTag("capture-stack-range-toggle"),
                            onClick = { stackRoiExpanded = !stackRoiExpanded }
                        )
                        AnimatedVisibility(visible = stackRoiExpanded) {
                            Box(Modifier.fillMaxWidth()) { roiBudgetControls.invoke() }
                        }
                    }
                }
            }
        }

        // ── Info ───────
        if (camera.name != null) {
            if (activeSection == ControlPanelSection.INFO) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow(stringResource(Res.string.panel_info_camera), camera.name.orEmpty())
                    InfoRow(stringResource(Res.string.panel_info_sn), camera.serialNumber ?: "—")
                    InfoRow(stringResource(Res.string.panel_info_sensor), camera.sensorName ?: "—")
                    InfoRow(stringResource(Res.string.panel_info_resolution), "${camera.sensorWidth.takeIf { it > 0 } ?: sensorWidth} x ${camera.sensorHeight.takeIf { it > 0 } ?: sensorHeight}")
                    val displayBitDepth = when {
                        pixelFormat == "RGB24" || pixelFormat.endsWith("8") && pixelFormat != "RGB48" -> 8
                        else -> detectedBitDepth
                    }
                    InfoRow(stringResource(Res.string.panel_info_bit_depth), displayBitDepth.takeIf { it > 0 }?.let { "$it-bit" } ?: "—")
                    InfoRow(stringResource(Res.string.panel_info_format), panelFormatName(pixelFormat, displayBitDepth))
                    InfoRow(stringResource(Res.string.panel_info_roi), "${appliedRoi.width} x ${appliedRoi.height}")
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SectionHeader(
    title: String,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Icon(
            if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun RoiSliderGrid(
    roi: Roi,
    limits: RoiEditingLimits,
    sensorWidth: Int,
    sensorHeight: Int,
    enabled: Boolean,
    paired: Boolean,
    decreaseRoiXDescription: String,
    increaseRoiXDescription: String,
    decreaseRoiYDescription: String,
    increaseRoiYDescription: String,
    onRoiChange: (Roi) -> Unit
) {
    val widthCell: @Composable (Modifier) -> Unit = { cellModifier ->
        RoiSizeSlider(
            label = stringResource(Res.string.panel_width_label, roi.width),
            value = roi.width,
            range = limits.minWidth.coerceIn(1, sensorWidth).toFloat()..sensorWidth.toFloat(),
            enabled = enabled,
            modifier = cellModifier,
            onValueChange = { onRoiChange(RoiEditing.resizeWidth(roi, it, limits)) }
        )
    }
    val heightCell: @Composable (Modifier) -> Unit = { cellModifier ->
        RoiSizeSlider(
            label = stringResource(Res.string.panel_height_label, roi.height),
            value = roi.height,
            range = limits.minHeight.coerceIn(1, sensorHeight).toFloat()..sensorHeight.toFloat(),
            enabled = enabled,
            modifier = cellModifier,
            onValueChange = { onRoiChange(RoiEditing.resizeHeight(roi, it, limits)) }
        )
    }
    val offsetXCell: @Composable (Modifier) -> Unit = { cellModifier ->
        RoiOffsetSlider(
            label = stringResource(Res.string.panel_offset_x_label, roi.x),
            value = roi.x,
            range = 0f..(sensorWidth - roi.width).toFloat().coerceAtLeast(0f),
            enabled = enabled,
            decreaseDescription = decreaseRoiXDescription,
            increaseDescription = increaseRoiXDescription,
            onDecrease = {
                onRoiChange(RoiEditing.moveX(roi, roi.x - limits.offsetXStep.coerceAtLeast(1), limits))
            },
            onIncrease = {
                onRoiChange(RoiEditing.moveX(roi, roi.x + limits.offsetXStep.coerceAtLeast(1), limits))
            },
            modifier = cellModifier,
            onValueChange = { onRoiChange(RoiEditing.moveX(roi, it, limits)) }
        )
    }
    val offsetYCell: @Composable (Modifier) -> Unit = { cellModifier ->
        RoiOffsetSlider(
            label = stringResource(Res.string.panel_offset_y_label, roi.y),
            value = roi.y,
            range = 0f..(sensorHeight - roi.height).toFloat().coerceAtLeast(0f),
            enabled = enabled,
            decreaseDescription = decreaseRoiYDescription,
            increaseDescription = increaseRoiYDescription,
            onDecrease = {
                onRoiChange(RoiEditing.moveY(roi, roi.y - limits.offsetYStep.coerceAtLeast(1), limits))
            },
            onIncrease = {
                onRoiChange(RoiEditing.moveY(roi, roi.y + limits.offsetYStep.coerceAtLeast(1), limits))
            },
            modifier = cellModifier,
            onValueChange = { onRoiChange(RoiEditing.moveY(roi, it, limits)) }
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (paired) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                widthCell(Modifier.weight(1f))
                heightCell(Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                offsetXCell(Modifier.weight(1f))
                offsetYCell(Modifier.weight(1f))
            }
        } else {
            widthCell(Modifier.fillMaxWidth())
            heightCell(Modifier.fillMaxWidth())
            offsetXCell(Modifier.fillMaxWidth())
            offsetYCell(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RoiSizeSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValueChange: (Int) -> Unit
) {
    Column(modifier) {
        Text(
            label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Slider(
            enabled = enabled,
            value = value.toFloat(),
            onValueChange = { onValueChange(it.toInt()) },
            valueRange = range,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun RoiOffsetSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    decreaseDescription: String,
    increaseDescription: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
    onValueChange: (Int) -> Unit
) {
    Column(modifier) {
        Text(
            label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                enabled = enabled,
                onClick = onDecrease,
                modifier = Modifier.size(28.dp).semantics { contentDescription = decreaseDescription }
            ) {
                Icon(Icons.Default.Remove, null, modifier = Modifier.size(16.dp))
            }
            Slider(
                enabled = enabled,
                value = value.toFloat(),
                onValueChange = { onValueChange(it.toInt()) },
                valueRange = range,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                enabled = enabled,
                onClick = onIncrease,
                modifier = Modifier.size(28.dp).semantics { contentDescription = increaseDescription }
            ) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabeledCameraOptions(label: String, options: @Composable () -> Unit) {
    val spacing = Arrangement.spacedBy(4.dp)
    FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = spacing, verticalArrangement = spacing,
        maxItemsInEachRow = if (LocalDensity.current.fontScale >= 2f) 1 else 2
    ) {
        Text(label, Modifier.align(Alignment.CenterVertically).width(IntrinsicSize.Max),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        // Measure the choices as one group before deciding whether they fit beside the label.
        FlowRow(Modifier.align(Alignment.CenterVertically), horizontalArrangement = spacing, verticalArrangement = spacing) {
            options()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraOptionChip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    FilterChip(selected = selected, enabled = enabled, onClick = onClick,
        label = { Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false) }, shape = MaterialTheme.shapes.small)
}

private fun panelFormatName(format: String, detectedDepth: Int): String {
    val display = format.replace('_', ' ')
    if (detectedDepth !in 10..16 || format.startsWith("RGB") || format.endsWith("8")) return display
    return display.trimEnd { it.isDigit() } + detectedDepth
}

/** Only one focused section is visible at a time, with direct tab access. */
enum class ControlPanelSection(val labelRes: StringResource) {
    CAPTURE(Res.string.panel_section_capture),
    DEVICE(Res.string.panel_section_device),
    IMAGE(Res.string.panel_section_image),
    ROI(Res.string.panel_section_roi),
    INFO(Res.string.panel_section_info),
}

fun controlPanelSections(
    showHostRoi: Boolean,
    hasCameraInfo: Boolean
): List<ControlPanelSection> = ControlPanelSection.entries.filter { section ->
    (section != ControlPanelSection.ROI || showHostRoi) &&
        (section != ControlPanelSection.INFO || hasCameraInfo)
}

/** Always-visible readout strip; tapping a value jumps to its section. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelQuickStrip(
    fps: Float,
    exposureUs: Float,
    gain: Float,
    coolerOn: Boolean,
    sensorTempTenths: Int,
    targetTempTenths: Int,
    onJumpTo: (ControlPanelSection) -> Unit
) {
    val dimens = ObservatoryTheme.dimens
    Surface(
        color = ObservatoryTheme.colors.card,
        shape = RoundedCornerShape(dimens.radiusMedium),
        modifier = Modifier.fillMaxWidth()
    ) {
        // Wrap complete label/value groups rather than clipping a digit in a weighted cell.
        FlowRow(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickCell(
                label = stringResource(Res.string.panel_exposure),
                value = ObservatoryExposureFormat.format(exposureUs),
                onClick = { onJumpTo(ControlPanelSection.CAPTURE) }
            )
            QuickCell(
                label = stringResource(Res.string.panel_gain),
                value = formatDecimal(gain.toDouble(), 0),
                onClick = { onJumpTo(ControlPanelSection.CAPTURE) }
            )
            QuickCell(
                label = stringResource(Res.string.panel_cooler),
                value = if (coolerOn || sensorTempTenths != 0) {
                    formatDecimal(sensorTempTenths / 10.0, 1) + "°C"
                } else {
                    "—"
                },
                detail = if (coolerOn) "→ " + formatDecimal(targetTempTenths / 10.0, 1) + "°C" else null,
                onClick = { onJumpTo(ControlPanelSection.DEVICE) }
            )
            QuickCell(
                label = stringResource(Res.string.panel_fps_label_short),
                value = formatDecimal(fps.toDouble(), 1),
                onClick = null
            )
        }
    }
}

@Composable
private fun QuickCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = ObservatoryType.readoutMedium.copy(fontSize = 11.sp),
            color = ObservatoryTheme.colors.readout,
            maxLines = 1
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/** Section switcher: large targets, horizontally scrollable for narrow panels. */
@Composable
private fun PanelSectionTabs(
    sections: List<ControlPanelSection>,
    active: ControlPanelSection,
    onSelect: (ControlPanelSection) -> Unit
) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val sidePadding = if (largeText) 2.dp else 10.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(if (largeText) 1.dp else 4.dp)
    ) {
        sections.forEach { section ->
            val selected = section == active
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 44.dp)
                    .testTag("capture-panel-tab-${section.name}")
                    .clickable { onSelect(section) }
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = sidePadding, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(section.labelRes),
                        modifier = Modifier.widthIn(min = 48.dp - sidePadding * 2),
                        textAlign = TextAlign.Center,
                        fontSize = if (largeText) 10.sp else 12.sp,
                        letterSpacing = 0.sp,
                        softWrap = false,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun OffsetControl(
    camera: ObservatoryCameraUi,
    canControl: Boolean,
    actions: ObservatoryCaptureActions
) {
    var text by remember(camera.offset) {
        mutableStateOf(camera.offset?.toString()?.removeSuffix(".0").orEmpty())
    }
    val parsed = text.toDoubleOrNull()?.toFloat()?.takeIf {
        it.isFinite() && it >= (camera.offsetMin ?: -Float.MAX_VALUE) && it <= (camera.offsetMax ?: Float.MAX_VALUE)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ObservatoryNumberField(
            label = camera.offsetLabel.ifBlank { "Offset" },
            value = text,
            onValueChange = { text = it },
            enabled = canControl && camera.connected,
            modifier = Modifier.weight(1f)
        )
        ObservatoryActionButton(
            text = stringResource(Res.string.observatory_capture_offset_apply),
            onClick = { parsed?.let { actions.setOffset(it) } },
            enabled = canControl && camera.connected && parsed != null,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun CameraCoolingChart(tempHistory: List<TempHistoryPoint>) {
    // Temperature/Power chart
    if (tempHistory.size >= 2) {
        val tempColor = MaterialTheme.colorScheme.primary
        val powerColor = MaterialTheme.colorScheme.tertiary
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
        ) {
            val w = size.width
            val h = size.height
            val pts = tempHistory
            if (pts.size < 2) return@Canvas
            val timeStart = pts.first().timestampMs
            val timeEnd = pts.last().timestampMs
            val timeRange = (timeEnd - timeStart).coerceAtLeast(1)

            val tempMin = pts.minOf { it.sensorTenths } - 20
            val tempMax = pts.maxOf { it.sensorTenths } + 20
            val tempRange = (tempMax - tempMin).coerceAtLeast(1)

            val tempPath = Path()
            val powerPath = Path()
            pts.forEachIndexed { i, p ->
                val x = ((p.timestampMs - timeStart).toFloat() / timeRange) * w
                val yTemp = h - ((p.sensorTenths - tempMin).toFloat() / tempRange) * h
                val yPower = h - (p.powerPct / 100f) * h
                if (i == 0) {
                    tempPath.moveTo(x, yTemp)
                    powerPath.moveTo(x, yPower)
                } else {
                    tempPath.lineTo(x, yTemp)
                    powerPath.lineTo(x, yPower)
                }
            }
            drawPath(powerPath, powerColor.copy(alpha = 0.4f), style = Stroke(width = 1.5f))
            drawPath(tempPath, tempColor, style = Stroke(width = 2f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.panel_temp_legend), fontSize = 8.sp, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(Res.string.panel_power_legend), fontSize = 8.sp, color = MaterialTheme.colorScheme.tertiary)
            }
            val duration = (tempHistory.last().timestampMs - tempHistory.first().timestampMs) / 1000
            Text("${duration / 60}m${duration % 60}s", fontSize = 8.sp,
                color = MaterialTheme.colorScheme.outline)
        }
    }
}
