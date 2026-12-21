package com.indigo.mobileobservatory.horizon

data class HorizonPoint(val azimuthDeg: Double, val altitudeDeg: Double)

enum class HorizonSource(val wireValue: String) {
    AR_SCAN("ar_scan"),
    IMPORTED_HRZ("imported_hrz"),
    MANUAL("manual");

    companion object {
        fun fromWire(value: String?): HorizonSource =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: AR_SCAN
    }
}

data class HorizonQuadrantMeans(
    val northDeg: Double,
    val eastDeg: Double,
    val southDeg: Double,
    val westDeg: Double
)

data class HorizonSummary(
    val minAltitudeDeg: Double,
    val maxAltitudeDeg: Double,
    val meanAltitudeDeg: Double,
    val skyClearFraction: Double,
    val maxObstructionAzimuthDeg: Double,
    val quadrants: HorizonQuadrantMeans
)

data class HorizonProfile(
    val id: String,
    val name: String,
    val points: List<HorizonPoint>,
    val source: HorizonSource = HorizonSource.AR_SCAN,
    val latitudeDeg: Double? = null,
    val longitudeDeg: Double? = null,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
    val northCalibrated: Boolean = false
)

data class HorizonImuAttitude(
    val rawYawDeg: Double,
    val pitchDeg: Double,
    val rollDeg: Double
)

data class NormalizedRidgePoint(val x: Float, val y: Float)

data class HorizonScanSample(
    val relativeAzimuthDeg: Double,
    val altitudeDeg: Double,
    val confidence: Double,
    val manual: Boolean = false
)

data class HorizonRidgeFrame(
    val ridgeNormalized: List<NormalizedRidgePoint>,
    val samples: List<HorizonScanSample>,
    val centerAltitudeDeg: Double,
    val contrastQuality: Double,
    val lowLight: Boolean,
    val signature: DoubleArray,
    val ridgeSignature: DoubleArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HorizonRidgeFrame) return false
        return ridgeNormalized == other.ridgeNormalized &&
            samples == other.samples &&
            centerAltitudeDeg == other.centerAltitudeDeg &&
            contrastQuality == other.contrastQuality &&
            lowLight == other.lowLight &&
            signature.contentEquals(other.signature) &&
            ridgeSignature.contentEquals(other.ridgeSignature)
    }

    override fun hashCode(): Int {
        var result = ridgeNormalized.hashCode()
        result = 31 * result + samples.hashCode()
        result = 31 * result + centerAltitudeDeg.hashCode()
        result = 31 * result + contrastQuality.hashCode()
        result = 31 * result + lowLight.hashCode()
        result = 31 * result + signature.contentHashCode()
        result = 31 * result + ridgeSignature.contentHashCode()
        return result
    }
}

data class LoopClosureMatch(
    val matched: Boolean,
    val correlation: Double,
    val shiftDeg: Double,
    val measuredLoopDeg: Double,
    val scaleFactor: Double
)

data class HorizonScanFinalizeResult(
    val points: List<HorizonPoint>,
    val coverageFraction: Double,
    val scaleFactor: Double,
    val loopDriftDeg: Double,
    val summary: HorizonSummary
)

data class HorizonNorthCalibrationResult(
    val deltaDeg: Double,
    val points: List<HorizonPoint>
)

data class TargetClearWindow(
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val durationMinutes: Long,
    val startAzimuthDeg: Double,
    val endAzimuthDeg: Double,
    val peakAltitudeDeg: Double
)

data class TargetHorizonVisibility(
    val currentAltitudeDeg: Double,
    val currentAzimuthDeg: Double,
    val currentHorizonDeg: Double,
    val currentClearanceDeg: Double,
    val isVisibleNow: Boolean,
    val isObstructedNow: Boolean,
    val peakAltitudeDeg: Double,
    val peakEpochMillis: Long,
    val peakClearanceDeg: Double,
    val totalVisibleMinutes: Long,
    val windows: List<TargetClearWindow>
)

data class HorizonRankedTarget(
    val id: String,
    val altitudeDeg: Double,
    val azimuthDeg: Double,
    val horizonAltitudeDeg: Double,
    val clearanceDeg: Double,
    val isVisibleNow: Boolean,
    val isObstructedNow: Boolean,
    val nextWindowStartMillis: Long?,
    val nextWindowEndMillis: Long?,
    val totalVisibleMinutes: Long
)

data class ParsedHrzResult(
    val points: List<HorizonPoint>,
    val nameHint: String?,
    val warnings: List<String>,
    val northCalibrated: Boolean? = null
)
