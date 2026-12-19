package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.camera.HistogramData
import com.indigo.mobileobservatory.camera.Roi

@Composable
fun OverlayPanel(
    histogram: HistogramData?,
    roi: Roi,
    sensorWidth: Int,
    sensorHeight: Int,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    CameraOverlayPanel(
        histogram = { canvas ->
            HistogramChart(histogram?.bins ?: IntArray(0), histogram?.maxCount ?: 0,
                histogram?.blackPoint ?: 0, histogram?.whitePoint ?: 0, canvas, overlay = true)
        },
        roi = roi,
        sensorWidth = sensorWidth,
        sensorHeight = sensorHeight,
        modifier = modifier,
        compact = compact
    )
}
