package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.unit.dp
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
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(80.dp)
    ) {
        if (!overlay) drawRect(Color(0xFF0A0A0E), size = size)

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
        drawPath(path, if (overlay) Color(0xAA5070C0) else Color(0xFF5070C0), style = Fill)

        val stroke = if (overlay) 1f else 1.5f
        val bpX = blackPoint.toFloat() / numBins * size.width
        drawLine(if (overlay) Color(0xCCFF6666) else Color(0xFFFF6666), Offset(bpX, 0f), Offset(bpX, size.height), strokeWidth = stroke)

        val wpX = whitePoint.toFloat() / numBins * size.width
        drawLine(if (overlay) Color(0xCC66FF66) else Color(0xFF66FF66), Offset(wpX, 0f), Offset(wpX, size.height), strokeWidth = stroke)
    }
}
