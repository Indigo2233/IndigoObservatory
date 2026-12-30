package com.indigo.mobileobservatory.sequence

data class SimpleExposureRow(
    val filterName: String?,
    val exposureSeconds: Double,
    val gain: Int,
    val offset: Int,
    val count: Int,
    val binX: Int = 1,
    val binY: Int = 1,
    val enabled: Boolean = true,
    val imageType: String = "LIGHT"
)

data class SimpleSequenceTarget(
    val name: String,
    val raHours: Double,
    val decDegrees: Double,
    val positionAngleDeg: Double = 0.0,
    val enabled: Boolean = true,
    val panelNumber: Int? = null,
    val panelRow: Int? = null,
    val panelColumn: Int? = null,
    val mosaicRows: Int? = null,
    val mosaicColumns: Int? = null,
    val overlapPercent: Int? = null,
    val mosaicPlanName: String? = null,
    val mosaicTraversal: String? = null,
    val mosaicStartCorner: String? = null,
    val mosaicCenterRaHours: Double? = null,
    val mosaicCenterDecDeg: Double? = null,
    val rows: List<SimpleExposureRow> = emptyList(),
    val loopExposures: Boolean = false,
    val loopCount: Int = 1
)

data class SimpleSequenceDraft(
    val title: String,
    val raHours: Double,
    val decDegrees: Double,
    val rows: List<SimpleExposureRow>,
    val positionAngleDeg: Double = 0.0,
    val coolToC: Double? = null,
    val slewBefore: Boolean = false,
    val centerBefore: Boolean = false,
    val guideBefore: Boolean = false,
    val autofocusBefore: Boolean = false,
    val rotateBefore: Boolean = false,
    val ditherEvery: Int? = null,
    val ditherPixels: Double = 3.0,
    val altitudeEndDeg: Double? = null,
    val endStopGuide: Boolean = false,
    val endWarm: Boolean = false,
    val endStopTracking: Boolean = false,
    val endGoHome: Boolean = false,
    val endCloseCover: Boolean = false,
    val targets: List<SimpleSequenceTarget> = emptyList(),
    val respectSiteHorizon: Boolean = false,
    val centerPolicy: SequenceCenterPolicy = SequenceCenterPolicy.LEGACY
) {
    companion object
}

data class SequenceSkyTarget(
    val name: String,
    val raHours: Double,
    val decDeg: Double,
    val positionAngleDeg: Double = 0.0
)
