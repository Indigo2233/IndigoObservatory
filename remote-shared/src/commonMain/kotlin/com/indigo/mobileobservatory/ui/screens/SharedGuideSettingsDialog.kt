package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.guide.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.GainControl
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.settings.GuideNumberSpec
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideActions
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi

private val exposureSpec = GuideNumberSpec("0.05", "5", "0.05", 2)
private val stepsSpec = GuideNumberSpec("5", "20", "1")
private val distanceSpec = GuideNumberSpec("10", "50", "1", 2)
private val pulseSpec = GuideNumberSpec("300", "5000", "100")
private val aggressionSpec = GuideNumberSpec("10", "100", "1")
private val minMoveSpec = GuideNumberSpec("0.05", "1", "0.01", 2)
private val focalSpec = GuideNumberSpec("0", "10000", "1", 2, blankIsZero = true)
private val guideRateSpec = GuideNumberSpec("0.1", "1", "0.1", 2)

@Composable
fun SharedGuideSettingsDialog(
    guide: ObservatoryGuideUi,
    actions: ObservatoryGuideActions,
    onDismiss: () -> Unit,
    guiding: Boolean,
    exposing: Boolean,
    canGuideControl: Boolean = true
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val labels = listOf(Res.string.guide_camera, Res.string.calibration, Res.string.gw_algorithms, Res.string.gw_optics)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(12.dp).widthIn(max = 960.dp).fillMaxWidth().fillMaxHeight(.96f)
                .testTag("guide-settings-dialog"),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column {
                Text(stringResource(Res.string.gw_settings_title), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val sidebar = maxWidth >= 680.dp && LocalDensity.current.fontScale <= 1.3f
                    if (sidebar) {
                        Row(Modifier.fillMaxSize()) {
                            Column(Modifier.width(168.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                                .padding(12.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                labels.forEachIndexed { index, label ->
                                    GuideSettingsCategory(stringResource(label), tab == index, { tab = index }, Modifier.fillMaxWidth())
                                }
                            }
                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            GuideSettingsContent(guide, actions, tab, canGuideControl, Modifier.weight(1f).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp).selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                labels.forEachIndexed { index, label ->
                                    GuideSettingsCategory(stringResource(label), tab == index, { tab = index })
                                }
                            }
                            GuideSettingsContent(guide, actions, tab, canGuideControl, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (canGuideControl && guiding) OutlinedButton(onClick = { actions.stopGuiding() }, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.gw_stop_guiding)) }
                        if (canGuideControl && exposing) OutlinedButton(onClick = { actions.setExposureRunning(false) }, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.gw_stop_exposure)) }
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("guide-settings-close")) { Text(stringResource(Res.string.close)) }
                }
            }
        }
    }
}

@Composable
private fun GuideSettingsCategory(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.selectable(selected = selected, onClick = onSelect, role = Role.Tab),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
    }
}

@Composable
private fun GuideSettingsContent(
    guide: ObservatoryGuideUi,
    actions: ObservatoryGuideActions,
    tab: Int,
    canGuideControl: Boolean,
    modifier: Modifier
) {
    // Each category owns its scroll position; selecting a category starts at its heading.
    key(tab) {
        Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp).testTag("guide-settings-content"),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            when (tab) {
                0 -> GuideCameraSettings(guide, actions)
                1 -> GuideCalibrationSettings(guide, actions, canGuideControl)
                2 -> GuideAlgorithmSettings(guide, actions)
                3 -> GuideOpticsSettings(guide, actions)
            }
        }
    }
}

