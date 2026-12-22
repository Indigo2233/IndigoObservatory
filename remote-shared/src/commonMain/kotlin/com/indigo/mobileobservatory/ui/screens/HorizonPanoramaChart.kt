package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.horizon.HorizonPoint

// Screen coordinates only. The domain owns sampling, interpolation and edits.
// Leave a degree of headroom for the highest valid ridge (89°).
private const val TOP = 90.0
private const val BOTTOM = -15.0

internal fun chartY(altitude: Double, height: Float): Float =
    ((TOP - altitude.coerceIn(BOTTOM, TOP)) / (TOP - BOTTOM) * height).toFloat()

internal fun IntSize.chartPosition(point: Offset) = HorizonPoint(
    azimuthDeg = (point.x / width.coerceAtLeast(1) * 360.0).coerceIn(0.0, 359.9),
    altitudeDeg = (TOP - point.y / height.coerceAtLeast(1) * (TOP - BOTTOM)).coerceIn(BOTTOM, 89.0)
)

@Composable
fun HorizonPanoramaChart(
    points: List<HorizonPoint>,
    modifier: Modifier = Modifier,
    editable: Boolean = false,
    anchorAzimuthDeg: Double? = null,
    onEditSegment: ((azStart: Double, altStart: Double, azEnd: Double, altEnd: Double) -> Unit)? = null
) {
    val sorted = remember(points) { points.sortedBy { it.azimuthDeg } }
    val edit by rememberUpdatedState(onEditSegment)

    val colors = MaterialTheme.colorScheme
    val borderColor = if (editable) colors.primary else colors.outlineVariant
    val line = if (editable) colors.tertiary else colors.primary

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("horizon-ridge-canvas")
                .then(
                    if (editable && onEditSegment != null) {
                        Modifier
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val (az, alt) = size.chartPosition(offset)
                                    edit?.invoke(az, alt, az, alt)
                                }
                            }
                            .pointerInput(Unit) {
                                var previous: HorizonPoint? = null
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        val point = size.chartPosition(offset)
                                        previous = point
                                        edit?.invoke(point.azimuthDeg, point.altitudeDeg, point.azimuthDeg, point.altitudeDeg)
                                    },
                                    onDragEnd = { previous = null },
                                    onDragCancel = { previous = null }
                                ) { change, _ ->
                                    change.consume()
                                    val point = size.chartPosition(change.position)
                                    val prev = previous ?: point
                                    edit?.invoke(prev.azimuthDeg, prev.altitudeDeg, point.azimuthDeg, point.altitudeDeg)
                                    previous = point
                                }
                            }
                    } else {
                        Modifier
                    }
                )
        ) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val gridColor = colors.onSurface.copy(alpha = 0.12f)
            // Altitude lines at 30° and 60°
            listOf(30.0, 60.0).forEach { alt ->
                val y = chartY(alt, h)
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            // Cardinal lines at E (90°), S (180°), W (270°)
            listOf(90.0, 180.0, 270.0).forEach { az ->
                val x = (az / 360.0).toFloat() * w
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
            }

            if (sorted.size >= 2) {
                val fillPath = Path()
                val strokePath = Path()
                sorted.forEachIndexed { idx, pt ->
                    val x = (pt.azimuthDeg.coerceIn(0.0, 360.0) / 360.0).toFloat() * w
                    val y = chartY(pt.altitudeDeg, h)
                    if (idx == 0) {
                        fillPath.moveTo(0f, h)
                        fillPath.lineTo(x, y)
                        strokePath.moveTo(x, y)
                    } else {
                        fillPath.lineTo(x, y)
                        strokePath.lineTo(x, y)
                    }
                }
                val endY = chartY(sorted.first().altitudeDeg, h)
                fillPath.lineTo(w, endY)
                fillPath.lineTo(w, h)
                fillPath.close()
                strokePath.lineTo(w, endY)

                drawPath(fillPath, color = colors.primary.copy(alpha = 0.22f))
                drawPath(
                    strokePath,
                    color = line,
                    style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            val zeroY = chartY(0.0, h)
            drawLine(
                colors.onSurface.copy(alpha = 0.52f), Offset(0f, zeroY), Offset(w, zeroY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            )
            if (anchorAzimuthDeg != null) {
                val ax = (((anchorAzimuthDeg % 360.0) + 360.0) % 360.0 / 360.0).toFloat() * w
                drawLine(
                    color = colors.tertiary,
                    start = Offset(ax, 0f),
                    end = Offset(ax, h),
                    strokeWidth = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceVariant)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("N 0°", "E 90°", "S 180°", "W 270°", "N 360°").forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}
