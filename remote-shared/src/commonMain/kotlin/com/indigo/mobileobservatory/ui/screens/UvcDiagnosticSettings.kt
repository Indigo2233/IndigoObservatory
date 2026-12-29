package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.ui.components.SequenceDropdownField

data class UvcSettingsLabels(
    val mode: String, val automaticMode: String, val unavailable: String, val exposureMode: String, val keep: String,
    val manual: String, val auto: String, val exposureUs: String, val gain: String, val optional: String,
    val longExposure: String, val off: String, val halfSecond: String, val oneSecond: String, val trialHint: String,
    val invalid: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UvcSettings(
    labels: UvcSettingsLabels,
    modes: List<Pair<String, String>>,
    draft: UvcDiagnosticDraft,
    change: (UvcDiagnosticDraft) -> Unit
) {
    val choices = listOf("" to labels.automaticMode) + modes
    SequenceDropdownField(
        value = draft.modeId,
        valueLabel = choices.find { it.first == draft.modeId }?.second ?: labels.unavailable,
        options = choices,
        label = labels.mode,
        onSelect = { if (it != draft.modeId) change(draft.copy(modeId = it)) },
        enabled = modes.isNotEmpty() || draft.modeId.isNotEmpty()
    )
    Text(labels.exposureMode, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        UvcExposureMode.entries.forEach { ae ->
            val text = when (ae) {
                UvcExposureMode.KEEP -> labels.keep
                UvcExposureMode.MANUAL -> labels.manual
                UvcExposureMode.AUTO -> labels.auto
            }
            FilterChip(selected = draft.ae == ae, onClick = { change(draft.withExposureMode(ae)) }, label = { Text(text) })
        }
    }
    if (draft.ae == UvcExposureMode.MANUAL) {
        Text(labels.longExposure, style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UvcLongExposure.entries.forEach { trial ->
                val text = when (trial) {
                    UvcLongExposure.OFF -> labels.off
                    UvcLongExposure.HALF_SECOND -> labels.halfSecond
                    UvcLongExposure.ONE_SECOND -> labels.oneSecond
                }
                FilterChip(
                    selected = draft.trial == trial,
                    onClick = { change(draft.copy(trial = trial)) },
                    label = { Text(text) }
                )
            }
        }
        if (draft.experimental) {
            Text(labels.trialHint, style = MaterialTheme.typography.bodySmall)
        } else {
            Text(labels.optional, style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                draft.exposure, { change(draft.copy(exposure = it)) }, Modifier.fillMaxWidth(),
                label = { Text(labels.exposureUs) }, singleLine = true,
                isError = draft.exposureError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
        OutlinedTextField(
            draft.gain, { change(draft.copy(gain = it)) }, Modifier.fillMaxWidth(),
            label = { Text(labels.gain) }, singleLine = true,
            isError = draft.gainError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        if (draft.exposureError || draft.gainError) Text(labels.invalid, color = MaterialTheme.colorScheme.error)
    }
}
