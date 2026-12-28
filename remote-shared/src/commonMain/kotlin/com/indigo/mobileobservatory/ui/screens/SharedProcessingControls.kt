@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min

@Composable
fun SharedProcessingControls(
    p: StackProcessingParameters, busy: Boolean,
    onPreset: (ProcessingPreset) -> Unit, onAutoStretch: () -> Unit,
    update: (StackProcessingParameters) -> Unit, onReset: () -> Unit, onBackground: () -> Unit,
    commitOnRelease: Boolean = false
) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(Res.string.stack_compare), style = MaterialTheme.typography.titleMedium)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ProcessingPreset.values().forEach { preset -> FilterChip(selected = p.preset == preset,
            onClick = { onPreset(preset) }, label = { Text(stringResource(when (preset) {
                ProcessingPreset.RAW -> Res.string.stack_raw; ProcessingPreset.NATURAL -> Res.string.stack_natural; ProcessingPreset.INTENSE -> Res.string.stack_intense
            })) }, shape = MaterialTheme.shapes.small) }
    }
    ObservatorySecondaryButton(onClick = onAutoStretch, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.stack_auto_stretch))
    }
    Text(stringResource(Res.string.stack_auto_stretch_hint), style = MaterialTheme.typography.bodySmall)
    if (p.preset != ProcessingPreset.RAW && p.stretchEnabled)
        StackSlider(commitOnRelease, Res.string.stack_brightness, p.brightness, .05..8.0) { update(p.copy(brightness = it)) }
    if (p.preset != ProcessingPreset.RAW && p.whiteBalanceEnabled)
        SwitchLine(Res.string.stack_auto_wb, p.autoWhiteBalance) { update(p.copy(autoWhiteBalance = it)) }
    if (p.preset != ProcessingPreset.RAW) ObservatorySecondaryButton(onClick = onBackground, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.stack_bg_entry, backgroundModeLabel(p.background)))
    }
    Text(stringResource(Res.string.stack_processing_reset_note), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { advanced = !advanced }) { Text(stringResource(if (advanced) Res.string.stack_hide_advanced else Res.string.stack_show_advanced)) }
    if (advanced && p.preset != ProcessingPreset.RAW) {
        SwitchLine(Res.string.stack_stretch_enabled, p.stretchEnabled) { update(p.copy(stretchEnabled = it)) }
        if (p.stretchEnabled) {
        StackSlider(commitOnRelease, Res.string.stack_black, p.blackPoint, 0.0..min(.99, p.whitePoint - .001)) { update(p.copy(blackPoint = it)) }
        StackSlider(commitOnRelease, Res.string.stack_white, p.whitePoint, max(.001, p.blackPoint + .001)..1.0) { update(p.copy(whitePoint = it)) }
        StackSlider(commitOnRelease, Res.string.stack_midtone, p.midtone, .01.. .99) { update(p.copy(midtone = it)) }
        StackSlider(commitOnRelease, Res.string.stack_curve, p.curve, 0.0..200.0) { update(p.copy(curve = it)) }
        StackSlider(commitOnRelease, Res.string.stack_highlights, p.highlightCompression, 0.0..1.0) { update(p.copy(highlightCompression = it)) }
        }
        SwitchLine(Res.string.stack_contrast, p.localContrast > 0) { update(p.copy(localContrast = if (it) .15 else 0.0)) }
        if (p.localContrast > 0) StackSlider(commitOnRelease, Res.string.stack_contrast, p.localContrast, 0.0..1.0) { update(p.copy(localContrast = it)) }
        SwitchLine(Res.string.stack_sharpen, p.sharpening > 0) { update(p.copy(sharpening = if (it) .5 else 0.0)) }
        if (p.sharpening > 0) StackSlider(commitOnRelease, Res.string.stack_sharpen, p.sharpening, 0.0..2.0) { update(p.copy(sharpening = it)) }
        SwitchLine(Res.string.stack_wb_enabled, p.whiteBalanceEnabled) { update(p.copy(whiteBalanceEnabled = it)) }
        if (p.whiteBalanceEnabled) {
        StackSlider(commitOnRelease, Res.string.stack_red, p.redBalance, .25..4.0) { update(p.copy(redBalance = it)) }
        StackSlider(commitOnRelease, Res.string.stack_blue, p.blueBalance, .25..4.0) { update(p.copy(blueBalance = it)) }
        }
        SwitchLine(Res.string.stack_saturation_enabled, p.saturationEnabled) { update(p.copy(saturationEnabled = it)) }
        if (p.saturationEnabled) StackSlider(commitOnRelease, Res.string.stack_saturation, p.saturation, 0.0..2.0) { update(p.copy(saturation = it)) }
    }
    ObservatorySecondaryButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.stack_reset_recipe)) }
}

