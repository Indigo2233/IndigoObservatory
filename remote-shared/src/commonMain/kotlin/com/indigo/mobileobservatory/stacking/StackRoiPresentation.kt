package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.camera.Roi

enum class StackRoiAspect { SENSOR, SQUARE, FOUR_THREE, SIXTEEN_NINE }

enum class StackRoiApplyPhase { IDLE, APPLYING, APPLIED, FAILED }
data class StackRoiApplyState(val phase: StackRoiApplyPhase = StackRoiApplyPhase.IDLE, val reason: String = "")

data class StackRoiChoice(val aspect: StackRoiAspect, val centerX: Double, val centerY: Double)

data class StackRoiPanelUi(
    val revision: Long, val sensorWidth: Int, val sensorHeight: Int, val current: Roi,
    val hardwareBin: Int, val softwareBin: Int, val blockedReason: String?,
    val application: StackRoiApplyState
)

data class StackRoiPlan(
    val issue: String?, val maximum: Roi?, val workingBytes: Long, val budgetBytes: Long,
    val totalBytes: Long, val systemBudgetBytes: Long, val maximumWorkingBytes: Long?
)
