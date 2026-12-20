package com.indigo.mobileobservatory.solar

import com.indigo.mobileobservatory.mount.MountDirection

enum class SolarScanDirection {
    A_TO_B,
    B_TO_A,
    UNKNOWN;

    fun next(): SolarScanDirection =
        if (this == A_TO_B) B_TO_A else A_TO_B

    /** Alternating directions are normalized before they enter a result. */
    val flipVertical: Boolean get() = this == B_TO_A
}

enum class SolarScanPhase {
    IDLE,
    PREFLIGHT,
    ANALYZING,
    MOVING_TO_START,
    RECORDING,
    SETTLING,
    RECONSTRUCTING,
    COMMITTING,
    COMPLETED,
    STOPPING,
    CANCELLED,
    FAILED
}

enum class SolarSlitMode { OFF, MONITOR, AUTO }

enum class SolarSlitStatus {
    REFERENCE, PROBING, CALIBRATED, MONITORING, IN_DEADBAND, CORRECTED, FINAL,
    INSUFFICIENT, CLIPPED, LOW_SIGNAL, UNSTABLE, RESPONSE_UNCERTAIN, RETURN_UNCONFIRMED, TRACK_LOST, LIMIT, NO_IMPROVEMENT
}

/** Mode during capture. A downgrade at leg N takes effect after that leg (0 means before the first capture). */
data class SolarSlitModeRecord(
    val requested: SolarSlitMode = SolarSlitMode.OFF,
    val effective: SolarSlitMode? = requested,
    val downgradedAtLeg: Int? = null,
    val downgradeReason: SolarSlitStatus? = null
) {
    companion object
}

/** Offset is measured minus reference in sensor pixels. Positive mount travel means north. */
data class SolarSlitReport(
    val leg: Int,
    val direction: SolarScanDirection,
    val status: SolarSlitStatus,
    val offsetPx: Double? = null,
    val samples: Int = 0,
    val northArcsec: Double? = null,
    val referencePx: List<Double?> = emptyList(),
    val measuredPx: List<Double?> = emptyList(),
    val sourceName: String? = null
) {
    companion object
}

data class SolarTrialUi(
    val direction: MountDirection,
    val motionMs: Long,
    val leftMargin: Int,
    val rightMargin: Int
)

/** Status supplied by the Host. No pairing or slit feedback is recomputed on clients. */
data class SolarTrialDetails(
    val canSolarSweep: Boolean = false,
    val trials: List<SolarTrialUi> = emptyList(),
    val slitTracking: SolarSlitModeRecord? = null,
    val slitHistory: List<SolarSlitReport> = emptyList(),
    val paired: Boolean = false,
    val appTimedSweep: Boolean = false,
    val appTimedRepeat: Boolean = false,
    val slitModeBlocksRepeat: Boolean = false,
    val returnExceedsTime: Boolean = false,
    val pairOffsetWestArcsec: Double? = null,
    val pairOffsetNorthArcsec: Double? = null,
    val hasRequiredDispersion: Boolean = false
)
