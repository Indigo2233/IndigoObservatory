@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.components.NoticeTone
import com.indigo.mobileobservatory.ui.components.ObservatoryNotice
import org.jetbrains.compose.resources.stringResource

@Composable
fun CalibrationEntry(selected: Set<CalibrationType>, onOpen: () -> Unit) {
    ObservatorySecondaryButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().testTag("stack-calibration-open")) {
        val labels = CalibrationType.values().filter { it in selected }.map { calibrationShortLabel(it) }
        Text(stringResource(Res.string.stack_cal_entry, labels.joinToString(" + ").ifEmpty { stringResource(Res.string.stack_cal_none) }))
    }
}

data class PendingMasterUi(val id: String? = null, val fitsCount: Int? = null)

@Composable
fun SharedCalibrationPanel(
    state: CalibrationLibraryUi, type: CalibrationType?, onType: (CalibrationType?) -> Unit,
    recording: Boolean, taskBusy: Boolean, masterCfa: String, onCfa: (String) -> Unit,
    dismiss: () -> Unit, chooseStored: (CalibrationType, String?) -> Unit,
    onCancel: () -> Unit, onDelete: (String) -> Unit, onClear: () -> Unit, clearMessage: () -> Unit,
    onReset: (() -> Unit)?, onCamera: (CalibrationType) -> Unit, onBrowse: () -> Unit, onImport: (() -> Unit)?,
    fitsChoices: Boolean = false, pendingChoices: Map<CalibrationType, PendingMasterUi> = emptyMap(),
    onPickFits: (CalibrationType, Boolean) -> Unit = { _, _ -> }, onApplyFits: () -> Unit = {}
) {
    var guideStep by rememberSaveable { mutableIntStateOf(-1) }
    var selectionMenu by rememberSaveable { mutableStateOf<String?>(null) }
    var resetConfirmation by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    if (resetConfirmation && onReset != null) AlertDialog(onDismissRequest = { resetConfirmation = false },
        title = { Text(stringResource(Res.string.stack_cal_reset)) },
        text = { Text(stringResource(Res.string.stack_cal_reset_hint)) },
        confirmButton = { TextButton(onClick = {
            onReset(); resetConfirmation = false
        }) { Text(stringResource(Res.string.stack_cal_reset)) } },
        dismissButton = { TextButton(onClick = { resetConfirmation = false }) { Text(stringResource(Res.string.cancel)) } })
    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null },
            title = { Text(stringResource(Res.string.stack_cal_delete)) },
            text = { Text(stringResource(Res.string.stack_cal_delete_hint)) },
            confirmButton = { TextButton(onClick = { onDelete(id); deleteId = null }) { Text(stringResource(Res.string.delete)) } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(Res.string.cancel)) } })
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(.94f).padding(16.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (type != null) TextButton(onClick = { if (guideStep >= 0) guideStep = -1 else onType(null) }) { Text(stringResource(if (guideStep >= 0) Res.string.stack_cal_library_back else Res.string.back)) }
                    Text(if (type == null) stringResource(Res.string.stack_cal_title) else calibrationTypeLabel(type),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = dismiss) { Text(stringResource(if (pendingChoices.isEmpty() || state.busy)
                        Res.string.stack_cal_done else Res.string.cancel)) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.busy) {
                        Text(stringResource(Res.string.stack_cal_working))
                        if (state.total > 0) {
                            LinearProgressIndicator((state.completed.toDouble()/state.total).toFloat().coerceIn(0f,1f), Modifier.fillMaxWidth())
                            Text("${state.completed} / ${state.total}")
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = onCancel) { Text(stringResource(Res.string.cancel)) }
                    }
                    if (state.message.isNotEmpty()) ObservatoryNotice(
                        title = stringResource(Res.string.stack_cal_title),
                        body = stackMessage(state.message),
                        tone = calibrationMessageTone(state.message)
                    )
                    if (state.locked) {
                        Text(stringResource(Res.string.stack_cal_locked), style = MaterialTheme.typography.bodySmall)
                        if (onReset != null) OutlinedButton(onClick = { resetConfirmation = true }, enabled = !state.busy && !taskBusy, shape = MaterialTheme.shapes.small) {
                            Text(stringResource(Res.string.stack_cal_reset))
                        }
                    }
                    if (type == null) {
                        Text(stringResource(Res.string.stack_cal_optional), style = MaterialTheme.typography.bodySmall)
                        CalibrationType.values().forEach { category ->
                            val selected = state.masters.firstOrNull { it.id == state.selectedIds[category] }
                            val pending = pendingChoices[category]
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = {
                                    if (fitsChoices && state.initialized && !state.locked && !state.busy) selectionMenu = category.name
                                    else { onType(category); guideStep = -1; clearMessage() }
                                },
                                    modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.small) {
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(calibrationTypeLabel(category), style = MaterialTheme.typography.titleSmall)
                                        val label = when {
                                            pending?.fitsCount != null -> stringResource(Res.string.stack_cal_fits_count, pending.fitsCount)
                                            pending != null -> state.masters.firstOrNull { it.id == pending.id }?.name
                                            else -> selected?.name
                                        }
                                        Text(label ?: stringResource(Res.string.stack_cal_none), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Box {
                                    TextButton(
                                        onClick = { selectionMenu = category.name },
                                        enabled = state.initialized && !state.locked && !state.busy &&
                                            (fitsChoices || state.masters.any { it.type == category } || selected != null),
                                        modifier = Modifier.testTag("calibration-select-${category.name}")
                                    ) { Text(stringResource(Res.string.stack_cal_select)) }
                                    DropdownMenu(
                                        expanded = selectionMenu == category.name,
                                        onDismissRequest = { selectionMenu = null }
                                    ) {
                                        if (fitsChoices) {
                                            DropdownMenuItem(text = { Text(stringResource(Res.string.stack_cal_local_fits)) },
                                                onClick = { selectionMenu = null; onPickFits(category, true) })
                                            DropdownMenuItem(text = { Text(stringResource(Res.string.stack_cal_external_fits)) },
                                                onClick = { selectionMenu = null; onPickFits(category, false) })
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.stack_cal_use_none)) },
                                            onClick = {
                                                chooseStored(category, null)
                                                selectionMenu = null
                                            }
                                        )
                                        state.masters.filter { it.type == category }.forEach { master ->
                                            DropdownMenuItem(
                                                text = { Text(master.name) },
                                                onClick = {
                                                    chooseStored(category, master.id)
                                                    selectionMenu = null
                                                }
                                            )
                                        }
                                        if (fitsChoices) DropdownMenuItem(text = { Text(stringResource(Res.string.stack_cal_guide)) },
                                            onClick = { selectionMenu = null; onType(category); guideStep = 0 })
                                    }
                                }
                            }
                        }
                        if (state.selectedIds.isNotEmpty() && pendingChoices.isEmpty()) TextButton(onClick = {
                            if (fitsChoices) state.selectedIds.keys.forEach { chooseStored(it, null) }
                            else onClear()
                        },
                            enabled = state.initialized && !state.locked && !state.busy) {
                            Text(stringResource(Res.string.stack_cal_clear_all))
                        }
                    } else if (guideStep >= 0) {
                        Text(stringResource(Res.string.stack_cal_step, guideStep+1), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(when (guideStep) {
                            0 -> when (type) {
                                CalibrationType.BIAS -> Res.string.stack_cal_bias_prepare
                                CalibrationType.DARK -> Res.string.stack_cal_dark_prepare
                                CalibrationType.FLAT -> Res.string.stack_cal_flat_prepare
                            }
                            1 -> when (type) {
                                CalibrationType.BIAS -> Res.string.stack_cal_bias_settings
                                CalibrationType.DARK -> Res.string.stack_cal_dark_settings
                                CalibrationType.FLAT -> if (fitsChoices) Res.string.stack_cal_fits_flat_settings else Res.string.stack_cal_flat_settings
                            }
                            else -> if (fitsChoices) Res.string.stack_cal_fits_record_steps else Res.string.stack_cal_record_steps
                        }))
                        if (guideStep == 2) {
                            OutlinedButton(onClick = {
                                onCamera(type)
                            },
                                enabled = !recording && !state.locked && !state.busy, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                                Text(stringResource(if (fitsChoices) Res.string.stack_cal_go_fits_camera else Res.string.stack_cal_go_camera))
                            }
                            TextButton(onClick = {
                                guideStep = -1
                                if (fitsChoices) { onType(null); onPickFits(type, true) } else onBrowse()
                            }, enabled = !state.locked && !state.busy) {
                                Text(stringResource(if (fitsChoices) Res.string.stack_cal_local_fits else Res.string.stack_cal_already_recorded))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (guideStep > 0) TextButton(onClick = { guideStep-- }) { Text(stringResource(Res.string.stack_cal_previous)) }
                            if (guideStep < 2) Button(onClick = { guideStep++ }, shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.stack_cal_next)) }
                        }
                    } else {
                        OutlinedButton(onClick = { guideStep = 0 }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.stack_cal_guide)) }
                        TextButton(onClick = { chooseStored(type, null); if (fitsChoices) onType(null) }, enabled = !state.locked && !state.busy) {
                            Text(stringResource(Res.string.stack_cal_use_none))
                        }
                        state.masters.filter { it.type == type }.forEach { master ->
                            val selected = state.selectedIds[type] == master.id
                            OutlinedButton(onClick = { chooseStored(type, master.id); if (fitsChoices) onType(null) },
                                enabled = !state.locked && !state.busy, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(if (selected) stringResource(Res.string.stack_cal_selected, master.name) else master.name)
                                    Text("${master.width} × ${master.height} · ${master.layout} · ${master.frameCount} " + stringResource(Res.string.stack_cal_frames), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(onClick = { deleteId = master.id }, enabled = !selected && !state.locked && !state.busy) {
                                Text(stringResource(Res.string.stack_cal_delete))
                            }
                        }
                        if (state.masters.none { it.type == type }) Text(stringResource(Res.string.stack_cal_library_empty), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(Res.string.stack_cfa_master), style = MaterialTheme.typography.labelMedium)
                        SharedSerCfaSelector(masterCfa, enabled = !state.locked && !state.busy, onSelect = onCfa)
                        Button(onClick = onBrowse, enabled = !state.locked && !state.busy,
                            modifier = Modifier.fillMaxWidth().testTag("calibration-create-from-recording"), shape = MaterialTheme.shapes.small) {
                            Text(stringResource(Res.string.stack_cal_from_recording))
                        }
                        if (onImport != null) TextButton(onClick = onImport, enabled = !state.locked && !state.busy) { Text(stringResource(Res.string.stack_cal_import_ser)) }
                    }
                }
                if (type == null && fitsChoices && pendingChoices.isNotEmpty()) {
                    Button(onClick = onApplyFits,
                        enabled = !state.busy && !state.locked, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) {
                        Text(stringResource(Res.string.stack_cal_apply_fits))
                    }
                }
            }
        }
    }
}

private fun calibrationMessageTone(message: String): NoticeTone =
    when (message.substringBefore(':')) {
        "calibration_master_created", "calibration_busy", "calibration_cancelled" -> NoticeTone.INFO
        "calibration_reset_required" -> NoticeTone.WARNING
        else -> NoticeTone.ERROR
    }

@Composable
fun calibrationTypeLabel(type: CalibrationType) = stringResource(when (type) {
    CalibrationType.BIAS -> Res.string.stack_cal_bias
    CalibrationType.DARK -> Res.string.stack_cal_dark
    CalibrationType.FLAT -> Res.string.stack_cal_flat
})

@Composable
fun calibrationShortLabel(type: CalibrationType) = stringResource(when (type) {
    CalibrationType.BIAS -> Res.string.capture_target_bias
    CalibrationType.DARK -> Res.string.capture_target_dark
    CalibrationType.FLAT -> Res.string.capture_target_flat
})