@Composable
private fun GuideCameraSettings(guide: ObservatoryGuideUi, actions: ObservatoryGuideActions) {
    val enabled = guide.connected && !guide.gainBusy
    GuideNumberSetting(stringResource(Res.string.guide_exposure), guide.exposureUs / 1_000_000, exposureSpec, "s", "exposure",
        { actions.setExposure(it * 1_000_000) }, enabled)
    guide.gainCapability?.let {
        GainControl(capability = it, gain = guide.gain, onGainChange = actions::setGain, enabled = enabled, writeInProgress = guide.gainBusy)
    }
    val details = guide.details
    GuideSettingsHeading(stringResource(Res.string.gw_bit_depth))
    GuideSettingsChoice(guide.supportedPixelFormats, guide.pixelFormat,
        { details.formatLabels[it] ?: it }, actions::setPixelFormat, enabled)
    GuideSettingsHeading(stringResource(Res.string.gw_readout))
    if (details.nativeModes.isNotEmpty()) GuideSettingsChoice(details.nativeModes.keys.toList(), details.nativeId,
        { details.nativeModes[it] ?: it }, actions::setNativeReadoutMode, enabled)
    else GuideSettingsChoice(guide.supportedReadoutModes, guide.readoutMode, { details.readoutLabels[it] ?: it },
        actions::setReadoutMode, enabled)
    GuideSettingsHelp(stringResource(Res.string.gw_raw_help))
}

