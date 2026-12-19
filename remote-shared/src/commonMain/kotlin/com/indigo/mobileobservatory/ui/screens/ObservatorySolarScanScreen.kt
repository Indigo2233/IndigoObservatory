package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryChoiceRow
import com.indigo.mobileobservatory.ui.components.ObservatoryHoldButton
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import com.indigo.mobileobservatory.ui.components.ObservatoryNumberField
import com.indigo.mobileobservatory.ui.components.ObservatoryProgressBar
import com.indigo.mobileobservatory.ui.components.ObservatorySectionHeader
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatorySolarScanScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    reconstructionSlot: (@Composable () -> Unit)? = null
) {
    val solar = state.solarScan
    val canScan = state.canControl && state.capabilities.solarScan
    val manual = solar.manualTrialPreparing || solar.manualTrialRecording
    var repeatText by remember { mutableStateOf("2") }
    val repeatCount = repeatText.toIntOrNull()?.takeIf { it in 2..200 }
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
            title = stringResource(Res.string.observatory_tool_solar_scan),
            subtitle = solar.phase
        ) {
            ObservatorySectionHeader(stringResource(Res.string.observatory_solar_status))
            ObservatoryItemLine(
                stringResource(Res.string.observatory_solar_status),
                solar.phase + (solar.message?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
                valueColor = if (solar.busy) MaterialTheme.colorScheme.tertiary
                else MaterialTheme.colorScheme.onSurface
            )
            if (solar.totalLegs > 0) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_solar_progress))
                ObservatoryProgressBar(
                    solar.progress.toFloat(),
                    Modifier.fillMaxWidth(),
                    tone = ObservatoryButtonTone.WARNING
                )
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_solar_leg),
                    "${solar.currentLeg} / ${solar.totalLegs} · ${solar.completedLegs}"
                )
            }
            solar.currentDirection?.takeIf(String::isNotBlank)?.let {
                ObservatoryItemLine(stringResource(Res.string.observatory_solar_manual_move), it)
            }
            if (solar.weakFrames > 0) {
                ObservatoryItemLine(
                    stringResource(Res.string.observatory_solar_weak_frames),
                    solar.weakFrames.toString()
                )
            }
            ObservatorySectionHeader(stringResource(Res.string.observatory_solar_slit_mode))
            ObservatoryChoiceRow(
                options = listOf(
                    "AUTO" to stringResource(Res.string.observatory_solar_mode_auto),
                    "MONITOR" to stringResource(Res.string.observatory_solar_mode_monitor),
                    "OFF" to stringResource(Res.string.observatory_solar_mode_off)
                ),
                selected = solar.slitMode,
                onSelect = actions.tasks::solarSetSlitMode,
                enabled = canScan
            )
        }

        ObservatoryCard(title = stringResource(Res.string.observatory_tool_solar_scan)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_trial_west),
                    onClick = { actions.tasks.solarStartTrial("WEST") },
                    enabled = canScan,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_trial_east),
                    onClick = { actions.tasks.solarStartTrial("EAST") },
                    enabled = canScan,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_center),
                    onClick = actions.tasks::solarCenter,
                    enabled = canScan,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_prepare_manual),
                    onClick = actions.tasks::solarPrepareManualTrial,
                    enabled = canScan,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_record_manual),
                    onClick = actions.tasks::solarStartManualRecording,
                    enabled = canScan && solar.manualTrialPreparing,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_finish_manual),
                    onClick = actions.tasks::solarFinishManualTrial,
                    enabled = canScan && solar.manualTrialRecording,
                    tone = ObservatoryButtonTone.GOOD,
                    modifier = Modifier.weight(1f)
                )
            }
            if (manual) {
                ObservatorySectionHeader(stringResource(Res.string.observatory_solar_manual_move))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ObservatoryHoldButton(
                        label = stringResource(Res.string.observatory_mount_direction_west),
                        enabled = canScan && !solar.busy,
                        onStart = { actions.tasks.solarStartManualMove("WEST") },
                        onStop = actions.tasks::solarStopManualMove,
                        modifier = Modifier.testTag("solar-manual-west")
                    )
                    Text("  ", style = MaterialTheme.typography.bodySmall)
                    ObservatoryHoldButton(
                        label = stringResource(Res.string.observatory_mount_direction_east),
                        enabled = canScan && !solar.busy,
                        onStart = { actions.tasks.solarStartManualMove("EAST") },
                        onStop = actions.tasks::solarStopManualMove,
                        modifier = Modifier.testTag("solar-manual-east")
                    )
                }
                Text(
                    solar.manualDirection?.let {
                        stringResource(Res.string.observatory_solar_manual_moving, it)
                    } ?: stringResource(Res.string.observatory_mount_manual_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (solar.manualDirection != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_leave_manual),
                    onClick = actions.tasks::solarLeaveManualPreparation,
                    enabled = canScan,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                ObservatorySectionHeader(stringResource(Res.string.observatory_solar_manual_move))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ObservatoryHoldButton(
                        label = stringResource(Res.string.observatory_mount_direction_west),
                        enabled = canScan && !solar.busy,
                        onStart = { actions.tasks.solarStartManualMove("WEST") },
                        onStop = actions.tasks::solarStopManualMove,
                        modifier = Modifier.testTag("solar-test-west")
                    )
                    Text("  ", style = MaterialTheme.typography.bodySmall)
                    ObservatoryHoldButton(
                        label = stringResource(Res.string.observatory_mount_direction_east),
                        enabled = canScan && !solar.busy,
                        onStart = { actions.tasks.solarStartManualMove("EAST") },
                        onStop = actions.tasks::solarStopManualMove,
                        modifier = Modifier.testTag("solar-test-east")
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ObservatoryNumberField(
                    label = stringResource(Res.string.observatory_solar_reciprocating_count),
                    value = repeatText,
                    onValueChange = { repeatText = it.filter(Char::isDigit).take(3) },
                    enabled = canScan,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_start_reciprocating),
                    onClick = { repeatCount?.let(actions.tasks::solarStartReciprocating) },
                    enabled = canScan && repeatCount != null,
                    tone = ObservatoryButtonTone.PRIMARY,
                    modifier = Modifier.weight(1.4f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_cancel_task),
                    onClick = actions.tasks::solarCancel,
                    enabled = canScan,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.weight(1f)
                )
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_solar_cancel_hardware),
                    onClick = actions.tasks::solarCancelHardware,
                    enabled = canScan,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (reconstructionSlot != null) {
            reconstructionSlot()
        } else {
            ObservatoryCard(title = stringResource(Res.string.observatory_solar_reconstruction)) {
                if (state.capabilities.postStack) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_solar_open_media),
                        onClick = actions.navigation::openMedia,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        stringResource(Res.string.observatory_solar_reconstruction_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_solar_open_media),
                        onClick = actions.navigation::openMedia,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

