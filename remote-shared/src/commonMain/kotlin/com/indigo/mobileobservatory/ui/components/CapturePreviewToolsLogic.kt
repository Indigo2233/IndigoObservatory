package com.indigo.mobileobservatory.ui.components

/** Why the Host spectral-line ROI command cannot run now. */
enum class SolarRoiIssue { BUSY, PAUSED, NOT_MONO, AUTO_EXPOSURE }

/** Host reports a science live view and ROI only for the active controller. */
fun solarRoiAvailable(
    canControl: Boolean,
    connected: Boolean,
    supportsRoi: Boolean,
    solarScan: Boolean,
    pixelFormat: String
): Boolean = canControl && connected && supportsRoi && solarScan && roiFormatCanSpectrum(pixelFormat)

fun solarRoiIssue(
    canControl: Boolean,
    recordingActive: Boolean,
    recordingFinalizing: Boolean,
    roiApplying: Boolean,
    previewPaused: Boolean,
    pixelFormat: String,
    autoExposureMode: String
): SolarRoiIssue? = when {
    !canControl || recordingActive || recordingFinalizing || roiApplying -> SolarRoiIssue.BUSY
    previewPaused -> SolarRoiIssue.PAUSED
    !roiNeedsMono(pixelFormat) -> SolarRoiIssue.NOT_MONO
    !autoExposureMode.equals("OFF", ignoreCase = true) -> SolarRoiIssue.AUTO_EXPOSURE
    else -> null
}

private fun roiNeedsMono(pixelFormat: String): Boolean {
    val normalized = pixelFormat.trim().uppercase()
    if (normalized.isEmpty()) return false
    if (normalized.startsWith("RGB") || normalized.contains("BAYER")) return false
    if (normalized.contains("MONO")) return true
    return normalized.startsWith("RAW16") || normalized.startsWith("RAW12") || normalized.startsWith("RAW10")
}

private fun roiFormatCanSpectrum(pixelFormat: String): Boolean {
    val normalized = pixelFormat.trim().uppercase()
    return normalized.isNotEmpty() && !normalized.startsWith("RGB")
}
