package com.indigo.mobileobservatory.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.indigo.mobileobservatory.camera.HistogramData

@Composable
fun HistogramView(histogramData: HistogramData?, modifier: Modifier = Modifier) {
    HistogramChart(
        bins = histogramData?.bins ?: IntArray(0),
        maxCount = histogramData?.maxCount ?: 0,
        blackPoint = histogramData?.blackPoint ?: 0,
        whitePoint = histogramData?.whitePoint ?: 0,
        modifier = modifier
    )
}
