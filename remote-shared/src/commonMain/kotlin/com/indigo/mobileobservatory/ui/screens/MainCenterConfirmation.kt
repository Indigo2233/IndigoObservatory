package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource

data class MainCenterSettings(
    val exposureUs: Float,
    val searchRadius: Float,
    val gain: Float?,
    val focal: Float?,
    val blindFallback: Boolean
) {
    val valid: Boolean get() = exposureUs in exposureRange && searchRadius in radiusRange &&
        (gain == null || gain in gainRange) && focal != null && focal in focalRange
}

private val exposureRange = 1f..86_400_000_000f
private val radiusRange = .1f..180f
private val gainRange = -10_000f..10_000f
private val focalRange = Float.MIN_VALUE..1_000_000f

/** Original single-exposure controls. Only the main camera reads or commits these preferences. */
@Composable
fun MainCenterConfirmation(
    targetName: String,
    coordinates: String,
    toleranceArcmin: Double,
    initial: MainCenterSettings,
    sync: Boolean,
    enabled: Boolean,
    onConfirm: (MainCenterSettings) -> Unit,
    onDismiss: () -> Unit,
    hostDefaultsOnly: Boolean = false
) {
    if (hostDefaultsOnly) {
        PointAndCenterDialog(targetName, coordinates, enabled, onDismiss, onConfirm = {
            if (enabled) onConfirm(initial)
        }) {
            Text(stringResource(Res.string.aux_center_main_slew, StarMapPrecisionTolerance.format(toleranceArcmin)))
            if (sync) Text(stringResource(Res.string.aux_center_main_sync))
            Text(stringResource(Res.string.center_host_defaults))
        }
        return
    }
    var exposure by rememberSaveable { mutableStateOf((initial.exposureUs / 1_000_000f).toString()) }
    var radius by rememberSaveable { mutableStateOf(initial.searchRadius.toString()) }
    var gain by rememberSaveable { mutableStateOf(initial.gain?.toString().orEmpty()) }
    var focal by rememberSaveable { mutableStateOf(initial.focal?.toString().orEmpty()) }
    var blind by rememberSaveable { mutableStateOf(initial.blindFallback) }
    val exposureUs = exposure.replace(',', '.').toFloatOrNull()?.times(1_000_000f)?.takeIf { it in exposureRange }
    val searchRadius = radius.replace(',', '.').toFloatOrNull()?.takeIf { it in radiusRange }
    val gainValue = gain.replace(',', '.').toFloatOrNull()?.takeIf { it in gainRange }
    val focalValue = focal.replace(',', '.').toFloatOrNull()?.takeIf { it in focalRange }
    val valid = exposureUs != null && searchRadius != null && (gain.isBlank() || gainValue != null) && focalValue != null
    PointAndCenterDialog(targetName, coordinates, valid && enabled, onDismiss, onConfirm = {
        if (valid && enabled) onConfirm(MainCenterSettings(requireNotNull(exposureUs), requireNotNull(searchRadius),
            gainValue, requireNotNull(focalValue), blind))
    }) {
        Text(stringResource(Res.string.aux_center_main_slew, StarMapPrecisionTolerance.format(toleranceArcmin)))
        if (sync) Text(stringResource(Res.string.aux_center_main_sync))
        OutlinedTextField(value = exposure, onValueChange = { exposure = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("precision-exposure"),
            label = { Text(stringResource(Res.string.solve_exposure_seconds)) },
            isError = exposureUs == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        OutlinedTextField(value = gain, onValueChange = { gain = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("precision-gain"),
            label = { Text(stringResource(Res.string.solve_gain_optional)) },
            isError = gain.isNotBlank() && gainValue == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        OutlinedTextField(value = focal, onValueChange = { focal = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("precision-focal"),
            label = { Text(stringResource(Res.string.solve_focal_mm)) },
            isError = focalValue == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        OutlinedTextField(value = radius, onValueChange = { radius = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("precision-radius"),
            label = { Text(stringResource(Res.string.search_radius)) },
            supportingText = { Text("0.1–180°") },
            isError = searchRadius == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.solve_blind_fallback), Modifier.weight(1f))
            Switch(checked = blind, onCheckedChange = { blind = it }, modifier = Modifier.testTag("precision-blind"))
        }
        Text(stringResource(Res.string.solve_single_capture_hint))
    }
}
