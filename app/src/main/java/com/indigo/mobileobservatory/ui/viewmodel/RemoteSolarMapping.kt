package com.indigo.mobileobservatory.ui.viewmodel

import com.indigo.mobileobservatory.solar.fromJson
import com.indigo.mobileobservatory.mount.MountDirection
import com.indigo.mobileobservatory.mount.SolarSweepControl
import com.indigo.mobileobservatory.remote.RemoteClientState
import com.indigo.mobileobservatory.solar.SolarScanDirection
import com.indigo.mobileobservatory.solar.SolarScanPhase
import com.indigo.mobileobservatory.solar.SolarSlitMode
import com.indigo.mobileobservatory.solar.SolarSlitModeRecord
import com.indigo.mobileobservatory.solar.SolarSlitReport
import com.indigo.mobileobservatory.solar.SolarSlitStatus
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class SolarTrialSummary(
    val direction: MountDirection,
    val motionMs: Long,
    val leftMargin: Int,
    val rightMargin: Int,
    val weakFrames: Int,
    val sweepControl: SolarSweepControl
)

internal data class SolarHardwareViewState(
    val hardwareActive: Boolean = false,
    val manualTrialPreparing: Boolean = false,
    val manualTrialRecording: Boolean = false,
    val trialMoving: Boolean = false,
    val mountTesting: Boolean = false,
    val busy: Boolean = false,
    val phase: SolarScanPhase = SolarScanPhase.IDLE,
    val progress: Float = 0f,
    val currentLeg: Int = 0,
    val totalLegs: Int = 0,
    val completedLegs: Int = 0,
    val currentDirection: SolarScanDirection? = null,
    val appTimedSweep: Boolean = false,
    val slitMode: SolarSlitMode = SolarSlitMode.OFF,
    val slitTracking: SolarSlitModeRecord? = null,
    val slitHistory: List<SolarSlitReport> = emptyList(),
    val message: String? = null,
    val lastManualTrialFile: File? = null,
    val lastManualTrialFileId: String? = null,
    val lastManualTrialName: String? = null,
    val lastManualTrialSize: Long = 0L,
    val lastManualTrialModifiedMs: Long = 0L,
    val trials: List<SolarTrialSummary> = emptyList(),
    val paired: Boolean = false,
    val appTimedRepeat: Boolean = false,
    val slitModeBlocksRepeat: Boolean = false,
    val returnExceedsTime: Boolean = false,
    val pairOffsetWestArcsec: Double? = null,
    val pairOffsetNorthArcsec: Double? = null,
    val weakFrames: Int = 0,
    val hasRequiredDispersion: Boolean = false,
    val hasRuns: Boolean = false
)

internal fun SolarScanUiState.toSolarHardwareViewState(
    trials: List<SolarCapturedSweep>
): SolarHardwareViewState {
    val pairOffset = if (trials.size == 2) trials[0].motion.pairOffset(trials[1].motion) else null
    val paired = pairOffset != null && trials[0].motion.pairsWith(trials[1].motion)
    val appTimedRepeat = paired && trials.first().sweepControl == SolarSweepControl.APP
    val returnExceedsTime = paired && slitMode != SolarSlitMode.AUTO &&
        (!trials[0].motion.canReturnTo(trials[1].motion) ||
            !trials[1].motion.canReturnTo(trials[0].motion))
    return SolarHardwareViewState(
        hardwareActive = hardwareActive,
        manualTrialPreparing = manualTrialPreparing,
        manualTrialRecording = manualTrialRecording,
        trialMoving = trialMoving,
        mountTesting = mountTesting,
        busy = busy,
        phase = phase,
        progress = progress,
        currentLeg = currentLeg,
        totalLegs = totalLegs,
        completedLegs = completedLegs,
        currentDirection = currentDirection,
        appTimedSweep = appTimedSweep,
        slitMode = slitMode,
        slitTracking = slitTracking,
        slitHistory = slitHistory,
        message = message,
        lastManualTrialFile = lastManualTrialFile,
        trials = trials.map { trial ->
            SolarTrialSummary(
                direction = trial.motion.direction,
                motionMs = trial.motion.motionMs,
                leftMargin = trial.coverage.leftMargin,
                rightMargin = trial.coverage.rightMargin,
                weakFrames = trial.coverage.weakFrames,
                sweepControl = trial.sweepControl
            )
        },
        paired = paired,
        appTimedRepeat = appTimedRepeat,
        slitModeBlocksRepeat = appTimedRepeat && slitMode == SolarSlitMode.AUTO,
        returnExceedsTime = returnExceedsTime,
        pairOffsetWestArcsec = pairOffset?.west,
        pairOffsetNorthArcsec = pairOffset?.north,
        weakFrames = trials.sumOf { it.coverage.weakFrames },
        hasRequiredDispersion = reconstructionSettings.hasRequiredDispersion,
        hasRuns = runs.isNotEmpty()
    )
}

