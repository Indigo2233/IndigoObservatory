package com.indigo.mobileobservatory.solar

data class SolarScanCoverageReport(
    val firstContactFraction: Double,
    val lastContactFraction: Double,
    val startBlankArcsec: Double,
    val endBlankArcsec: Double,
    val completeDiskCovered: Boolean,
    val accelerationOverlapsDisk: Boolean,
    val decelerationOverlapsDisk: Boolean,
    val stableCoverageFraction: Double
)

enum class SolarHistoryAction { TRASH, RESTORE, DELETE }

data class SolarRunUi(
    val id: String,
    val batchId: String?,
    val title: String,
    val date: String,
    val legs: List<SolarLegUi>,
    val warnings: List<String> = emptyList()
)

data class SolarLegUi(
    val number: Int,
    val recordingFrames: Int,
    val coverage: SolarScanCoverageReport? = null,
    val slitTracking: SolarSlitModeRecord = SolarSlitModeRecord(),
    val slitReports: List<SolarSlitReport> = emptyList(),
    val files: List<SolarProductFileUi> = emptyList()
)
