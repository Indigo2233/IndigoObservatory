package com.indigo.mobileobservatory.planet

import com.indigo.mobileobservatory.camera.Roi

enum class PlanetTrackingMode { OFF, SOFTWARE, CONTINUOUS }

enum class PlanetPhase { OFF, SEARCH, TOO_LARGE, SOFTWARE, ARM, CALIBRATING, READY, FAILED }

/** Already computed by the camera host. All coordinates are relative to the current sensor readout. */
data class PlanetPanelState(
    val mode: PlanetTrackingMode,
    val phase: PlanetPhase,
    val fraction: Double,
    val detectionIntervalMs: Int,
    val width: Int,
    val height: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val crop: Roi?,
    val targetX: Double?,
    val targetY: Double?,
    val detail: String,
    val mountAvailable: Boolean,
    val hasFreshMountTarget: Boolean,
    val axis: String?,
    val step: Int,
    val corrections: Int,
    val beforePx: Double?,
    val afterPx: Double?
)