@Composable
private fun GuideCalibrationSettings(
    guide: ObservatoryGuideUi,
    actions: ObservatoryGuideActions,
    canGuideControl: Boolean
) {
    val details = guide.details
    val calibrating = guide.calibrating
    val running = guide.running || guide.autoStarting
    val scale = details.scale
    val pulse = details.recommendedPulseMs
    GuideNumberSetting(stringResource(Res.string.gw_focal_label), guide.details.focalLengthMm, focalSpec, "mm", "calibration-focal",
        actions::setFocalLength, !calibrating && !running)
    guide.details.pixelSizeUm?.let {
        Text(stringResource(Res.string.gw_pixel_um, formatDecimal(it.toDouble(), 2)), style = MaterialTheme.typography.bodyMedium)
    }
    GuideNumberSetting(stringResource(Res.string.gw_steps), guide.calibrationSteps.toFloat(), stepsSpec, "", "steps",
        { actions.setCalibrationSteps(it.toInt()) }, !calibrating)
    GuideNumberSetting(stringResource(Res.string.gw_travel_label), guide.calibrationDistancePx.toFloat(), distanceSpec, "px", "distance",
        { actions.setCalibrationDistance(it.toDouble()) }, !calibrating)
    GuideNumberSetting(stringResource(Res.string.gw_guide_rate), details.rateSidereal, guideRateSpec, "×", "guide-rate",
        actions::setGuideRateSidereal, !calibrating)
    GuideSettingsHelp(stringResource(Res.string.gw_guide_rate_help))
    if (scale != null && pulse != null) {
        Text(stringResource(Res.string.gw_calibration_scale, formatDecimal(scale.toDouble(), 3)), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(Res.string.gw_auto_pulse, pulse, pulse),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("guide-auto-pulse"))
    } else {
        GuideSettingsHelp(stringResource(Res.string.gw_calibration_missing_optics))
        GuideNumberSetting(stringResource(Res.string.gw_pulse_label), guide.calibrationPulseMs.toFloat(), pulseSpec, "ms", "pulse",
            { actions.setCalibrationPulseMs(it.toInt()) }, !calibrating)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    GuideToggle(stringResource(Res.string.gw_backlash), details.backlashEnabled, actions::setBacklashEnabled)
    GuideSettingsHelp(stringResource(Res.string.gw_calibration_help))
    details.calibration?.let {
        Text(stringResource(Res.string.gw_calibration_used_pulse, it.pulseMs), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(Res.string.guide_rates, formatDecimal(it.eastRatePxPerSec.toDouble(), 2), formatDecimal(it.northRatePxPerSec.toDouble(), 2)), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(Res.string.gw_calibration_result, it.eastSteps, it.northSteps, it.raBacklashMs, it.decBacklashMs, formatDecimal(it.fitResidualPx.toDouble(), 2)),
            style = MaterialTheme.typography.bodySmall)
        Text(stringResource(Res.string.gw_calibration_return, formatDecimal(it.raReturnResidualPx.toDouble(), 2), formatDecimal(it.decReturnResidualPx.toDouble(), 2)), style = MaterialTheme.typography.bodySmall)
        it.advisories.forEach { advisory -> Text(stringResource(when (advisory) {
            GuideCalibrationAdvisory.TOO_FEW_STEPS -> Res.string.gw_advisory_steps
            GuideCalibrationAdvisory.FIT_RESIDUAL -> Res.string.gw_advisory_fit
            GuideCalibrationAdvisory.RA_RETURN_OFFSET -> Res.string.gw_advisory_ra_return
            GuideCalibrationAdvisory.DEC_RETURN_OFFSET -> Res.string.gw_advisory_dec_return
            GuideCalibrationAdvisory.REVERSE_RESPONSE -> Res.string.gw_advisory_reverse
            GuideCalibrationAdvisory.AXIS_ANGLE -> Res.string.gw_advisory_axes
            GuideCalibrationAdvisory.BACKLASH_UNCERTAIN -> Res.string.gw_advisory_backlash
        }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { if (calibrating) actions.stopGuiding() else actions.startCalibration() },
            enabled = canGuideControl && !running, shape = MaterialTheme.shapes.small) {
            Text(stringResource(if (calibrating) Res.string.gw_stop_guiding else Res.string.calibration))
        }
        TextButton(onClick = actions::clearCalibration, enabled = !calibrating && !running) { Text(stringResource(Res.string.clear)) }
    }
}

@Composable
private fun GuideAlgorithmSettings(guide: ObservatoryGuideUi, actions: ObservatoryGuideActions) {
    val algorithm = GuideAlgorithm.entries.firstOrNull { it.name == guide.algorithm } ?: return
    val decAlgorithm = GuideAlgorithm.entries.firstOrNull { it.name == guide.decAlgorithm } ?: return
    val names = GuideAlgorithm.entries.associateWith { stringResource(when (it) {
        GuideAlgorithm.IDENTITY -> Res.string.gw_algorithm_identity
        GuideAlgorithm.Z_FILTER -> Res.string.gw_algorithm_zfilter
        GuideAlgorithm.HYSTERESIS -> Res.string.guide_algorithm_hysteresis
        GuideAlgorithm.LOW_PASS -> Res.string.guide_algorithm_low_pass
        GuideAlgorithm.LOW_PASS_2 -> Res.string.gw_algorithm_lowpass2
        GuideAlgorithm.RESIST_SWITCH -> Res.string.guide_algorithm_resist_switch
        GuideAlgorithm.PREDICTIVE_RA -> Res.string.guide_algorithm_predictive_ra
    }) }
    GuideSettingsHeading(stringResource(Res.string.gw_ra_algorithm))
    GuideSettingsChoice(GuideAlgorithm.entries, algorithm, { names.getValue(it) }, { actions.setAlgorithm(it.name) })
    GuideNumberSetting(stringResource(Res.string.gw_ra_aggression), (guide.raAggressiveness * 100).toFloat(), aggressionSpec, "%", "ra",
        { actions.setRaAggressiveness(it / 100.0) }, enabled = algorithm !in listOf(GuideAlgorithm.LOW_PASS, GuideAlgorithm.IDENTITY, GuideAlgorithm.Z_FILTER))
    GuideNumberSetting(stringResource(Res.string.gw_ra_min_move), guide.minMovePx.toFloat(), minMoveSpec, "px", "min-move", { actions.setMinMovePx(it.toDouble()) }, enabled = algorithm != GuideAlgorithm.IDENTITY)
    guide.details.filterParameters?.let { parameters ->
        GuideFilterTuning(algorithm, parameters, "ra") { actions.setFilterParameters(false, it) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    GuideSettingsHeading(stringResource(Res.string.gw_dec_algorithm))
    GuideSettingsChoice(GuideAlgorithm.entries.filter { it != GuideAlgorithm.PREDICTIVE_RA }, decAlgorithm, { names.getValue(it) }, { actions.setDecAlgorithm(it.name) })
    GuideNumberSetting(stringResource(Res.string.gw_dec_aggression), (guide.decAggressiveness * 100).toFloat(), aggressionSpec, "%", "dec",
        { actions.setDecAggressiveness(it / 100.0) }, enabled = decAlgorithm !in listOf(GuideAlgorithm.LOW_PASS, GuideAlgorithm.IDENTITY, GuideAlgorithm.Z_FILTER))
    GuideNumberSetting(stringResource(Res.string.gw_dec_min_move), guide.decMinMovePx.toFloat(), minMoveSpec, "px", "dec-min-move", { actions.setDecMinMovePx(it.toDouble()) }, enabled = decAlgorithm != GuideAlgorithm.IDENTITY)
    guide.details.decFilterParameters?.let { parameters ->
        GuideFilterTuning(decAlgorithm, parameters, "dec") { actions.setFilterParameters(true, it) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    GuideToggle(stringResource(Res.string.gw_multistar), guide.multiStarEnabled, actions::setMultiStar)
    GuideToggle(stringResource(Res.string.gw_reverse_ra), guide.reverseRa, actions::setReverseRa)
    GuideToggle(stringResource(Res.string.gw_reverse_dec), guide.reverseDec, actions::setReverseDec)
}

@Composable
private fun GuideFilterTuning(algorithm: GuideAlgorithm, parameters: GuideFilterParameters, axis: String,
    apply: (GuideFilterParameters) -> Unit) {
    if (algorithm == GuideAlgorithm.HYSTERESIS)
        GuideNumberSetting(stringResource(Res.string.gw_hysteresis), (parameters.hysteresis * 100).toFloat(),
            GuideNumberSpec("0", "99", "1"), "%", "$axis-hysteresis", { apply(parameters.copy(hysteresis = it / 100.0)) })
    if (algorithm == GuideAlgorithm.LOW_PASS)
        GuideNumberSetting(stringResource(Res.string.gw_slope_weight), parameters.slopeWeight.toFloat(),
            GuideNumberSpec("0", "20", "0.1", 2), "", "$axis-slope", { apply(parameters.copy(slopeWeight = it.toDouble())) })
    if (algorithm == GuideAlgorithm.RESIST_SWITCH)
        GuideToggle(stringResource(Res.string.gw_fast_switch), parameters.fastSwitch) { apply(parameters.copy(fastSwitch = it)) }
    if (algorithm == GuideAlgorithm.Z_FILTER)
        GuideNumberSetting(stringResource(Res.string.gw_exposure_factor), parameters.exposureFactor.toFloat(),
            GuideNumberSpec("1", "20", "0.1", 2), "", "$axis-exposure-factor", { apply(parameters.copy(exposureFactor = it.toDouble())) })
    if (algorithm == GuideAlgorithm.PREDICTIVE_RA) {
        GuideNumberSetting(stringResource(Res.string.gw_prediction_weight), (parameters.predictionGain * 100).toFloat(),
            GuideNumberSpec("0", "100", "1"), "%", "prediction", { apply(parameters.copy(predictionGain = it / 100.0)) })
        GuideNumberSetting(stringResource(Res.string.gw_worm_period), parameters.periodSeconds.toFloat(),
            GuideNumberSpec("10", "2000", "1", 2), "s", "period", { apply(parameters.copy(periodSeconds = it.toDouble())) })
        GuideToggle(stringResource(Res.string.gw_estimate_period), parameters.estimatePeriod) { apply(parameters.copy(estimatePeriod = it)) }
    }
}

@Composable
private fun GuideOpticsSettings(guide: ObservatoryGuideUi, actions: ObservatoryGuideActions) {
    val calibrating = guide.calibrating
    val running = guide.running || guide.autoStarting
    GuideNumberSetting(stringResource(Res.string.gw_focal_label), guide.details.focalLengthMm, focalSpec, "mm", "focal",
        actions::setFocalLength, !calibrating && !running)
    GuideSettingsHelp(stringResource(Res.string.gw_focal_optional))
    GuideSettingsHelp(stringResource(Res.string.gw_scale_help))
    guide.details.pixelSizeUm?.let { Text(stringResource(Res.string.gw_pixel_um, formatDecimal(it.toDouble(), 2)), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun GuideNumberSetting(label: String, value: Float, spec: GuideNumberSpec, unit: String, id: String,
    onApply: (Float) -> Unit, enabled: Boolean = true) {
    var text by rememberSaveable(value) { mutableStateOf(spec.format(value)) }
    val parsed = spec.parse(text)
    val dirty = text != spec.format(value) || parsed?.toFloat() != value
    val invalid = dirty && parsed == null
    val focus = LocalFocusManager.current
    fun apply() {
        if (!enabled) return
        parsed?.let { text = spec.format(it); onApply(it.toFloat()); focus.clearFocus() }
    }
    fun adjust(direction: Int) {
        val next = spec.adjusted(text, value, direction)
        text = spec.format(next)
        onApply(next.toFloat())
        focus.clearFocus()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        GuideSettingsHeading(label)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalIconButton(onClick = { adjust(-1) }, enabled = enabled && (parsed?.toFloat() ?: value) > spec.minimumText.toFloat(),
                modifier = Modifier.size(48.dp).testTag("guide-$id-decrease")) {
                Icon(Icons.Default.Remove, stringResource(Res.string.gw_decrease_value, label))
            }
            OutlinedTextField(text, { text = it }, enabled = enabled, singleLine = true, isError = invalid,
                suffix = if (unit.isEmpty()) null else ({ Text(unit) }),
                keyboardOptions = KeyboardOptions(keyboardType = if (spec.decimalPlaces == 0) KeyboardType.Number else KeyboardType.Decimal,
                    imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                modifier = Modifier.weight(1f).testTag("guide-$id-input").semantics { contentDescription = label })
            FilledTonalIconButton(onClick = { adjust(1) }, enabled = enabled && (parsed?.toFloat() ?: value) < spec.maximumText.toFloat(),
                modifier = Modifier.size(48.dp).testTag("guide-$id-increase")) {
                Icon(Icons.Default.Add, stringResource(Res.string.gw_increase_value, label))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (invalid && spec.decimalPlaces == 0) stringResource(Res.string.gw_integer_invalid, spec.minimumText, spec.maximumText)
                else if (invalid) stringResource(Res.string.gw_decimal_invalid, spec.minimumText, spec.maximumText, spec.decimalPlaces)
                else stringResource(Res.string.gw_number_range, spec.minimumText, spec.maximumText, spec.stepText),
                style = MaterialTheme.typography.bodySmall,
                color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { apply() }, enabled = enabled && parsed != null && dirty,
                modifier = Modifier.testTag("guide-$id-apply")) { Text(stringResource(Res.string.gw_apply_value)) }
        }
    }
}

@Composable
private fun GuideSettingsHeading(text: String) { Text(text, style = MaterialTheme.typography.titleSmall) }

@Composable
private fun GuideSettingsHelp(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GuideToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change)
    }
}

@Composable
private fun <T> GuideSettingsChoice(values: List<T>, selected: T, label: (T) -> String, change: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled && values.isNotEmpty(), shape = MaterialTheme.shapes.small) { Text(label(selected)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEach { value -> DropdownMenuItem(text = { Text(label(value)) }, onClick = { open = false; change(value) }) }
        }
    }
}
