package com.indigo.mobileobservatory.ui.model

/** A spectral-line ROI returned by the Host's Rust-backed solar finder. */
data class ObservatorySolarRoiUi(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

/** Capture-preview copy of the Host virtual observation state. */
data class ObservatoryVirtualObservationUi(
    val active: Boolean = false,
    val busy: Boolean = false,
    val eastDeg: Double = 0.0,
    val upDeg: Double = 0.0,
    val starsVisible: Boolean = true,
    val failedSolvesRemaining: Int = 0,
    val decBacklashMs: Int = 1800,
    val hasDetailedTelemetry: Boolean = false,
    val message: String? = null
)

/** Virtual-observation commands shared by native and remote capture menus. */
interface ObservatoryVirtualObservationActions {
    fun startVirtualObservation() {}
    fun stopVirtualObservation() {}
    fun setVirtualPoleError(eastDeg: Double, upDeg: Double) {}
    fun adjustVirtualPole(eastDeg: Double, upDeg: Double) {}
    fun setVirtualStarsVisible(visible: Boolean) {}
    fun queueVirtualFailedSolve() {}
    fun setVirtualDecBacklash(milliseconds: Int) {}
}

/** Preview-tool actions that belong to capture. Host remains authoritative. */
interface ObservatoryCapturePreviewActions : ObservatoryVirtualObservationActions {
    /** Null lets a host adapter fall back to camera state; remote values come from Host. */
    fun solarRoiAvailable(): Boolean? = null
    fun recommendSolarRoi(onResult: (ObservatorySolarRoiUi?, String?) -> Unit) {}
    fun virtualObservation(): ObservatoryVirtualObservationUi? = null
}
