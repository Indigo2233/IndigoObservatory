package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.round

internal fun exposureSecondsLabel(us: Float): String {
    val digits = us.toLong().toString().padStart(7, '0')
    return (digits.dropLast(6) + "." + digits.takeLast(6)).trimEnd('0').trimEnd('.')
}

fun parseExposureInputUs(seconds: String, minimumUs: Float, maximumUs: Float): Float? {
    val value = seconds.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (!value.isFinite() || value <= 0 || !minimumUs.isFinite() || !maximumUs.isFinite()) return null
    val us = round(value * 1_000_000).toFloat()
    return us.takeIf { it.isFinite() && it > 0 && it in minimumUs..maximumUs }
}

/** The image and current failure stay visible while the controls scroll. */
@Composable
fun PolarWorkflowLayout(
    modifier: Modifier,
    failureVisible: Boolean,
    resultVisible: Boolean = false,
    settingsVisible: Boolean = false,
    preview: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 560.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                preview(Modifier.weight(1f).fillMaxHeight())
                controls(Modifier.widthIn(max = 360.dp).weight(.85f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                val fraction = when {
                    settingsVisible -> if (failureVisible) .38f else .25f
                    failureVisible || resultVisible -> .62f
                    else -> .46f
                }
                preview(Modifier.fillMaxWidth().weight(fraction))
                controls(Modifier.fillMaxWidth().weight(1f - fraction))
            }
        }
    }
}

@Composable
fun PolarExposureControls(
    seconds: String,
    onSecondsChange: (String) -> Unit,
    minimumUs: Float,
    maximumUs: Float,
    connected: Boolean,
    busy: Boolean,
    captureEnabled: Boolean = true,
    onCapture: () -> Unit
) {
    val focus = LocalFocusManager.current
    var presets by remember { mutableStateOf(false) }
    val valid = parseExposureInputUs(seconds, minimumUs, maximumUs) != null
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = seconds, onValueChange = onSecondsChange,
            label = { Text(stringResource(Res.string.polar_exposure_seconds)) },
            modifier = Modifier.weight(1f).testTag("polar-exposure-seconds"),
            enabled = !busy, singleLine = true, isError = !valid,
            textStyle = MaterialTheme.typography.bodyMedium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            trailingIcon = {
                Box {
                    IconButton(onClick = { presets = true }, enabled = !busy) {
                        Icon(Icons.Default.ArrowDropDown, stringResource(Res.string.polar_exposure_presets))
                    }
                    DropdownMenu(expanded = presets, onDismissRequest = { presets = false }) {
                        listOf("0.5", "1", "2", "3", "5", "10", "15", "30").filter {
                            parseExposureInputUs(it, minimumUs, maximumUs) != null
                        }.forEach { value ->
                            DropdownMenuItem(text = { Text(stringResource(Res.string.polar_exposure_value, value)) },
                                onClick = { onSecondsChange(value); focus.clearFocus(); presets = false })
                        }
                    }
                }
            }
        )
        ObservatorySecondaryButton(onClick = { focus.clearFocus(); onCapture() }, enabled = connected && captureEnabled && !busy && valid, modifier = Modifier.heightIn(min = 48.dp).testTag("polar-test-capture")) {
            Text(stringResource(Res.string.polar_test_capture))
        }
    }
    if (!valid) Text(stringResource(Res.string.polar_exposure_out_of_range,
        exposureSecondsLabel(minimumUs), exposureSecondsLabel(maximumUs)), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    if (!connected) Text(stringResource(Res.string.polar_capture_no_camera), style = MaterialTheme.typography.bodySmall)
}

@Composable
fun PolarMeasurementFrame(index: Int, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.testTag("polar-point-$index"), shape = MaterialTheme.shapes.medium, tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (index == 3) stringResource(Res.string.polar_correction_sample) else stringResource(Res.string.point_number, index + 1),
                style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
fun PolarResultRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(80.dp))
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PolarRefreshSelector(automatic: Boolean, onMode: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = automatic, onClick = { onMode(true) },
            label = { Text(stringResource(Res.string.polar_refresh_auto)) },
            modifier = Modifier.testTag("polar-refresh-auto"), shape = MaterialTheme.shapes.small)
        FilterChip(selected = !automatic, onClick = { onMode(false) },
            label = { Text(stringResource(Res.string.polar_refresh_manual)) },
            modifier = Modifier.testTag("polar-refresh-manual"), shape = MaterialTheme.shapes.small)
    }
}

@Composable
fun PolarParameterSwitch(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(modifier.heightIn(min = 48.dp).toggleable(value = checked, enabled = enabled,
        role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
