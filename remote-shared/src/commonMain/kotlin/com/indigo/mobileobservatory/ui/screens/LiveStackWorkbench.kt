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
internal fun LiveCalibrationDialog(
    state: ObservatorySessionUi, work: LiveStackWorkbench, target: StackTarget,
    phase: LiveStackPhase, actions: ObservatoryActions, onDismiss: () -> Unit
) {
    var category by remember { mutableStateOf<CalibrationType?>(null) }
    var cfa by remember { mutableStateOf("AUTO") }
    var browse by remember { mutableStateOf(false) }
    val library = work.calibration
    fun edit(operation: StackOperation, type: CalibrationType? = null, id: String? = null, confirmed: Boolean = false) {
        actions.tasks.editLiveStack(LiveStackEdit(operation, state.stack.generation, target, type, id,
            cfa.takeIf { operation == StackOperation.CALIBRATION_CREATE }, confirmed = confirmed))
    }
    val dismiss = { category = null; browse = false; cfa = "AUTO"; onDismiss() }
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