internal fun remoteSolarHardwareState(remote: RemoteClientState): SolarHardwareViewState {
    val scan = remote.host.solarScan
    val slitHistory = scan.slitHistoryJson?.let { raw ->
        runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { SolarSlitReport.fromJson(it) }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }.orEmpty()
    val slitTracking = scan.slitTrackingJson?.let { raw ->
        runCatching { solarSlitTrackingFromJson(JSONObject(raw)) }.getOrNull()
    }
    val trials = scan.trials.mapNotNull { trial ->
        val direction = MountDirection.entries.firstOrNull {
            it.name.equals(trial.direction, ignoreCase = true)
        } ?: return@mapNotNull null
        val sweepControl = SolarSweepControl.entries.firstOrNull {
            it.name.equals(trial.sweepControl, ignoreCase = true)
        } ?: SolarSweepControl.APP
        SolarTrialSummary(
            direction = direction,
            motionMs = trial.motionMs.coerceAtLeast(0L),
            leftMargin = trial.leftMargin,
            rightMargin = trial.rightMargin,
            weakFrames = trial.weakFrames.coerceAtLeast(0),
            sweepControl = sweepControl
        )
    }
    return SolarHardwareViewState(
        hardwareActive = scan.hardwareActive,
        manualTrialPreparing = scan.manualTrialPreparing,
        manualTrialRecording = scan.manualTrialRecording,
        trialMoving = scan.trialMoving,
        mountTesting = scan.mountTesting,
        busy = scan.busy,
        phase = SolarScanPhase.entries.firstOrNull { it.name == scan.phase } ?: SolarScanPhase.IDLE,
        progress = scan.progress.coerceIn(0f, 1f),
        currentLeg = scan.currentLeg.coerceAtLeast(0),
        totalLegs = scan.totalLegs.coerceAtLeast(0),
        completedLegs = scan.completedLegs.coerceAtLeast(0),
        currentDirection = SolarScanDirection.entries.firstOrNull { it.name == scan.currentDirection },
        appTimedSweep = scan.appTimedSweep,
        slitMode = SolarSlitMode.entries.firstOrNull { it.name == scan.slitMode } ?: SolarSlitMode.OFF,
        slitTracking = slitTracking,
        slitHistory = slitHistory,
        message = scan.message,
        lastManualTrialFileId = scan.lastManualTrialFileId,
        lastManualTrialName = scan.lastManualTrialName,
        lastManualTrialSize = scan.lastManualTrialSize,
        lastManualTrialModifiedMs = scan.lastManualTrialModifiedMs,
        trials = trials,
        paired = scan.paired,
        appTimedRepeat = scan.appTimedRepeat,
        slitModeBlocksRepeat = scan.slitModeBlocksRepeat,
        returnExceedsTime = scan.returnExceedsTime,
        pairOffsetWestArcsec = scan.pairOffsetWestArcsec,
        pairOffsetNorthArcsec = scan.pairOffsetNorthArcsec,
        weakFrames = scan.weakFrames,
        hasRequiredDispersion = scan.hasRequiredDispersion,
        hasRuns = scan.hasRuns
    )
}

internal fun SolarSlitModeRecord.toRemoteJson(): JSONObject = JSONObject()
    .put("requested", requested.name)
    .put("effective", effective?.name ?: JSONObject.NULL)
    .put("downgradedAtLeg", downgradedAtLeg ?: JSONObject.NULL)
    .put("downgradeReason", downgradeReason?.name ?: JSONObject.NULL)

internal fun solarSlitTrackingFromJson(obj: JSONObject): SolarSlitModeRecord? {
    val requested = SolarSlitMode.entries.firstOrNull { it.name == obj.optString("requested") }
        ?: return null
    val effective = SolarSlitMode.entries.firstOrNull { it.name == obj.optString("effective") }
    val downgradedAtLeg = obj.optInt("downgradedAtLeg", -1).takeIf { it >= 0 }
    val downgradeReason = SolarSlitStatus.entries.firstOrNull {
        it.name == obj.optString("downgradeReason")
    }
    return SolarSlitModeRecord(requested, effective, downgradedAtLeg, downgradeReason)
}
