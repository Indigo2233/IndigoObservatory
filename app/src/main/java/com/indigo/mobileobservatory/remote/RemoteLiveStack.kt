package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** No absolute paths, master buffers, capture identities or raw recipes in the viewer projection. */
internal fun liveStackWorkbenchJson(vm: CameraViewModel, stack: LiveStackState, planner: RemoteStackRoi): JSONObject {
    val coordinator = vm.stacking
    val library = coordinator.calibration.state.value
    val task = coordinator.task.value
    val offline = coordinator.offlineWorkspaceActive
    val calibration = JSONObject()
        .put("initialized", library.initialized)
        .put("locked", library.locked || offline || library.pendingChoices.isNotEmpty())
        .put("busy", library.busy)
        .put("completed", library.completed)
        .put("total", library.total)
        .put("message", library.message.substringBefore(':'))
        .put("selectedIds", JSONObject(library.selectedIds.mapKeys { it.key.name }))
        .put("masters", JSONArray(library.masters.map { master ->
            JSONObject().put("id", master.id).put("type", master.type.name).put("name", master.name)
                .put("width", master.geometry.width).put("height", master.geometry.height)
                .put("layout", master.geometry.layout.toString()).put("frameCount", master.frameCount)
        }))
    return JSONObject()
        .put("calibration", calibration)
        .put("supportsPlanner", true)
        .put("planner", if (!offline) planner.snapshot(vm) else null)
        .put("busy", task.busy)
        .put("rendering", coordinator.rendering.value)
        .put("exporting", !offline && task.phase == StackTaskPhase.EXPORTING)
        .put("exported", !offline && task.exportedFiles.isNotEmpty())
        .put("offlineLocked", offline)
        .put("taskMessage", task.message.substringBefore(':'))
        .put("backgroundWarning", coordinator.backgroundWarning.value.substringBefore(':'))
        .put("isBayer", (stack.key?.format ?: vm.liveStackPixelFormat.value)?.isBayer == true)
        .put("algorithm", coordinator.demosaicAlgorithm.value.name)
        .put("processingMs", stack.processingMs.toLong())
        .put("javaPeakBytes", stack.javaPeakBytes)
        .put("nativePeakBytes", stack.nativePeakBytes)
        .apply {
            if (!offline && coordinator.hasResult(StackMode.LIVE))
                put("processing", StackResultMetadata.parameters(coordinator.processing.value))
            if (stack.phase == LiveStackPhase.EMPTY || stack.phase == LiveStackPhase.PAUSED) {
                val issue = if (offline) "finish_offline_first" else vm.liveStackStartIssue()
                put("readiness", issue)
                if (issue in setOf("processing_size", "memory_budget", "input_budget", "bayer_hardware_bin")) {
                    put("recommendedBin", vm.recommendedLiveStackBin())
                    vm.recommendedLiveStackRoi()?.let {
                        put("recommendedRoi", JSONObject().put("x", it.x).put("y", it.y)
                            .put("width", it.width).put("height", it.height))
                    }
                }
            }
        }
}

internal fun RemoteFileRepository.calibrationRecording(id: String): File {
    val entry = find(id) ?: error("source_unreadable")
    check(entry.scope == "recordings" && !entry.id.startsWith("t-") &&
        entry.file.extension.lowercase() in setOf("ser", "pser") && !isExcluded(entry.file)) { "calibration_ser_required" }
    return entry.file
}

