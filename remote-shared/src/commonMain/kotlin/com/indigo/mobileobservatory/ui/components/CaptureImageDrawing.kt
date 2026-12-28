package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_capture_preview
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min

object PreviewCenterMarker {
    /** Medium circle, sized in image pixels so it tracks the frame when zooming. */
    fun radiusPx(imageWidth: Float, imageHeight: Float): Float =
        min(imageWidth, imageHeight) * 0.18f

    fun strokePx(displayScale: Float): Float =
        2f / max(displayScale, 0.25f)
}

fun DrawScope.drawCaptureMarker(
    imgW: Float,
    imgH: Float,
    displayScale: Float,
    color: Color = Color(0xE600E5FF)
) {
    val cx = imgW / 2f
    val cy = imgH / 2f
    val stroke = Stroke(width = PreviewCenterMarker.strokePx(displayScale))
    drawLine(color, Offset(0f, cy), Offset(imgW, cy), stroke.width)
    drawLine(color, Offset(cx, 0f), Offset(cx, imgH), stroke.width)
    drawCircle(
        color = color,
        radius = PreviewCenterMarker.radiusPx(imgW, imgH),
        center = Offset(cx, cy),
        style = stroke
    )
}

fun DrawScope.drawCaptureRoi(
    proposedRoi: Roi?,
    sourceRoi: Roi?,
    imgW: Float,
    imgH: Float,
    roiStrokeWidthPx: Float,
    displayScale: Float,
    strokeColor: Color = Color(0x996AD8FF)
) {
    val roiRect = proposedRoi?.let { proposed ->
        sourceRoi?.let { source ->
            RoiEditing.previewRect(proposed, source, imgW, imgH)
        }
    }
    if (roiRect != null) {
        val strokeWidth = (roiStrokeWidthPx / displayScale).coerceAtLeast(0.25f)
        val outline = RoiEditing.insetStrokeRect(roiRect, strokeWidth)
        val shade = Color(0x28000000)
        clipRect(0f, 0f, imgW, imgH) {
            drawRect(shade, Offset.Zero, androidx.compose.ui.geometry.Size(imgW, roiRect.top))
            drawRect(
                shade,
                Offset(0f, roiRect.bottom),
                androidx.compose.ui.geometry.Size(imgW, imgH - roiRect.bottom)
            )
            drawRect(
                shade,
                Offset(0f, roiRect.top),
                androidx.compose.ui.geometry.Size(roiRect.left, roiRect.height)
            )
            drawRect(
                shade,
                Offset(roiRect.right, roiRect.top),
                androidx.compose.ui.geometry.Size(imgW - roiRect.right, roiRect.height)
            )
            drawRect(
                color = strokeColor,
                topLeft = outline.topLeft,
                size = outline.size,
                style = Stroke(width = strokeWidth)
            )
        }
    }
}

/** The remote preview's 1:1 scale is relative to the decoded frame. Native detail tiles remain on Android. */
@Composable
fun RemoteCaptureImage(
    image: ImageBitmap,
    planet: com.indigo.mobileobservatory.planet.PlanetPanelState?,
    flipH: Boolean,
    flipV: Boolean,
    rotation: Int,
    actualPixels: Boolean,
    reset: Int,
    showCenterMarker: Boolean,
    roi: Roi?,
    source: Roi,
    focusWindow: Roi? = null,
    modifier: Modifier = Modifier
) {
    val redNight = com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.redNight
    val statusColors = com.indigo.mobileobservatory.ui.theme.ObservatoryTheme.colors.status
    val trackingColor = statusColors.active
    val roiColor = if (redNight) statusColors.ready.copy(alpha = 0.70f) else Color(0x996AD8FF)
    val markerColor = if (redNight) statusColors.danger.copy(alpha = 0.85f) else Color(0xE600E5FF)
    val description = stringResource(Res.string.observatory_capture_preview)
    var zoomScale by remember(reset, image.width, image.height) { mutableFloatStateOf(1f) }
    var offset by remember(reset, image.width, image.height) { mutableStateOf(Offset.Zero) }
    Canvas(modifier.semantics { contentDescription = description }
        .pointerInput(reset, image.width, image.height) {
            detectTransformGestures { _, pan, zoom, _ ->
                zoomScale = (zoomScale * zoom).coerceIn(0.5f, 10f)
                offset += pan
            }
        }
    ) {
        val imgW = image.width.toFloat()
        val imgH = image.height.toFloat()
        val swapped = rotation == 90 || rotation == 270
        val effectiveW = if (swapped) imgH else imgW
        val effectiveH = if (swapped) imgW else imgH
        val fit = minOf(size.width / effectiveW, size.height / effectiveH)
        if (fit <= 0f) return@Canvas
        val displayScale = if (actualPixels) zoomScale else fit * zoomScale
        val centerX = size.width / 2f + offset.x
        val centerY = size.height / 2f + offset.y
        clipRect {
            withTransform({
                translate(centerX, centerY)
                scale(
                    displayScale * if (flipH) -1f else 1f,
                    displayScale * if (flipV) -1f else 1f,
                    pivot = Offset.Zero
                )
                rotate(rotation.toFloat(), pivot = Offset.Zero)
                translate(-imgW / 2f, -imgH / 2f)
            }) {
                drawImage(image)
                drawCaptureRoi(roi, source, imgW, imgH, 1.25.dp.toPx(), displayScale, roiColor)
                if (focusWindow != null && focusWindow.width > 0 && focusWindow.height > 0) {
                    val stroke = (2.dp.toPx() / displayScale).coerceAtLeast(0.5f)
                    drawRect(
                        color = trackingColor,
                        topLeft = Offset(focusWindow.x.toFloat(), focusWindow.y.toFloat()),
                        size = androidx.compose.ui.geometry.Size(
                            focusWindow.width.toFloat(), focusWindow.height.toFloat()
                        ),
                        style = Stroke(width = stroke)
                    )
                }
                if (planet?.crop != null && planet.width > 0 && planet.height > 0) {
                    val sx = imgW / planet.width
                    val sy = imgH / planet.height
                    val stroke = (1.25.dp.toPx() / displayScale).coerceAtLeast(0.25f)
                    val crop = planet.crop
                    drawRect(trackingColor, Offset(crop.x * sx, crop.y * sy),
                        androidx.compose.ui.geometry.Size(crop.width * sx, crop.height * sy), style = Stroke(stroke))
                    if (planet.targetX != null && planet.targetY != null) {
                        drawCircle(trackingColor, stroke * 3,
                            Offset(planet.targetX.toFloat() * sx, planet.targetY.toFloat() * sy), style = Stroke(stroke))
                    }
                }
                if (showCenterMarker) drawCaptureMarker(imgW, imgH, displayScale, markerColor)
            }
        }
    }
}
