@file:JvmName("AndroidPlanetPanelMapping")

package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.planet.PlanetFraming
import com.indigo.mobileobservatory.planet.PlanetPanelState
import com.indigo.mobileobservatory.ui.viewmodel.PlanetCaptureUi

internal fun PlanetCaptureUi.panelState(mountAvailable: Boolean): PlanetPanelState {
    val size = if (width > 0 && height > 0) PlanetFraming.size(width, height, fraction, outputBin) else null
    return PlanetPanelState(
        mode = mode, phase = phase, fraction = fraction, detectionIntervalMs = detectionIntervalMs,
        width = width, height = height,
        outputWidth = (size?.width ?: 0) / outputBin, outputHeight = (size?.height ?: 0) / outputBin,
        crop = crop, targetX = target?.x, targetY = target?.y,
        detail = detail, mountAvailable = mountAvailable, hasFreshMountTarget = hasFreshMountTarget,
        axis = diagnostics.axis?.name, step = diagnostics.step, corrections = diagnostics.corrections,
        beforePx = diagnostics.beforePx, afterPx = diagnostics.afterPx
    )
}
