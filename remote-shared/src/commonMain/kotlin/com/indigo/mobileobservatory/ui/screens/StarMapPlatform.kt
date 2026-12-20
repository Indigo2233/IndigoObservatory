package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.staticCompositionLocalOf
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.astro.OpticsPrefReader
import com.indigo.mobileobservatory.astro.SensorSpec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi
import kotlin.math.abs

/** A browse-camera sample. It never represents measured telescope pointing. */
data class StarMapOrientationSample(
    val azimuthDeg: Double,
    val altitudeDeg: Double,
    val utcMillis: Long
)

/**
 * Optional connected-camera geometry supplied by the session adapter. Missing
 * sensors stay absent; catalog presets remain selectable for local planning.
 */
data class StarMapConnectedOptics(
    val primarySensor: SensorSpec? = null,
    val secondarySensor: SensorSpec? = null
)

/**
 * Resolve real connected-camera geometry from session state. A solve hint
 * supplies measured pixel pitch; otherwise only an exact catalog match by
 * actual frame size is accepted. Missing geometry stays absent.
 */
fun StarMapConnectedOptics.withSessionGeometry(
    camera: ObservatoryCameraUi,
    solveHints: ObservatorySolveHintsUi?,
    connectedLabel: String
): StarMapConnectedOptics =
    copy(
        primarySensor = primarySensor ?: resolvedPrimarySensor(
            camera,
            solveHints,
            connectedLabel
        )
    )

fun ObservatorySessionUi.starMapConnectedOptics(
    connectedLabel: String
): StarMapConnectedOptics =
    StarMapConnectedOptics().withSessionGeometry(camera, plateSolve.hints, connectedLabel)

private fun resolvedPrimarySensor(
    camera: ObservatoryCameraUi,
    solveHints: ObservatorySolveHintsUi?,
    connectedLabel: String
): SensorSpec? {
    if (!camera.connected) return null
    val hintPixel = solveHints?.pixelSizeUm?.takeIf { it.isFinite() && it > 0.0 }
    val hintWidth = solveHints?.width ?: 0
    val hintHeight = solveHints?.height ?: 0
    val hintInstrument = solveHints?.instrumentName?.trim().orEmpty()
    val cameraNames = listOfNotNull(camera.name, camera.sensorName)
        .map { it.trim() }
        .filter(String::isNotEmpty)
    val instrumentMatches = hintInstrument.isEmpty() || cameraNames.isEmpty() ||
        cameraNames.any { it.equals(hintInstrument, ignoreCase = true) }
    val frameMatches = when {
        camera.imagingWidth > 0 && camera.imagingHeight > 0 ->
            hintWidth == camera.imagingWidth && hintHeight == camera.imagingHeight
        camera.roi.width > 0 && camera.roi.height > 0 ->
            hintWidth == camera.roi.width && hintHeight == camera.roi.height
        camera.sensorWidth > 0 && camera.sensorHeight > 0 ->
            (hintWidth == camera.sensorWidth && hintHeight == camera.sensorHeight) ||
                (hintWidth == camera.sensorHeight && hintHeight == camera.sensorWidth)
        else -> false
    }
    if (hintPixel != null && hintWidth > 0 && hintHeight > 0 &&
        instrumentMatches && frameMatches
    ) {
        val binning = (solveHints?.binning ?: 1).coerceAtLeast(1)
        val effectivePixel = hintPixel * binning
        if (effectivePixel.isFinite() && effectivePixel > 0.0) {
            return SensorSpec(
                OpticsEquipment.CONNECTED_SENSOR_ID,
                connectedLabel,
                effectivePixel,
                hintWidth,
                hintHeight
            )
        }
    }
    val binning = camera.binning.coerceAtLeast(1)
    val width = camera.imagingWidth.takeIf { it > 0 }
        ?: camera.roi.width.takeIf { it > 0 }
        ?: camera.sensorWidth.takeIf { binning == 1 && it > 0 }
        ?: 0
    val height = camera.imagingHeight.takeIf { it > 0 }
        ?: camera.roi.height.takeIf { it > 0 }
        ?: camera.sensorHeight.takeIf { binning == 1 && it > 0 }
        ?: 0
    if (width <= 0 || height <= 0) return null
    val matched = OpticsEquipment.matchCatalogSensor(camera.sensorWidth, camera.sensorHeight)
        ?: matchCatalogSensorByName(camera.sensorName)
        ?: return null
    return SensorSpec(
        OpticsEquipment.CONNECTED_SENSOR_ID,
        connectedLabel,
        matched.pixelSizeUm * binning,
        width,
        height
    )
}

