package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.model.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LiveCalibrationEntry(
    state: ObservatorySessionUi, work: LiveStackWorkbench, target: StackTarget,
    phase: LiveStackPhase, actions: ObservatoryActions
) {
    var visible by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf<CalibrationType?>(null) }
    var cfa by remember { mutableStateOf("AUTO") }
    var browse by remember { mutableStateOf(false) }
    val library = work.calibration
    CalibrationEntry(library.selectedIds.keys) { visible = true }
    if (!visible) return
    fun edit(operation: StackOperation, type: CalibrationType? = null, id: String? = null, confirmed: Boolean = false) {
        actions.tasks.editLiveStack(LiveStackEdit(operation, state.stack.generation, target, type, id,
            cfa.takeIf { operation == StackOperation.CALIBRATION_CREATE }, confirmed = confirmed))
    }
    val dismiss = { visible = false; category = null; browse = false; cfa = "AUTO" }
    // Keep pending dialog state while the platform file chooser / Host recording sheet is open.
    SharedCalibrationPanel(
        state = library, type = category, onType = { category = it }, recording = state.camera.recording.active,
        taskBusy = work.busy, masterCfa = cfa, onCfa = { cfa = it }, dismiss = dismiss,
        chooseStored = { type, id -> edit(StackOperation.CALIBRATION_SELECT, type, id) },
        onCancel = { edit(StackOperation.CALIBRATION_CANCEL) },
        onDelete = { edit(StackOperation.CALIBRATION_DELETE, id = it, confirmed = true) },
        onClear = { edit(StackOperation.CALIBRATION_CLEAR) }, clearMessage = {},
        onReset = if (phase != LiveStackPhase.EMPTY && !work.offlineLocked) actions.tasks::resetLiveStack else null,
        onCamera = {
            edit(StackOperation.CALIBRATION_RECORD, it)
            dismiss()
            actions.navigation.openCapture()
        },
        onBrowse = { browse = true },
        onImport = if (state.media.canImport) ({ browse = true; actions.media.importMedia() }) else null
    )
    if (browse) {
        var page by remember { mutableStateOf(ObservatoryMediaUi(loading = true)) }
        val uploading = state.media.importBusy
        LaunchedEffect(uploading) {
            if (!uploading) page = actions.tasks.stackRecordings()
        }
        AlertDialog(onDismissRequest = { browse = false },
            title = { Text(stringResource(Res.string.stack_cal_from_recording)) },
            text = {
                Column {
                    (state.media.importError ?: page.error)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    when {
                        uploading || page.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        page.items.isEmpty() -> Text(stringResource(Res.string.stack_cal_ser_required))
                        else -> LazyColumn {
                            items(page.items, key = { it.id }) { file ->
                                TextButton(enabled = !library.locked && !library.busy && category != null,
                                    onClick = {
                                        edit(StackOperation.CALIBRATION_CREATE, category, file.id)
                                        browse = false
                                    }) { Text(file.name) }
                            }
                        }
                    }
                }
            }, confirmButton = {
                TextButton(onClick = { if (uploading) actions.media.cancelImport(); browse = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            })
    }
}

@Composable
internal fun LiveStackSettings(
    state: ObservatorySessionUi, work: LiveStackWorkbench, actions: ObservatoryActions,
    target: StackTarget, phase: LiveStackPhase
) {
    if (phase == LiveStackPhase.EMPTY || phase == LiveStackPhase.PAUSED) {
        val cameraEditable = !state.camera.recording.active && !work.busy && !work.calibration.busy && !work.offlineLocked
        work.recommendedBin?.let { bin ->
            OutlinedButton(onClick = {
                actions.tasks.editLiveStack(LiveStackEdit(StackOperation.USE_BIN, state.stack.generation, target, recommendedBin = bin))
            }, enabled = cameraEditable) { Text(stringResource(Res.string.stack_use_hardware_bin, bin)) }
        }
        work.recommendedRoi?.let { roi ->
            OutlinedButton(onClick = {
                actions.tasks.editLiveStack(LiveStackEdit(StackOperation.USE_ROI, state.stack.generation, target, recommendedRoi = roi))
            }, enabled = cameraEditable) { Text(stringResource(Res.string.stack_use_roi, roi.width, roi.height)) }
        }
        when (work.readiness) {
            "disable_auto_exposure" -> OutlinedButton(onClick = { actions.capture.setAutoExposureMode("OFF") }) {
                Text(stringResource(Res.string.stack_disable_ae))
            }
            "capture_paused" -> OutlinedButton(onClick = { actions.capture.setPreviewPaused(false) }) {
                Text(stringResource(Res.string.stack_resume_capture))
            }
        }
    }
    if (work.supportsPlanner && !work.offlineLocked) {
        key(state.mount.controlEpoch, state.mount.sessionId, target, state.stack.generation) {
            LiveStackRoiEntry(state, actions, target, work.planner)
        }
    }
    if (work.isBayer) {
        DemosaicSelector(work.algorithm, enabled = phase == LiveStackPhase.EMPTY && !work.busy &&
            !work.offlineLocked && !work.calibration.busy && !work.rendering && !work.calibration.locked,
            onSelect = { actions.tasks.editLiveStack(
                LiveStackEdit(StackOperation.DEMOSAIC, state.stack.generation, target, algorithm = it)
            ) })
        if (phase != LiveStackPhase.EMPTY)
            Text(stringResource(Res.string.stack_debayer_live_locked), style = MaterialTheme.typography.bodySmall)
    }
    Text(stringResource(Res.string.stack_perf, work.processingMs.toString(), work.javaPeakBytes / 1048576,
        work.nativePeakBytes / 1048576), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun LiveStackResults(
    state: ObservatorySessionUi, work: LiveStackWorkbench, target: StackTarget, actions: ObservatoryActions,
    accumulatedPreview: @Composable () -> ImageBitmap?, showStack: () -> Unit
) {
    if (work.offlineLocked) return
    fun edit(operation: StackOperation, preset: ProcessingPreset? = null, recipe: StackProcessingParameters? = null) {
        actions.tasks.editLiveStack(
            LiveStackEdit(operation, state.stack.generation, target, preset = preset, recipe = recipe)
        )
    }
    if (work.taskMessage.isNotEmpty()) Text(stackMessage(work.taskMessage),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (work.exported) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.stack_saved_easy), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(Res.string.stack_saved_library), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    actions.media.selectCategory(ObservatoryMediaCategory.STACK_RESULTS)
                    actions.navigation.openMedia()
                }) { Text(stringResource(Res.string.stack_all_results)) }
            }
        }
    }
    if (work.exporting || work.rendering && !work.busy) {
        Text(stringResource(if (work.exporting) Res.string.stack_phase_exporting else Res.string.stack_rendering))
        LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton(onClick = {
            edit(if (work.exporting) StackOperation.CANCEL_EXPORT else StackOperation.CANCEL_RENDER)
        }) { Text(stringResource(Res.string.cancel)) }
    }
    if (!state.stack.hasResult || work.busy) return
    Button(
        onClick = { edit(StackOperation.EXPORT) }, enabled = !work.calibration.busy,
        modifier = Modifier.testTag("stack-export")
    ) { Text(stringResource(Res.string.stack_export)) }
    val p = work.processing ?: return
    var background by remember(p.preset) { mutableStateOf(false) }
    if (background) {
        val image = accumulatedPreview()
        if (image == null) {
            AlertDialog(onDismissRequest = { background = false },
                text = { Text(stringResource(Res.string.stack_reason_wait)) },
                confirmButton = { TextButton(onClick = { background = false }) { Text(stringResource(Res.string.cancel)) } })
        } else SharedBackgroundEditor(image, p.background, onDismiss = { background = false }) {
            edit(StackOperation.RECIPE, recipe = p.copy(background = it))
            background = false
        }
    }
    SharedProcessingControls(p, work.busy, { edit(StackOperation.PRESET, preset = it) },
        { edit(StackOperation.AUTO_STRETCH) }, { edit(StackOperation.RECIPE, recipe = it) },
        { edit(StackOperation.RESET_PROCESSING) }, { showStack(); background = true }, commitOnRelease = true)
    if (work.backgroundWarning.isNotBlank() && work.backgroundWarning != "DISABLED") {
        Text(stringResource(Res.string.stack_bg_warning, stackMessage(work.backgroundWarning)),
            color = MaterialTheme.colorScheme.tertiary)
    }
    Text(stringResource(Res.string.stack_export_hint), style = MaterialTheme.typography.bodySmall)
}
