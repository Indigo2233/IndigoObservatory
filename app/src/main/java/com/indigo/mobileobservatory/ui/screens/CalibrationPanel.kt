@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.indigo.mobileobservatory.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewModelScope
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun CalibrationEntry(vm: CameraViewModel, onOpen: () -> Unit) {
    val state by vm.stacking.calibration.state.collectAsStateWithPageLifecycle()
    CalibrationEntry(state.selectedIds.keys, onOpen)
}

/** A compact library first; each type exposes its own short capture guide on demand. */
@Composable
internal fun CalibrationPanel(vm: CameraViewModel, onDismiss: () -> Unit, onCamera: () -> Unit, fitsChoices: Boolean = false) {
    val coordinator = vm.stacking
    val library = coordinator.calibration
    val state by library.state.collectAsStateWithPageLifecycle()
    val task by coordinator.task.collectAsStateWithPageLifecycle()
    val recording by vm.isRecording.collectAsStateWithPageLifecycle()
    var typeName by rememberSaveable { mutableStateOf<String?>(null) }
    val type = typeName?.let(CalibrationType::valueOf)
    var masterCfa by rememberSaveable { mutableStateOf(SerCfaInterpretation.AUTO) }
    var browse by rememberSaveable { mutableStateOf(false) }
    var fitsType by rememberSaveable { mutableStateOf<CalibrationType?>(null) }
    var browseFits by rememberSaveable { mutableStateOf(false) }
    var applyingFits by rememberSaveable { mutableStateOf(false) }
    val remoteDownloads = remember { mutableStateListOf<List<File>>() }
    fun releaseRemoteDownloads() {
        if (remoteDownloads.isEmpty()) return
        val groups = remoteDownloads.toList()
        remoteDownloads.clear()
        vm.viewModelScope.launch {
            if (library.state.value.busy) library.state.first { !it.busy }
            groups.forEach { vm.remoteClient.releaseDownloadedFiles(it) }
        }
    }
    val dismiss = { library.discardChoices(); releaseRemoteDownloads(); onDismiss() }
    DisposableEffect(Unit) { onDispose { releaseRemoteDownloads() } }
    fun chooseStored(category: CalibrationType, id: String?) {
        if (fitsChoices) library.stageChoice(category, CalibrationChoice.Stored(id))
        else library.selectMaster(category, id)
    }
    LaunchedEffect(applyingFits, state.busy, state.pendingChoices, state.message) {
        if (applyingFits && !state.busy) {
            if (state.pendingChoices.isEmpty() && state.message.isEmpty()) {
                releaseRemoteDownloads()
                onDismiss()
            }
            if (state.pendingChoices.isEmpty() || state.message.isNotEmpty()) applyingFits = false
        }
    }
    val fitsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        fitsType?.let { if (uris.isNotEmpty()) library.stageFits(it, uris) }
        fitsType = null
    }
    if (browseFits) {
        AppRecordingPicker(vm, onDismiss = { browseFits = false }, onCamera = onCamera, fitsOnly = true,
            onRemoteDownloaded = { files -> remoteDownloads += files },
            onSelect = { file -> fitsType?.let { library.stageFits(it, listOf(Uri.fromFile(file))) }; browseFits = false },
            onSelectFits = { files -> fitsType?.let { library.stageFits(it, files.map(Uri::fromFile)) }; browseFits = false })
        return
    }
    val latestType by rememberUpdatedState(type)
    val latestCfa by rememberUpdatedState(masterCfa)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val category = latestType
        if (uri != null && category != null) library.importMaster(category, uri, latestCfa)
    }
    if (browse && type != null) {
        AppRecordingPicker(vm, onDismiss = { browse = false },
            onRemoteDownloaded = { files -> remoteDownloads += files },
            onSelect = { file -> browse = false; library.createMaster(type, file, masterCfa) },
            onCamera = { browse = false; onDismiss(); onCamera() })
        return
    }

    SharedCalibrationPanel(
        state = CalibrationLibraryUi(
            masters = state.masters.map { MasterUi(it.id, it.name, it.type, it.geometry.width, it.geometry.height,
                it.geometry.layout.toString(), it.frameCount) },
            selectedIds = state.selectedIds, busy = state.busy, completed = state.completed, total = state.total,
            message = state.message, locked = state.locked, initialized = state.initialized
        ),
        type = type, onType = { typeName = it?.name }, recording = recording, taskBusy = task.busy,
        masterCfa = masterCfa.name, onCfa = { masterCfa = SerCfaInterpretation.valueOf(it) },
        dismiss = dismiss, chooseStored = ::chooseStored, onCancel = library::cancel,
        onDelete = library::deleteMaster, onClear = library::clearSelection, clearMessage = library::clearMessage,
        onReset = { coordinator.resetLive(); coordinator.clearPlanetary() },
        onCamera = { category ->
            vm.setRecordFormat(if (fitsChoices) "FITS" else "SER")
            vm.setCaptureFrameType(category)
            dismiss()
            onCamera()
        },
        onBrowse = { browse = true }, onImport = { picker.launch(arrayOf("*/*")) },
        fitsChoices = fitsChoices,
        pendingChoices = state.pendingChoices.mapValues { (_, choice) -> when (choice) {
            is CalibrationChoice.Fits -> PendingMasterUi(fitsCount = choice.files.size)
            is CalibrationChoice.Stored -> PendingMasterUi(id = choice.id)
        } },
        onPickFits = { category, local ->
            fitsType = category
            if (local) browseFits = true else fitsPicker.launch(arrayOf("*/*"))
        },
        onApplyFits = { applyingFits = true; library.applyChoices() }
    )
}