private fun matchCatalogSensorByName(reportedName: String?): SensorSpec? {
    val normalized = reportedName
        ?.uppercase()
        ?.filter { it.isLetterOrDigit() }
        ?.takeIf { it.length >= 5 }
        ?: return null
    val matches = OpticsEquipment.catalogPresets().filter { sensor ->
        sensor.name.uppercase()
            .split(' ', '(', ')', '×')
            .any { token -> token.length >= 5 && normalized.contains(token) }
    }
    return matches.singleOrNull()
}

/**
 * Client-local precision tolerance preference adapter. Keys and one-time
 * migration match the native star map, while storage stays on this client.
 */
object StarMapPrecisionTolerance {
    const val PREFS_TOLERANCE_ARCMIN = "star_map_precision_tolerance_arcmin"
    const val PREFS_ONE_ARCMIN_DEFAULT = "star_map_precision_one_arcmin_default_applied"
    const val DEFAULT_ARCMIN = 1.0
    const val MIN_TOLERANCE_ARCMIN = 1.0
    const val MAX_TOLERANCE_ARCMIN = 30.0
    private const val PREVIOUS_DEFAULT_ARCMIN = 6.0

    fun initialText(platform: StarMapPlatform): String {
        val defaultApplied =
            platform.getPreference(PREFS_ONE_ARCMIN_DEFAULT) == "true"
        val stored = platform.getPreference(PREFS_TOLERANCE_ARCMIN)
            ?.toDoubleOrNull()
            ?.takeIf(Double::isFinite)
            ?: DEFAULT_ARCMIN
        val initial = if (!defaultApplied && stored == PREVIOUS_DEFAULT_ARCMIN) {
            DEFAULT_ARCMIN
        } else {
            clamp(stored)
        }
        if (!defaultApplied) {
            platform.putPreference(PREFS_ONE_ARCMIN_DEFAULT, "true")
            platform.putPreference(PREFS_TOLERANCE_ARCMIN, format(initial))
        }
        return format(initial)
    }

    fun update(platform: StarMapPlatform, raw: String): String {
        val filtered = raw.filter { it.isDigit() || it == '.' }
        filtered.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { platform.putPreference(PREFS_TOLERANCE_ARCMIN, format(clamp(it))) }
        return filtered
    }

    fun clamp(value: Double): Double =
        value.coerceIn(MIN_TOLERANCE_ARCMIN, MAX_TOLERANCE_ARCMIN)

    fun format(value: Double): String {
        val normalized = if (value == 0.0) 0.0 else value
        return if (abs(normalized - normalized.toLong()) < 1e-6) {
            normalized.toLong().toString()
        } else {
            normalized.toString()
        }
    }

    fun currentArcmin(text: String): Double =
        clamp(text.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_ARCMIN)
}

/**
 * Platform services used by the shared star map. Optional capabilities stay
 * false until a platform supplies a real implementation.
 */
interface StarMapPlatform {
    val supportsOrientationSensor: Boolean
    val supportsOnlineSurvey: Boolean
    val supportsImageryCache: Boolean

    fun nowEpochMillis(): Long
    fun getPreference(key: String): String? = null
    fun putPreference(key: String, value: String?) {}

    fun initialOnlineSurveyEnabled(): Boolean = false
    fun setOnlineSurveyEnabled(enabled: Boolean) {}
    fun imageryCacheBytes(): Long = 0L
    fun clearImageryCache() {}

    fun startOrientationFollow(
        latitudeDeg: Double?,
        longitudeDeg: Double?,
        onSample: (StarMapOrientationSample) -> Unit
    ): Boolean = false

    fun stopOrientationFollow() {}
}

val LocalStarMapPlatform = staticCompositionLocalOf<StarMapPlatform?> { null }

expect fun createStarMapPlatform(): StarMapPlatform
expect fun formatStarMapTime(epochMillis: Long): String
expect fun parseStarMapTime(text: String): Long?

/** Client-local preference adapter used by the shared optics configuration. */
class StarMapPlatformPrefReader(private val platform: StarMapPlatform) : OpticsPrefReader {
    override fun getString(key: String, default: String?): String? =
        platform.getPreference(key) ?: default

    override fun getBoolean(key: String, default: Boolean): Boolean =
        when (platform.getPreference(key)) {
            "true" -> true
            "false" -> false
            else -> default
        }

    override fun getFloat(key: String, default: Float): Float =
        platform.getPreference(key)?.toFloatOrNull() ?: default

    override fun contains(key: String): Boolean = platform.getPreference(key) != null

    fun getInt(key: String, default: Int): Int =
        platform.getPreference(key)?.toIntOrNull() ?: default
}

fun formatStarMapCacheSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val kib = safe / 1024.0
    if (kib < 1024.0) return formatDecimal(kib, 1) + " KB"
    return formatDecimal(kib / 1024.0, 1) + " MB"
}
