package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.camera.Roi
import org.jetbrains.compose.resources.stringResource
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme

@Composable
fun CameraOverlayPanel(
    histogram: @Composable (Modifier) -> Unit,
    roi: Roi,
    sensorWidth: Int,
    sensorHeight: Int,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val onImage = ObservatoryTheme.colors.onImage
    val roiAccent = ObservatoryTheme.colors.status.active
    Surface(
        modifier = modifier.width(120.dp),
        color = ObservatoryTheme.colors.scrim,
        shape = RoundedCornerShape(6.dp)
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val histogramLabel = stringResource(Res.string.panel_histogram)
            if (!compact) Text(histogramLabel, color = onImage.copy(alpha = 0.85f), fontSize = 8.sp)

            histogram(
                Modifier.fillMaxWidth()
                    .height(if (compact) 32.dp else 40.dp)
                    .then(if (compact) Modifier.semantics { contentDescription = histogramLabel } else Modifier)
            )

            val regionLabel = stringResource(Res.string.panel_section_roi)
            if (!compact) Text(regionLabel, color = onImage.copy(alpha = 0.85f), fontSize = 8.sp)

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 30.dp else 35.dp)
                    .then(if (compact) Modifier.semantics { contentDescription = regionLabel } else Modifier)
            ) {
                if (sensorWidth <= 0 || sensorHeight <= 0) return@Canvas

                val aspect = sensorWidth.toFloat() / sensorHeight
                val mapW: Float
                val mapH: Float
                if (size.width / size.height > aspect) {
                    mapH = size.height
                    mapW = mapH * aspect
                } else {
                    mapW = size.width
                    mapH = mapW / aspect
                }
                val ox = (size.width - mapW) / 2f
                val oy = (size.height - mapH) / 2f

                drawRect(onImage.copy(alpha = 0.30f), Offset(ox, oy), Size(mapW, mapH), style = Stroke(1f))

                val rx = ox + roi.x.toFloat() / sensorWidth * mapW
                val ry = oy + roi.y.toFloat() / sensorHeight * mapH
                val rw = roi.width.toFloat() / sensorWidth * mapW
                val rh = roi.height.toFloat() / sensorHeight * mapH
                drawRect(roiAccent.copy(alpha = 0.40f), Offset(rx, ry), Size(rw, rh), style = Fill)
                drawRect(roiAccent.copy(alpha = 0.85f), Offset(rx, ry), Size(rw, rh), style = Stroke(1f))
            }

            Text(
                "${roi.width}×${roi.height} @(${roi.x},${roi.y})",
                color = onImage.copy(alpha = 0.85f),
                fontSize = 8.sp, lineHeight = 10.sp, maxLines = 2
            )
        }
    }
}
