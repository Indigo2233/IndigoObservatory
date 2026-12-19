package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.ObservatoryTextField
import com.indigo.mobileobservatory.ui.components.ObservatoryToggleRow
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatorySequenceScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    editorSlot: (@Composable () -> Unit)? = null
) {
    val sequence = state.sequence
    val canControl = state.canControl && state.capabilities.sequence
    var title by remember(sequence.title) { mutableStateOf(sequence.title) }
    var raText by remember(sequence.raHours) {
        mutableStateOf(if (sequence.raHours != 0.0) formatDecimal(sequence.raHours, 5) else "")
    }
    var decText by remember(sequence.decDegrees) {
        mutableStateOf(if (sequence.decDegrees != 0.0) formatDecimal(sequence.decDegrees, 4) else "")
    }
    var exposureText by remember(sequence.exposureSeconds) {
        mutableStateOf(
            if (sequence.exposureSeconds > 0.0) formatDecimal(sequence.exposureSeconds, 3) else ""
        )
    }
    var gainText by remember(sequence.gain) {
        mutableStateOf(if (sequence.gain != 0) sequence.gain.toString() else "")
    }
    var countText by remember(sequence.count) {
        mutableStateOf(if (sequence.count > 0) sequence.count.toString() else "")
    }
    var slewBefore by remember(sequence.slewBefore) { mutableStateOf(sequence.slewBefore) }
    var centerBefore by remember(sequence.centerBefore) { mutableStateOf(sequence.centerBefore) }
    var guideBefore by remember(sequence.guideBefore) { mutableStateOf(sequence.guideBefore) }
    var autofocusBefore by remember(sequence.autofocusBefore) { mutableStateOf(sequence.autofocusBefore) }

    val ra = raText.toDoubleOrNull()?.takeIf { it in 0.0..24.0 }
    val dec = decText.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val exposure = exposureText.toDoubleOrNull()?.takeIf { it in 0.001..86_400.0 }
    val gain = gainText.toIntOrNull()?.takeIf { it in -1..10_000 }
    val count = countText.toIntOrNull()?.takeIf { it in 1..10_000 }
    val configValid = canControl && title.isNotBlank() && ra != null && dec != null &&
        exposure != null && gain != null && count != null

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
        ObservatoryCard(
            title = sequence.title.ifBlank { stringResource(Res.string.observatory_tool_sequence) },
            subtitle = sequence.phase
        ) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_sequence_status))
            Text(
                text = sequence.phase + (sequence.message?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    sequence.running -> MaterialTheme.colorScheme.primary
                    sequence.paused -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            ObservatorySectionHeader(stringResource(Res.string.observatory_sequence_progress))
            Text(
                text = sequence.progressText,
                style = MaterialTheme.typography.titleMedium
            )
            ObservatoryProgressBar(sequence.progress, Modifier.fillMaxWidth())
            if (sequence.exposureSeconds > 0.0) {
                Text(
                    text = "${formatDecimal(sequence.exposureSeconds, 2)} s · ${sequence.gain} · ${sequence.count}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_start),
                    onClick = actions.tasks::startSequence,
                    enabled = canControl && sequence.idle && !sequence.locked,
                    tone = ObservatoryButtonTone.GOOD,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_pause),
                    onClick = actions.tasks::pauseSequence,
                    enabled = canControl && sequence.running,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_resume),
                    onClick = actions.tasks::resumeSequence,
                    enabled = canControl && sequence.paused,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_stop),
                    onClick = actions.tasks::stopSequence,
                    enabled = canControl && sequence.active,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_sequence_skip),
                    onClick = actions.tasks::skipSequence,
                    enabled = canControl && sequence.active,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_sequence_skip_end),
                    onClick = actions.tasks::skipSequenceToEnd,
                    enabled = canControl && sequence.active,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_sequence_config)) {
            ObservatoryTextField(
                label = stringResource(Res.string.observatory_sequence_name),
                value = title,
                onValueChange = { title = it.take(80) },
                enabled = canControl,
                modifier = Modifier.fillMaxWidth().testTag("sequence-title")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_sequence_ra),
                    value = raText,
                    onValueChange = { raText = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_sequence_dec),
                    value = decText,
                    onValueChange = { decText = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_sequence_exposure),
                    value = exposureText,
                    onValueChange = { exposureText = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_sequence_gain),
                    value = gainText,
                    onValueChange = { gainText = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_sequence_count),
                    value = countText,
                    onValueChange = { countText = it },
                    enabled = canControl,
                    modifier = Modifier.weight(1f)
                )
            }
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_sequence_slew_before),
                checked = slewBefore,
                onCheckedChange = { slewBefore = it },
                enabled = canControl
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_sequence_center_before),
                checked = centerBefore,
                onCheckedChange = { centerBefore = it },
                enabled = canControl
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_sequence_guide_before),
                checked = guideBefore,
                onCheckedChange = { guideBefore = it },
                enabled = canControl
            )
            ObservatoryToggleRow(
                label = stringResource(Res.string.observatory_sequence_autofocus_before),
                checked = autofocusBefore,
                onCheckedChange = { autofocusBefore = it },
                enabled = canControl
            )
            ObservatoryActionButton(
                text = stringResource(Res.string.observatory_sequence_save_config),
                onClick = {
                    if (configValid) {
                        actions.tasks.configureSequence(
                            title = title.trim(),
                            raHours = requireNotNull(ra),
                            decDegrees = requireNotNull(dec),
                            exposureSeconds = requireNotNull(exposure),
                            gain = requireNotNull(gain),
                            count = requireNotNull(count),
                            slewBefore = slewBefore,
                            centerBefore = centerBefore,
                            guideBefore = guideBefore,
                            autofocusBefore = autofocusBefore
                        )
                    }
                },
                enabled = configValid,
                tone = ObservatoryButtonTone.PRIMARY,
                modifier = Modifier.fillMaxWidth().testTag("sequence-save")
            )
        }

        val hasTemplates = sequence.templates.isNotEmpty() ||
            sequence.setTemplates.isNotEmpty() ||
            sequence.savedTargets.isNotEmpty()
        if (hasTemplates) {
            ObservatoryCard(title = stringResource(Res.string.observatory_sequence_templates)) {
                TemplateRow(
                    label = stringResource(Res.string.observatory_sequence_template_sequence),
                    names = sequence.templates,
                    enabled = canControl,
                    onLoad = { actions.tasks.loadSequenceTemplate("sequence", it) }
                )
                TemplateRow(
                    label = stringResource(Res.string.observatory_sequence_template_set),
                    names = sequence.setTemplates,
                    enabled = canControl,
                    onLoad = { actions.tasks.loadSequenceTemplate("set", it) }
                )
                TemplateRow(
                    label = stringResource(Res.string.observatory_sequence_template_target),
                    names = sequence.savedTargets,
                    enabled = canControl,
                    onLoad = { actions.tasks.loadSequenceTemplate("target", it) }
                )
            }
        }
        if (editorSlot != null) {
            ObservatoryCard(title = stringResource(Res.string.observatory_sequence_editor)) {
                editorSlot()
            }
        }
    }
}

@Composable
private fun TemplateRow(
    label: String,
    names: List<String>,
    enabled: Boolean,
    onLoad: (String) -> Unit
) {
    if (names.isEmpty()) return
    ObservatorySectionHeader(label)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        names.forEach { name ->
            ObservatoryActionButton(
                text = name,
                onClick = { onLoad(name) },
                enabled = enabled
            )
        }
    }
}

