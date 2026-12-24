package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.indigo.mobileobservatory.sequence.SequenceRuntime
import com.indigo.mobileobservatory.sequence.SequenceSkyTarget
import com.indigo.mobileobservatory.sequence.catalog.SequenceHardwareSnapshot

@Composable
fun SequenceAdvancedEditor(
    runtime: SequenceRuntime,
    enabled: Boolean,
    hardware: SequenceHardwareSnapshot = SequenceHardwareSnapshot(),
    latitudeDeg: Double? = null,
    longitudeDeg: Double? = null,
    chartColor: Color = MaterialTheme.colorScheme.primary,
    skyTarget: SequenceSkyTarget? = null,
    pointingRaHours: Double? = null,
    pointingDecDeg: Double? = null,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") fileAction: (() -> Unit) -> Unit = { it() }
) {
    val binding = rememberRuntimeAdvancedBinding(
        runtime = runtime,
        enabled = enabled,
        hardware = hardware,
        latitudeDeg = latitudeDeg,
        longitudeDeg = longitudeDeg
    )
    val ui = binding.ui ?: return
    val guard = remember(ui.generation, ui.locked, hardware) { runtimeAdvancedGuard(ui, hardware) }
    SequenceAdvancedEditorHost(
        ui = ui,
        actions = binding.actions,
        enabled = enabled,
        canToggleLock = enabled,
        actionGuard = guard,
        hardware = hardware,
        skyTarget = skyTarget,
        pointingRaHours = pointingRaHours,
        pointingDecDeg = pointingDecDeg,
        chartColor = chartColor,
        modifier = modifier.fillMaxSize()
    )
}
