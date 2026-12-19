package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_exposure_label
import org.jetbrains.compose.resources.stringResource
import com.indigo.mobileobservatory.camera.ObservatoryExposureFormat
import com.indigo.mobileobservatory.camera.ObservatoryExposurePresets
import kotlin.math.exp
import kotlin.math.ln

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExposureSlider(
    exposureUs: Float,
    minUs: Float = 100f,
    maxUs: Float = 1_000_000f,
    longExposure: Boolean = false,
    enabled: Boolean = true,
    onExposureChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeMin = minUs.coerceAtLeast(1f)
    val safeMax = maxUs.coerceAtLeast(safeMin + 1f)
    val logMin = ln(safeMin)
    val logMax = ln(safeMax)
    val logCurrent = ln(exposureUs.coerceIn(safeMin, safeMax))
    val currentPosition = ((logCurrent - logMin) / (logMax - logMin)).coerceIn(0f, 1f)
    // The camera may reject a write or return a different value. Only an active edit
    // can override its readback, including while a previous write is completing.
    var textDraft by remember(enabled, safeMin, safeMax) { mutableStateOf<String?>(null) }
    var dragPosition by remember(enabled, safeMin, safeMax) { mutableStateOf<Float?>(null) }

    fun exposureAt(position: Float) = when {
        position <= 0f -> safeMin
        position >= 1f -> safeMax
        else -> exp(logMin + position * (logMax - logMin))
    }

    fun commit(value: Float?) {
        textDraft = null
        dragPosition = null
        if (enabled && value != null && value != exposureUs) onExposureChange(value)
    }

    fun commitText() {
        val draft = textDraft ?: return
        // A formatted readback can have fewer decimals than the camera value.
        if (draft == ObservatoryExposureFormat.format(exposureUs)) commit(null)
        else commit(ObservatoryExposureFormat.parseUs(draft)?.coerceIn(safeMin, safeMax))
    }

    val textValue = textDraft ?: ObservatoryExposureFormat.format(dragPosition?.let(::exposureAt) ?: exposureUs)
    val presets = ObservatoryExposurePresets.presets(longExposure, safeMax).filter { it >= safeMin }
    val label = stringResource(Res.string.observatory_exposure_label)
    Column(modifier = modifier.fillMaxWidth()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.align(Alignment.CenterVertically))
            CameraNumberField(label, textValue, enabled, { dragPosition = null; textDraft = it }, ::commitText,
                Modifier.width(56.dp + 72.dp * LocalDensity.current.fontScale).testTag("exposure_input"),
                keyboardType = KeyboardType.Ascii)
        }
        Slider(
            value = dragPosition ?: currentPosition,
            onValueChange = { pos ->
                textDraft = null
                dragPosition = pos
            },
            onValueChangeFinished = {
                val inRange = exposureUs in safeMin..safeMax
                dragPosition?.let { commit(if (inRange && it == currentPosition) null else exposureAt(it)) }
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag("exposure_slider"),
            colors = cameraSliderColors()
        )
        CameraPresets(presets.map(ObservatoryExposureFormat::format), presets.indexOf(exposureUs), enabled) {
            commit(presets[it])
        }
    }
}
