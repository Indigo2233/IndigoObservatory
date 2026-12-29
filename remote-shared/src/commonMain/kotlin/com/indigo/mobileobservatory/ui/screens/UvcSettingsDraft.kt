package com.indigo.mobileobservatory.ui.screens

enum class UvcExposureMode { KEEP, MANUAL, AUTO }

enum class UvcLongExposure(val requestedUs: Long?) {
    OFF(null), HALF_SECOND(500_000L), ONE_SECOND(1_000_000L)
}

/** A draft belongs to one attachment. Blank fields request no change. USB validation stays native. */
data class UvcDiagnosticDraft(
    val modeId: String = "",
    val ae: UvcExposureMode = UvcExposureMode.KEEP,
    val exposure: String = "",
    val gain: String = "",
    val trial: UvcLongExposure = UvcLongExposure.OFF
) {
    // Keep trial requests separate from the editable value so leaving a trial restores the original draft.
    val experimental get() = ae == UvcExposureMode.MANUAL && trial != UvcLongExposure.OFF
    val exposureUs get() = when {
        ae != UvcExposureMode.MANUAL -> null
        experimental -> trial.requestedUs
        else -> exposure.toLongOrNull()?.takeIf { it > 0 }
    }
    val nativeGain get() = gain.toIntOrNull()?.takeIf { ae == UvcExposureMode.MANUAL && it >= 0 }
    val exposureError get() = ae == UvcExposureMode.MANUAL && exposure.isNotBlank() && exposureUs == null
    val gainError get() = ae == UvcExposureMode.MANUAL && gain.isNotBlank() && nativeGain == null
    fun withExposureMode(mode: UvcExposureMode) = copy(
        ae = mode, trial = if (mode == UvcExposureMode.MANUAL) trial else UvcLongExposure.OFF
    )
    fun valid(modes: List<Pair<String, String>>) = !exposureError && !gainError &&
        (trial == UvcLongExposure.OFF || experimental) &&
        (modeId.isEmpty() || modes.any { it.first == modeId })
}
