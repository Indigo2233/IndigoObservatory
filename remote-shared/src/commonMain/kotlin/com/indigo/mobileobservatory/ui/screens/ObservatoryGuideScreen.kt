@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ExposureSlider
import com.indigo.mobileobservatory.ui.components.GainControl
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryMetric
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

private val RA_ALGORITHMS = listOf(
    "IDENTITY",
    "HYSTERESIS",
    "LOW_PASS",
    "LOW_PASS_2",
    "Z_FILTER",
    "RESIST_SWITCH",
    "PREDICTIVE_RA"
)

private val DEC_ALGORITHMS = listOf(
    "IDENTITY",
    "HYSTERESIS",
    "LOW_PASS",
    "LOW_PASS_2",
    "Z_FILTER",
    "RESIST_SWITCH"
)

@Composable
fun ObservatoryGuideScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    previewSlot: (@Composable (Modifier, ImageBitmap?) -> Unit)? = null,
    previewImage: ImageBitmap? = state.guidePreview
) {
    val guide = state.guide
    val canControl = state.canControl && state.capabilities.guide
    val guideDevice = state.equipment.devices.firstOrNull { it.key == "guide_camera" }
    val guideGainLabel = stringResource(Res.string.observatory_capture_gain)
    val fallbackGain = remember(guide.gain, guide.gainCapability, guideGainLabel) {
        guide.gainCapability ?: GainCapability(
            label = guideGainLabel,
            min = 0f,
            max = maxOf(100f, guide.gain.coerceAtLeast(0f)),
            step = 1f,
            defaultValue = guide.gain,
            decimalPlaces = 2,
            writable = false
        )
    }
    var stepsText by remember(guide.calibrationSteps) {
        mutableStateOf(guide.calibrationSteps.toString())
    }
    var distanceText by remember(guide.calibrationDistancePx) {
        mutableStateOf(formatDecimal(guide.calibrationDistancePx, 1))
    }
    var pulseText by remember(guide.calibrationPulseMs) {
        mutableStateOf(guide.calibrationPulseMs.toString())
    }
    var raAggText by remember(guide.raAggressiveness) {
        mutableStateOf(formatDecimal(guide.raAggressiveness, 2))
    }
    var decAggText by remember(guide.decAggressiveness) {
        mutableStateOf(formatDecimal(guide.decAggressiveness, 2))
    }
    var raMinMoveText by remember(guide.minMovePx) {
        mutableStateOf(formatDecimal(guide.minMovePx, 2))
    }
    var decMinMoveText by remember(guide.decMinMovePx) {
        mutableStateOf(formatDecimal(guide.decMinMovePx, 2))
    }
    val steps = stepsText.toIntOrNull()?.takeIf { it in 5..20 }
    val distance = distanceText.toDoubleOrNull()?.takeIf { it in 10.0..50.0 }
    val pulse = pulseText.toIntOrNull()?.takeIf { it in 300..5000 }
    val raAgg = raAggText.toDoubleOrNull()?.takeIf { it in 0.1..1.0 }
    val decAgg = decAggText.toDoubleOrNull()?.takeIf { it in 0.1..1.0 }
    val raMinMove = raMinMoveText.toDoubleOrNull()?.takeIf { it in 0.05..1.0 }
    val decMinMove = decMinMoveText.toDoubleOrNull()?.takeIf { it in 0.05..1.0 }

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
        val previewModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
        if (previewSlot != null) {
            previewSlot(previewModifier, previewImage)
        } else {
            GuidePreview(
                bitmap = previewImage,
                connected = guide.connected,
                modifier = previewModifier
            )
        }

        if (!guide.connected) {
            val firstCandidate = guideDevice?.candidates?.firstOrNull()
            val connectAction: (@Composable () -> Unit)? = if (firstCandidate != null) {
                {
                    ObservatoryActionButton(
                        text = firstCandidate.label,
                        onClick = {
                            actions.guide.connectGuideCamera(firstCandidate.serialNumber.orEmpty())
                        },
                        enabled = canControl && !firstCandidate.serialNumber.isNullOrBlank(),
                        tone = ObservatoryButtonTone.PRIMARY
                    )
                }
            } else null
            ObservatoryNotice(
                title = stringResource(Res.string.observatory_capture_guide_unavailable),
                body = stringResource(Res.string.observatory_capture_guide_connect),
                tone = NoticeTone.WARNING,
                primaryAction = {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_guide_scan),
                        onClick = actions.guide::scanGuideCamera,
                        enabled = canControl
                    )
                },
                secondaryAction = connectAction
            )
        } else {
            ObservatoryCard(
                title = stringResource(Res.string.observatory_tool_guiding),
                subtitle = guide.status.ifBlank {
                    if (guide.running) stringResource(Res.string.observatory_capture_guide_running)
                    else stringResource(Res.string.observatory_capture_guide_idle)
                }
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_guide_rms_total),
                        value = "${formatDecimal(guide.totalRmsPx, 2)} px",
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_guide_rms_ra),
                        value = "${formatDecimal(guide.raRmsPx, 2)} px",
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryMetric(
                        label = stringResource(Res.string.observatory_guide_rms_dec),
                        value = "${formatDecimal(guide.decRmsPx, 2)} px",
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = "${stringResource(Res.string.observatory_guide_stars)}: ${guide.starCount} · ${guide.calibrationState}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ObservatoryActionButton(
                        text = if (guide.running) stringResource(Res.string.observatory_stop)
                        else stringResource(Res.string.observatory_start),
                        onClick = if (guide.running) actions.guide::stopGuiding else actions.guide::startGuiding,
                        enabled = canControl,
                        tone = if (guide.running) ObservatoryButtonTone.DANGER else ObservatoryButtonTone.GOOD,
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_guide_auto_star),
                        onClick = actions.guide::autoSelectStar,
                        enabled = canControl,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_guide_calibrate),
                        onClick = actions.guide::startCalibration,
                        enabled = canControl && !guide.calibrating,
                        modifier = Modifier.weight(1f)
                    )
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_guide_clear_calibration),
                        onClick = actions.guide::clearCalibration,
                        enabled = canControl,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_guide_camera_settings)) {
            ExposureSlider(
                exposureUs = guide.exposureUs,
                minUs = guide.exposureMinUs,
                maxUs = guide.exposureMaxUs,
                enabled = canControl && guide.connected,
                onExposureChange = actions.guide::setExposure,
                modifier = Modifier.fillMaxWidth()
            )
            GainControl(
                capability = fallbackGain,
                gain = guide.gain,
                onGainChange = actions.guide::setGain,
                enabled = canControl && guide.connected,
                writeInProgress = guide.gainBusy,
                modifier = Modifier.fillMaxWidth()
            )
            if (guide.supportedPixelFormats.isNotEmpty()) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_capture_pixel_format))
                FlowChips(
                    values = guide.supportedPixelFormats,
                    selected = guide.pixelFormat,
                    enabled = canControl && guide.connected,
                    onSelect = actions.guide::setPixelFormat
                )
            }
            if (guide.supportedReadoutModes.isNotEmpty()) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_capture_readout_mode))
                FlowChips(
                    values = guide.supportedReadoutModes,
                    selected = guide.readoutMode,
                    enabled = canControl && guide.connected,
                    onSelect = actions.guide::setReadoutMode
                )
            }
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_guide_multi_star),
                checked = guide.multiStarEnabled,
                onCheckedChange = actions.guide::setMultiStar,
                enabled = canControl && guide.connected
            )
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_guide_calibration)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_steps),
                    value = stepsText,
                    onValueChange = { stepsText = it.filter(Char::isDigit) },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_distance),
                    value = distanceText,
                    onValueChange = { distanceText = it },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_pulse),
                    value = pulseText,
                    onValueChange = { pulseText = it.filter(Char::isDigit) },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_guide_apply_calibration),
                onClick = {
                    requireNotNull(steps).also(actions.guide::setCalibrationSteps)
                    requireNotNull(distance).also(actions.guide::setCalibrationDistance)
                    requireNotNull(pulse).also(actions.guide::setCalibrationPulseMs)
                },
                enabled = canControl && guide.connected && steps != null && distance != null && pulse != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth()
            )
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_guide_algorithm)) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_guide_ra_algorithm))
            FlowChips(
                values = RA_ALGORITHMS,
                selected = guide.algorithm,
                enabled = canControl && guide.connected,
                onSelect = actions.guide::setAlgorithm
            )
            ObservatorySectionHeader(stringResource(Res.string.observatory_guide_dec_algorithm))
            FlowChips(
                values = DEC_ALGORITHMS,
                selected = guide.decAlgorithm,
                enabled = canControl && guide.connected,
                onSelect = actions.guide::setDecAlgorithm
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_ra_aggressiveness),
                    value = raAggText,
                    onValueChange = { raAggText = it },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_dec_aggressiveness),
                    value = decAggText,
                    onValueChange = { decAggText = it },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_ra_min_move),
                    value = raMinMoveText,
                    onValueChange = { raMinMoveText = it },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_guide_dec_min_move),
                    value = decMinMoveText,
                    onValueChange = { decMinMoveText = it },
                    enabled = canControl && guide.connected,
                    modifier = Modifier.weight(1f)
                )
            }
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_guide_apply_algorithm),
                onClick = {
                    requireNotNull(raAgg).also(actions.guide::setRaAggressiveness)
                    requireNotNull(decAgg).also(actions.guide::setDecAggressiveness)
                    requireNotNull(raMinMove).also(actions.guide::setMinMovePx)
                    requireNotNull(decMinMove).also(actions.guide::setDecMinMovePx)
                },
                enabled = canControl && guide.connected && raAgg != null && decAgg != null &&
                    raMinMove != null && decMinMove != null,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth()
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_guide_reverse_ra),
                checked = guide.reverseRa,
                onCheckedChange = actions.guide::setReverseRa,
                enabled = canControl && guide.connected
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_guide_reverse_dec),
                checked = guide.reverseDec,
                onCheckedChange = actions.guide::setReverseDec,
                enabled = canControl && guide.connected
            )
        }
    }
}

@Composable
private fun GuidePreview(
    bitmap: ImageBitmap?,
    connected: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier.background(Color.Black).testTag("guide-preview")) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(Res.string.observatory_guide_preview),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Default.CenterFocusWeak,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(32.dp)
                )
                Text(
                    if (connected) stringResource(Res.string.observatory_capture_waiting_frame)
                    else stringResource(Res.string.observatory_capture_guide_unavailable),
                    color = Color.White.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun FlowChips(
    values: List<String>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        values.forEach { value ->
            val active = value.equals(selected, ignoreCase = true)
            Surface(
                selected = active,
                onClick = { onSelect(value) },
                enabled = enabled,
                color = if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = value,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

