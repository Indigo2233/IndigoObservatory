package com.indigo.mobileobservatory.ui.screens

import com.indigo.mobileobservatory.astro.FovComputation
import com.indigo.mobileobservatory.astro.FovInstrumentMode
import com.indigo.mobileobservatory.astro.StarMapMosaicConfig
import com.indigo.mobileobservatory.ui.components.formatDecimal

internal data class ObservatoryOverlayAnchor(
    val raHours: Double,
    val decDegrees: Double,
    val frame: String
) {
    fun jsFrame(): String = when (frame.uppercase()) {
        "ICRF", "J2000" -> "ICRF"
        else -> "JNOW"
    }
}

internal data class StarMapOverlayRequest(
    val show: Boolean = false,
    val computation: FovComputation? = null,
    val currentAnchor: ObservatoryOverlayAnchor? = null,
    val targetAnchor: ObservatoryOverlayAnchor? = null,
    val currentLabel: String = "",
    val targetLabel: String = "",
    val positionAngleDeg: Double = 0.0,
    val mosaic: StarMapMosaicConfig = StarMapMosaicConfig(),
    val zoomTarget: Boolean = false
)

/** JavaScript bridge strings shared by Android WebView and the Web host. */
internal object StarMapOverlayBridge {
    fun scripts(request: StarMapOverlayRequest): List<String> {
        if (!request.show || request.computation?.hasOverlay != true) {
            return listOf(
                "window.MercStarMap && window.MercStarMap.clearCurrentFovOverlay();",
                "window.MercStarMap && window.MercStarMap.clearTargetFovOverlay();"
            )
        }
        val result = mutableListOf<String>()
        val current = request.currentAnchor
        result += if (current != null) {
            setter("Current", request.computation, request.currentLabel, current,
                request.positionAngleDeg.takeIf { request.computation.mode == FovInstrumentMode.SENSOR })
        } else {
            "window.MercStarMap && window.MercStarMap.clearCurrentFovOverlay();"
        }
        val target = request.targetAnchor
        result += setter("Target", request.computation, request.targetLabel, target, null)
        if (request.computation.mode == FovInstrumentMode.SENSOR) {
            val mosaic = request.mosaic.normalized()
            result += "window.MercStarMap && window.MercStarMap.setTargetFovRotation(" +
                "${jsNumber(request.positionAngleDeg)});"
            result += "window.MercStarMap && window.MercStarMap.setTargetFovMosaic(" +
                "${mosaic.rows},${mosaic.columns},${mosaic.overlapPercent}," +
                "${mosaic.showPanelNumbers},\"${mosaic.traversal.name}\",\"${mosaic.startCorner.name}\"," +
                "${request.zoomTarget});"
        }
        if (request.zoomTarget && current == null) {
            result += "window.MercStarMap && window.MercStarMap.zoomToTargetFov();"
        }
        return result
    }

    private fun setter(
        role: String,
        computation: FovComputation,
        label: String,
        anchor: ObservatoryOverlayAnchor?,
        positionAngleDeg: Double?
    ): String {
        val labelJs = quote(label)
        val anchorArgs = if (anchor == null) "" else
            ",${jsNumber(anchor.raHours)},${jsNumber(anchor.decDegrees)},\"${anchor.jsFrame()}\""
        val currentZoomArg = if (role == "Current") "false," else ""
        return when (computation.mode) {
            FovInstrumentMode.EYEPIECE ->
                "window.MercStarMap && window.MercStarMap.set${role}CircleFovOverlay(" +
                    "${jsNumber(computation.circleDeg ?: 0.0)},$currentZoomArg$labelJs$anchorArgs);"
            FovInstrumentMode.SENSOR -> {
                val angleArg = if (role == "Current" && positionAngleDeg != null)
                    ",${jsNumber(positionAngleDeg)}" else ""
                "window.MercStarMap && window.MercStarMap.set${role}RectFovOverlay(" +
                    "${jsNumber(computation.rectWidthDeg ?: 0.0)}," +
                    "${jsNumber(computation.rectHeightDeg ?: 0.0)},$currentZoomArg$labelJs$anchorArgs$angleArg);"
            }
        }
    }

    private fun jsNumber(value: Double): String {
        if (!value.isFinite()) return "0"
        return formatDecimal(value, 5).trimEnd('0').trimEnd('.')
    }

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
}
