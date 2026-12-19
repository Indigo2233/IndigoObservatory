package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.camera.Roi

data class MasterUi(
    val id: String, val name: String, val type: CalibrationType,
    val width: Int, val height: Int, val layout: String, val frameCount: Long
)

data class CalibrationLibraryUi(
    val masters: List<MasterUi> = emptyList(),
    val selectedIds: Map<CalibrationType, String> = emptyMap(),
    val busy: Boolean = false, val completed: Long = 0, val total: Long = 0,
    val message: String = "", val locked: Boolean = true, val initialized: Boolean = false
)

data class LiveStackWorkbench(
    val calibration: CalibrationLibraryUi,
    val busy: Boolean,
    val rendering: Boolean,
    val exporting: Boolean,
    val exported: Boolean,
    val offlineLocked: Boolean,
    val taskMessage: String,
    val backgroundWarning: String,
    val isBayer: Boolean,
    val algorithm: DemosaicAlgorithm,
    val processing: StackProcessingParameters?,
    val readiness: String?,
    val processingMs: Long, val javaPeakBytes: Long, val nativePeakBytes: Long,
    val recommendedBin: Int? = null,
    val recommendedRoi: Roi? = null,
    val planner: StackRoiPanelUi? = null,
    val supportsPlanner: Boolean = false
)

enum class StackOperation {
    CALIBRATION_SELECT, CALIBRATION_CLEAR, CALIBRATION_CREATE, CALIBRATION_DELETE,
    CALIBRATION_CANCEL, CALIBRATION_RECORD, DEMOSAIC, PRESET, RECIPE, AUTO_STRETCH,
    RESET_PROCESSING, EXPORT, CANCEL_EXPORT, CANCEL_RENDER, USE_BIN, USE_ROI, ROI_PLAN, ROI_APPLY, ROI_BIN
}

/** Uses repository IDs only. Edits are scoped to the live session and cannot act on offline products. */
data class LiveStackEdit(
    val operation: StackOperation,
    val generation: Long,
    val target: StackTarget,
    val calibration: CalibrationType? = null,
    val id: String? = null,
    val cfa: String? = null,
    val algorithm: DemosaicAlgorithm? = null,
    val preset: ProcessingPreset? = null,
    val recipe: StackProcessingParameters? = null,
    val confirmed: Boolean = false,
    val recommendedBin: Int? = null,
    val recommendedRoi: Roi? = null,
    val layoutRevision: Long? = null,
    val choice: StackRoiChoice? = null
)
