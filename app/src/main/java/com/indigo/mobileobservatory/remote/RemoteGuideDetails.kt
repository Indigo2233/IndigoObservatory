package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.guide.GuideHistoryPoint
import com.indigo.mobileobservatory.guide.GuideModule
import com.indigo.mobileobservatory.guide.GuideStarAnalysis
import com.indigo.mobileobservatory.guide.GuideStarProfile
import com.indigo.mobileobservatory.guide.GuideStarView
import com.indigo.mobileobservatory.guide.guidePulseEstimate
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import org.json.JSONArray
import org.json.JSONObject

/** Batched with private telemetry only. Don't run the CFA luminance pass again for every idle poll. */
internal class GuideProfileCache {
    private var previous: GuideStarProfile? = null
    private var result: JSONObject? = null

    @Synchronized
    fun encode(profile: GuideStarProfile?): JSONObject? {
        if (profile === previous) return result
        result = profile?.takeIf {
            it.width in 1..65 && it.height in 1..65 &&
                it.pixels.size == it.width * it.height &&
                it.horizontalOffsets.size in 1..65 && it.verticalOffsets.size in 1..65
        }?.let {
            // Only this small display cutout is sent. The measurements and CFA conversion stay on the Host.
            val view = GuideStarView.render(it, raw = true, scale = 1)
            JSONObject().put("width", view.width).put("height", view.height)
                .put("pixels", JSONArray(view.pixels.toList()))
                .put("hfrPx", it.hfrPx).put("flux", it.flux).put("peak", it.peak)
                .put("background", it.background).put("saturated", it.saturated)
                .put("saturationLevel", it.saturationLevel)
                .put("x", JSONArray(it.horizontalOffsets)).put("y", JSONArray(it.verticalOffsets))
                .put("row", JSONArray(it.horizontalIntensity)).put("column", JSONArray(it.verticalIntensity))
        }
        previous = profile
        return result
    }
}

internal fun JSONObject.addGuideOptics(vm: CameraViewModel) {
    val pixelSize = vm.guideCameraGeometry.value?.let { it.pixelSizeUm * it.binning }
    val scale = GuideStarAnalysis.arcsecPerPixel(pixelSize, vm.guideFocalLength.value)
    val pulse = guidePulseEstimate(vm.guideCalibrationSteps.value, vm.guideCalibrationDistance.value,
        vm.guideCalibrationPulseMs.value, scale, vm.guideRateSidereal.value, vm.mountCoordinates.value?.decDeg)
    put("effectivePixelUm", pixelSize?.takeIf { it.isFinite() && it > 0 })
    put("arcsecPerPixel", scale)
    put("recommendedPulseMs", pulse)
    put("formatLabels", JSONObject(vm.guideSupportedPixelFormats.value.associate {
        it.name to "${it.nativeBits} bit · ${it.name}"
    }))
    put("readoutLabels", JSONObject(vm.guideReadoutModes.value.associate { it.name to it.displayName }))
}


internal class GuideHistoryCache {
    private var previous: List<GuideHistoryPoint>? = null
    private var result = JSONObject()

    @Synchronized
    fun rms(points: List<GuideHistoryPoint>): JSONObject {
        if (points === previous) return result
        val windows = JSONObject()
        if (points.isNotEmpty()) GuideModule().use { module ->
            for (size in listOf(50, 100, 200)) {
                val rms = module.rms(points.takeLast(size))
                windows.put(size.toString(), JSONArray().put(rms.raPx).put(rms.decPx).put(rms.totalPx))
            }
        }
        result = windows
        previous = points
        return windows
    }
}