@Composable
internal fun StackSlider(commitOnRelease: Boolean, label: StringResource, value: Double, range: ClosedFloatingPointRange<Double>, change: (Double) -> Unit) {
    var dragging by remember { mutableStateOf<Double?>(null) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
            Text(formatDecimal(dragging ?: value, 3), style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = (dragging ?: value).toFloat().coerceIn(range.start.toFloat(), range.endInclusive.toFloat()),
            onValueChange = {
                val next = it.toDouble().coerceIn(range)
                if (commitOnRelease) dragging = next else change(next)
            }, onValueChangeFinished = {
                dragging?.let(change)
                dragging = null
            }, valueRange = range.start.toFloat()..range.endInclusive.toFloat())
    }
}

@Composable
private fun SwitchLine(label: StringResource, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f)); Switch(checked, change, enabled = enabled)
    }
}

@Composable
fun stackMessage(code: String): String {
    val resource = when (code.substringBefore(':')) {
        "stack_export_busy" -> Res.string.stack_export_busy
        "REFERENCE_WARMUP" -> Res.string.stack_planetary_reference_warmup
        "REFERENCE_RESTART_REQUIRED" -> Res.string.stack_planetary_reference_reset
        "QUALITY_THRESHOLD" -> Res.string.stack_planetary_quality_threshold
        "stack_target_changed" -> Res.string.stack_target_changed
        "deep_sky_no_accepted_frames" -> Res.string.stack_deep_sky_no_frames
        "deep_sky_frame_count" -> Res.string.stack_deep_sky_frame_limit
        "stack_selecting_reference" -> Res.string.stack_selecting_reference
        "source_geometry_changed" -> Res.string.stack_reason_source
        "stack_fits_invalid" -> Res.string.stack_fits_invalid
        "stack_fits_empty" -> Res.string.stack_fits_empty
        "stack_fits_layout" -> Res.string.stack_fits_layout
        "stack_fits_float_scale" -> Res.string.stack_fits_float_scale
        "stack_fits_display_only" -> Res.string.stack_fits_display_only
        "stack_fits_only_import" -> Res.string.stack_fits_only_import
        "calibration_fits_raw" -> Res.string.stack_cal_fits_raw
        "calibration_fits_light" -> Res.string.stack_cal_fits_light
        "calibration_fits_single_master" -> Res.string.stack_cal_fits_single_master
        "calibration_invalid_source" -> Res.string.stack_cal_fits_signal
        "source_unreadable" -> Res.string.stack_cal_unreadable
        "calibration_fits_type" -> return stringResource(Res.string.stack_cal_fits_wrong_type,
            calibrationShortLabel(CalibrationType.entries.firstOrNull { it.name == code.substringAfter(':') }
                ?: return stringResource(Res.string.stack_cal_mismatch)))
        "calibration_geometry_mismatch" -> Res.string.stack_cal_fits_geometry
        "calibration_settings_mismatch" -> if ("exposureUs" in code) Res.string.stack_cal_dark_exposure else Res.string.stack_cal_mismatch
        "calibration_busy" -> Res.string.stack_cal_working
        "calibration_cancelled" -> Res.string.stack_phase_cancelled
        "calibration_reset_required" -> Res.string.stack_cal_locked
        "calibration_type_mismatch" -> Res.string.stack_cal_mismatch
        "calibration_clipped_flat", "calibration_invalid_flat_response" -> Res.string.stack_cal_invalid_flat
        "calibration_ser_required", "calibration_source_format" -> Res.string.stack_cal_ser_required
        "calibration_capture_changed" -> Res.string.stack_cal_changed
        "calibration_changed_analyze_again", "demosaic_changed_analyze_again" -> Res.string.stack_reason_analyze
        "demosaic_busy" -> Res.string.stack_debayer_busy
        "demosaic_changed" -> Res.string.stack_debayer_changed
        "cfa_rgb_not_raw" -> Res.string.stack_cfa_rgb_not_raw
        "cfa_unknown_header" -> Res.string.stack_cfa_unknown
        "calibration_selection_unavailable", "calibration_master_missing", "calibration_read_failed",
        "calibration_corrupt_master", "calibration_truncated_master", "calibration_invalid_master" -> Res.string.stack_cal_unavailable
        "calibration_master_created" -> Res.string.stack_cal_created
        "calibration_master_in_use" -> Res.string.stack_cal_in_use
        "memory_budget", "input_budget", "MEMORY_BUDGET" -> Res.string.stack_reason_memory
        "FRAME_LIMIT" -> Res.string.stack_frame_limit
        "offline_memory_budget" -> Res.string.stack_offline_memory
        "processing_size", "PIXEL_BUDGET" -> Res.string.stack_reason_processing_size
        "calibration_dimensions" -> Res.string.stack_reason_invalid_dimensions
        "settings_changed", "GEOMETRY" -> Res.string.stack_reason_settings
        "camera_disconnected" -> Res.string.stack_reason_disconnect
        "TOO_FEW_STARS" -> Res.string.stack_reason_stars
        "TRAILING" -> Res.string.stack_reason_trailing; "CLOUD" -> Res.string.stack_reason_cloud
        "REGISTRATION", "GLOBAL_MATCH" -> Res.string.stack_reason_registration
        "background_paused" -> Res.string.stack_reason_background; "background_cancelled" -> Res.string.stack_reason_background_cancel
        "workspace_left" -> Res.string.stack_reason_workspace_left
        "connect_camera" -> Res.string.stack_reason_camera; "disable_auto_exposure" -> Res.string.stack_reason_ae
        "preview_only_camera" -> Res.string.stack_reason_preview; "software_exposure_unknown" -> Res.string.stack_reason_software
        "unknown_science_layout" -> Res.string.stack_reason_layout
        "bayer_hardware_bin" -> Res.string.stack_reason_binning; "settings_busy", "filter_moving" -> Res.string.stack_reason_busy
        "wait_frame" -> Res.string.stack_reason_wait; "reset_live_first" -> Res.string.stack_reason_reset_live
        "high_bit_science_required" -> Res.string.stack_reason_high_bit_science
        "capture_paused" -> Res.string.stack_capture_paused
        "recording_active" -> Res.string.stack_recording_excluded
        "auto_stretch_unavailable" -> Res.string.stack_auto_stretch_unavailable
        "finish_offline_first" -> Res.string.stack_reason_reset_offline; "storage_full", "storage_unavailable" -> Res.string.stack_reason_storage
        "source_changed" -> Res.string.stack_reason_source; "choose_source" -> Res.string.stack_reason_choose
        "analyze_first" -> Res.string.stack_reason_analyze; "invalid_roi" -> Res.string.stack_reason_roi
        "invalid_selection" -> Res.string.stack_reason_selection; "no_result" -> Res.string.stack_reason_no_result
        "export_success" -> Res.string.stack_reason_export; "cancelled" -> Res.string.stack_phase_cancelled
        "LOW_SIGNAL" -> Res.string.stack_quality_bad; "SATURATION" -> Res.string.stack_quality_saturated
        "OUT_OF_FRAME" -> Res.string.stack_quality_out; "NOISE" -> Res.string.stack_quality_noise
        "LOCAL_MATCH" -> Res.string.stack_quality_local; "FOLDED_WARP" -> Res.string.stack_quality_fold
        "EDGE_MISMATCH" -> Res.string.stack_quality_edge
        "INSUFFICIENT_UNMASKED_BACKGROUND" -> Res.string.stack_bg_insufficient
        "INVALID_BACKGROUND_POINTS", "DUPLICATE_BACKGROUND_POINTS" -> Res.string.stack_dbe_invalid
        "INSUFFICIENT_BACKGROUND_POINTS" -> Res.string.stack_dbe_need_points
        "EXTENDED_SIGNAL_OR_POOR_BACKGROUND_COVERAGE", "UNBALANCED_BACKGROUND_COVERAGE" -> Res.string.stack_bg_extended
        "SINGULAR_BACKGROUND_MODEL", "IRREGULAR_BACKGROUND_MODEL", "UNSAFE_MODEL_EXTRAPOLATION" -> Res.string.stack_bg_unreliable
        "CORRECTION_WOULD_CRUSH_SHADOWS" -> Res.string.stack_bg_shadows
        else -> null
    }
    return if (resource != null) stringResource(resource) else stringResource(Res.string.stack_reject_detail, code)
}