internal suspend fun applyLiveStackEdit(
    vm: CameraViewModel, files: RemoteFileRepository, edit: LiveStackEdit,
    request: RemoteRequestContext, planner: RemoteStackRoi
): JSONObject? {
    val coordinator = vm.stacking
    val library = coordinator.calibration
    val source = if (edit.operation == StackOperation.CALIBRATION_CREATE) {
        withContext(Dispatchers.IO) { files.calibrationRecording(requireNotNull(edit.id)) }
    } else null
    check(request.checkControl()) { "control authority changed" }
    if (edit.operation == StackOperation.ROI_PLAN || edit.operation == StackOperation.ROI_APPLY ||
        edit.operation == StackOperation.ROI_BIN) return planner.execute(vm, edit)
    coordinator.editLive(edit.generation, edit.target) {
        val state = library.state.value
        val task = coordinator.task.value
        when (edit.operation) {
            StackOperation.USE_BIN, StackOperation.USE_ROI -> {
                check(!task.busy && !state.busy && !state.locked && state.selectedIds.isEmpty() &&
                    state.pendingChoices.isEmpty() && state.initialized && vm.canEditCaptureSelection()) { "settings_busy" }
            }
            StackOperation.CALIBRATION_CANCEL -> {
                check(state.busy && state.pendingChoices.isEmpty()) { "calibration_busy" }
                library.cancel()
            }
            StackOperation.CALIBRATION_SELECT, StackOperation.CALIBRATION_DELETE,
            StackOperation.CALIBRATION_CLEAR, StackOperation.CALIBRATION_CREATE,
            StackOperation.CALIBRATION_RECORD, StackOperation.DEMOSAIC -> {
                check(!task.busy && !state.busy && state.initialized && state.pendingChoices.isEmpty()) { "calibration_busy" }
                check(!state.locked && coordinator.live.state.value.phase == LiveStackPhase.EMPTY) { "calibration_reset_required" }
                when (edit.operation) {
                    StackOperation.CALIBRATION_SELECT -> {
                        val type = requireNotNull(edit.calibration)
                        check(edit.id == null || state.masters.any { it.type == type && it.id == edit.id }) { "calibration_master_missing" }
                        library.selectMaster(type, edit.id)
                    }
                    StackOperation.CALIBRATION_DELETE -> {
                        check(edit.confirmed && state.masters.any { it.id == edit.id } &&
                            edit.id !in state.selectedIds.values) { "calibration_master_in_use" }
                        library.deleteMaster(requireNotNull(edit.id))
                    }
                    StackOperation.CALIBRATION_CLEAR -> library.clearSelection()
                    StackOperation.CALIBRATION_CREATE -> library.createMaster(requireNotNull(edit.calibration),
                        requireNotNull(source), SerCfaInterpretation.valueOf(requireNotNull(edit.cfa)))
                    StackOperation.CALIBRATION_RECORD -> check(vm.canEditCaptureSelection()) { "settings_busy" }
                    StackOperation.DEMOSAIC -> {
                        check(!coordinator.rendering.value && vm.liveStackPixelFormat.value?.isBayer == true) { "demosaic_busy" }
                        check(!coordinator.hasResult(StackMode.PLANETARY) && task.histogram.isEmpty()) { "finish_offline_first" }
                        coordinator.setDemosaicAlgorithm(requireNotNull(edit.algorithm))
                    }
                    else -> error("unsupported stack edit")
                }
            }
            StackOperation.CANCEL_EXPORT -> {
                check(task.phase == StackTaskPhase.EXPORTING) { "stack_export_busy" }
                coordinator.cancel()
            }
            StackOperation.CANCEL_RENDER -> {
                check(!task.busy && coordinator.rendering.value) { "settings_busy" }
                coordinator.cancelRendering()
            }
            else -> {
                check(coordinator.hasResult(StackMode.LIVE)) { "no_result" }
                check(!state.busy && !task.busy) { "stack_export_busy" }
                when (edit.operation) {
                    StackOperation.PRESET -> coordinator.selectPreset(requireNotNull(edit.preset))
                    StackOperation.RECIPE -> {
                        val p = requireNotNull(edit.recipe)
                        val current = coordinator.processing.value
                        check(p.preset == current.preset && p.displayVersion == current.displayVersion) { "settings_changed" }
                        coordinator.updateProcessing(p)
                    }
                    StackOperation.RESET_PROCESSING -> coordinator.resetProcessing()
                    StackOperation.AUTO_STRETCH -> coordinator.autoStretch()
                    StackOperation.EXPORT -> coordinator.export()
                    else -> error("unsupported stack edit")
                }
            }
        }
    }
    // Camera writes acquire their own locks and may invalidate the stack. Never nest those locks.
    when (edit.operation) {
        StackOperation.CALIBRATION_RECORD -> {
            vm.setRecordFormat("SER")
            vm.setCaptureFrameType(requireNotNull(edit.calibration))
        }
        StackOperation.USE_BIN -> {
            check(vm.recommendedLiveStackBin() == requireNotNull(edit.recommendedBin)) { "settings_changed" }
            vm.useRecommendedLiveStackBin()
        }
        StackOperation.USE_ROI -> {
            val context = checkNotNull(vm.stackRoiContext()) { "settings_changed" }
            val planned = checkNotNull(vm.recommendedLiveStackRoi()) { "settings_changed" }
            check(planned == edit.recommendedRoi && vm.applyStackRoi(context, planned)) { "settings_changed" }
        }
        else -> Unit
    }
    return null
}
