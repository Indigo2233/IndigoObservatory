package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import kotlin.math.ln
import kotlin.math.max

@Composable
fun HistogramChart(
    bins: IntArray,
    maxCount: Int,
    blackPoint: Int,
    whitePoint: Int,
    modifier: Modifier = Modifier,
    overlay: Boolean = false
) {
    val redNight = ObservatoryTheme.redNight
    val bgColor = if (redNight) MaterialTheme.colorScheme.background else Color(0xFF0A0A0E)
    val fillBase = if (redNight) MaterialTheme.colorScheme.primary else Color(0xFF5070C0)
    val fillColor = if (overlay) fillBase.copy(alpha = 0.67f) else fillBase
    val blackMarkerBase = if (redNight) ObservatoryTheme.colors.status.danger else Color(0xFFFF6666)
    val whiteMarkerBase = if (redNight) ObservatoryTheme.colors.status.ready else Color(0xFF66FF66)
    val blackMarker = if (overlay) blackMarkerBase.copy(alpha = 0.80f) else blackMarkerBase
    val whiteMarker = if (overlay) whiteMarkerBase.copy(alpha = 0.80f) else whiteMarkerBase
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(80.dp)
    ) {
        if (!overlay) drawRect(bgColor, size = size)

        if (bins.isEmpty()) return@Canvas
        val numBins = bins.size
        val barWidth = size.width / numBins
        val maxLog = ln(max(maxCount, 1).toFloat() + 1f)

        val path = Path().apply {
            moveTo(0f, size.height)
            for (i in bins.indices) {
                val logVal = ln(bins[i].toFloat() + 1f) / maxLog
                val barH = logVal * size.height
                lineTo(i * barWidth, size.height - barH)
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, fillColor, style = Fill)

        val stroke = if (overlay) 1f else 1.5f
        val bpX = blackPoint.toFloat() / numBins * size.width
        drawLine(blackMarker, Offset(bpX, 0f), Offset(bpX, size.height), strokeWidth = stroke)

        val wpX = whitePoint.toFloat() / numBins * size.width
        drawLine(whiteMarker, Offset(wpX, 0f), Offset(wpX, size.height), strokeWidth = stroke)
    }
}
