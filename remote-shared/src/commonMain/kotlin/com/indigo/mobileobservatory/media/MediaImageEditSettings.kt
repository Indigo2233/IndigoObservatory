package com.indigo.mobileobservatory.media

/**
 * Shared edit parameters displayed by the three-client media editor.
 * Pixel preparation, rendering, and export remain in platform adapters.
 */
data class MediaImageEditSettings(
    val lp700: Boolean = false,
    val redGain: Float = 1f,
    val greenGain: Float = 1f,
    val blueGain: Float = 1f,
    val blackPoint: Float = 0f,
    val whitePoint: Float = 1f,
    val gamma: Float = 1f,
    val exposureStops: Float = 0f
)

enum class MediaImageExportFormat(val extension: String) {
    JPG("jpg"),
    PNG("png"),
    FIT("fit")
}
