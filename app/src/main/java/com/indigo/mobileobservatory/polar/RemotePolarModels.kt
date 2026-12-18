package com.indigo.mobileobservatory.polar

import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import java.io.File

data class RemotePolarSolveRequest(
    val exposureUs: Float,
    val focalLengthMm: Double,
    val pixelSizeUm: Double,
    val searchRadiusDeg: Double,
    val blindFallback: Boolean,
    val useMountHint: Boolean
)

/** Client-facing result of one Host-side capture, plate solve and preview encode. */
data class RemotePolarSolveOutcome(
    val result: PlateSolveResult,
    val capturedAtUtcMs: Long,
    val previewFile: File?
)

/** Host-side result retained until the preview file is registered for download. */
internal data class HostPolarSolveOutcome(
    val result: PlateSolveResult,
    val capturedAtUtcMs: Long,
    val previewFile: File? = null,
    val previewWidth: Int = 0,
    val previewHeight: Int = 0,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val wcsHeader: Map<String, String> = emptyMap()
)
