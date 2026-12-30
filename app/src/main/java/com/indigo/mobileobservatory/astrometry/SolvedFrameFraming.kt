package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.FovSkyAnchor
import com.indigo.mobileobservatory.astro.OpticsTrainConfig
import com.indigo.mobileobservatory.astro.PointingOpticsConfiguration
import com.indigo.mobileobservatory.astro.SensorSpec
import java.time.Instant
import kotlin.math.round

enum class SolvedFramingSource { CURRENT_FRAME, OFFLINE_IMAGE, AUXILIARY }

/** A photographic footprint. It has no authority to report live pointing or target arrival. */
data class SolvedFrameFraming(
    val anchor: FovSkyAnchor,
    val field: FovComputation,
    val positionAngleDeg: Double,
    val exposureStartedAt: Instant?,
    val cameraName: String,
    val sensor: SensorSpec?,
    val focalLengthMm: Double?,
    val source: SolvedFramingSource = SolvedFramingSource.CURRENT_FRAME
) {
    fun updatedPrimaryOptics(configuration: PointingOpticsConfiguration): PointingOpticsConfiguration? {
        if (source == SolvedFramingSource.AUXILIARY) return null
        val camera = sensor ?: return null
        val focal = focalLengthMm ?: return null
        val existing = configuration.cameras.firstOrNull { it.copy(id = "") == camera }
        val selectedCamera = existing ?: camera.copy(id = generateSequence(1) { it + 1 }
            .map { "solve_frame_$it" }.first { id -> configuration.cameras.none { it.id == id } })
        val primary: OpticsTrainConfig = configuration.primary.copy(
            mode = FovInstrumentMode.SENSOR,
            telescopeId = "scope_custom".takeIf { id -> configuration.telescopes.any { it.id == id } }
                ?: configuration.primary.telescopeId,
            sensorId = selectedCamera.id,
            customTelescopeFl = focal.toString(),
            telescopeFocalLengthOverrideMm = focal
        )
        if (primary == configuration.primary && existing != null) return configuration
        return configuration.copy(
            primary = primary,
            cameras = if (existing == null) configuration.cameras + selectedCamera else configuration.cameras,
            confirmedTrains = configuration.confirmedTrains - primary.id
        )
    }

    companion object {
        internal fun fromSolveResult(
            result: PlateSolveResult,
            hints: FitsSolveHints,
            cameraLabel: String,
            source: SolvedFramingSource = SolvedFramingSource.CURRENT_FRAME
        ): SolvedFrameFraming? {
            if (!result.success) return null
            val wcs = result.imageWcs
            // Prefer the full WCS footprint, including an off-centre reference pixel.
            // The reported FOV is a safe fallback for a solver result without WCS geometry.
            val footprint = wcs?.let { runCatching { it.centeredFootprint() }.getOrNull() }
            val widthDeg = footprint?.widthDeg ?: result.fovWidthDeg
            val heightDeg = footprint?.heightDeg ?: result.fovHeightDeg
            val centerRaDeg = footprint?.center?.raDeg ?: result.raDeg
            val centerDecDeg = footprint?.center?.decDeg ?: result.decDeg
            if (widthDeg == null || heightDeg == null || widthDeg <= 0.0 || heightDeg <= 0.0 ||
                centerRaDeg == null || centerDecDeg == null || !centerRaDeg.isFinite() ||
                !centerDecDeg.isFinite() || centerDecDeg !in -90.0..90.0) return null
            val pitch = hints.pixelSizeUm?.times(hints.binning)?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { round(it * 10_000) / 10_000 }?.takeIf { it.isFinite() && it > 0.0 }
            val focal = PlateSolveOptics.impliedFocalLengthMm(hints.pixelSizeUm, result.arcsecPerPixel, hints.binning)
                ?.takeIf { it.isFinite() && it > 0.0 }
            val camera = hints.instrumentName ?: cameraLabel
            val imageWidth = wcs?.width ?: hints.width
            val imageHeight = wcs?.height ?: hints.height
            val sensor = pitch?.takeIf { imageWidth > 0 && imageHeight > 0 }
                ?.let { SensorSpec("", camera, it, imageWidth, imageHeight) }
            return SolvedFrameFraming(
                FovSkyAnchor(centerRaDeg / 15.0, centerDecDeg, "J2000"),
                FovComputation(FovInstrumentMode.SENSOR, rectWidthDeg = widthDeg, rectHeightDeg = heightDeg),
                footprint?.positionAngleDeg ?: result.rotationDeg ?: 0.0,
                hints.exposureStartedAt, camera, sensor, focal, source
            )
        }
    }
}
