package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.planet.PlanetPanelState
import com.indigo.mobileobservatory.planet.PlanetPhase
import com.indigo.mobileobservatory.planet.PlanetTrackingMode
import kotlinx.serialization.json.JsonObject

internal fun parsePlanetPanel(raw: JsonObject?): PlanetPanelState? {
    raw ?: return null
    val diagnostics = raw.obj("diagnostics")
    val crop = raw.obj("crop")?.let {
        Roi(it.integer("x") ?: 0, it.integer("y") ?: 0,
            it.integer("width") ?: 0, it.integer("height") ?: 0)
    }?.takeIf { it.width > 0 && it.height > 0 }
    val bin = raw.integer("outputBin")?.coerceAtLeast(1) ?: 1
    val target = raw.obj("target")
    return PlanetPanelState(
        mode = PlanetTrackingMode.entries.firstOrNull { it.name == raw.str("mode") } ?: return null,
        phase = PlanetPhase.entries.firstOrNull { it.name == raw.str("phase") } ?: return null,
        fraction = raw.dbl("fraction")?.takeIf { it in (1.0 / 3.0)..1.0 } ?: return null,
        detectionIntervalMs = raw.integer("detectionIntervalMs") ?: 200,
        width = raw.integer("width") ?: 0, height = raw.integer("height") ?: 0,
        outputWidth = raw.integer("outputWidth") ?: ((crop?.width ?: 0) / bin),
        outputHeight = raw.integer("outputHeight") ?: ((crop?.height ?: 0) / bin),
        crop = crop, targetX = target?.dbl("x"), targetY = target?.dbl("y"),
        detail = raw.str("detail").orEmpty(),
        mountAvailable = raw.bool("mountAvailable") == true,
        hasFreshMountTarget = raw.bool("hasFreshMountTarget") == true,
        axis = diagnostics?.str("axis"), step = diagnostics?.integer("step") ?: 0,
        corrections = diagnostics?.integer("corrections") ?: 0,
        beforePx = diagnostics?.dbl("beforePx"), afterPx = diagnostics?.dbl("afterPx")
    )
}
