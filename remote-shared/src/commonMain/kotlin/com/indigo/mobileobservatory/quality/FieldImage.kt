package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryImageZoomMath
import com.indigo.mobileobservatory.ui.components.ObservatoryImageZoomState
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal fun FieldRect.center(tile: Boolean) =
    CropPosition(left + width / 2, top + height / 2, index.takeIf { tile }, index.takeUnless { tile })

internal data class Marker(val source: JsonObject, val point: Offset, val direction: Float?, val accepted: Boolean)

internal fun imageMarkers(
    stars: List<JsonObject>, layout: FieldLayout, full: Boolean, crop: Boolean, frame: StarFrame, bitmap: IntSize
): List<Marker> = stars.mapNotNull { star ->
    val x = (star.dbl("x") ?: return@mapNotNull null).toFloat() + .5f
    val y = (star.dbl("y") ?: return@mapNotNull null).toFloat() + .5f
    fun FieldRect.containsPoint() = x >= left && y >= top && x < left + width && y < top + height
    val point = when {
        crop -> with(layout.window) {
            if (!containsPoint()) return@mapNotNull null
            Offset(x - left, y - top)
        }
        full -> Offset(x * bitmap.width / frame.width, y * bitmap.height / frame.height)
        else -> {
            val t = layout.tiles.firstOrNull { it.containsPoint() } ?: return@mapNotNull null
            Offset(x - t.left + t.index % 3 * t.width, y - t.top + t.index / 3 * t.height)
        }
    }
    Marker(star, point, star.dbl("angleDeg")?.toFloat(), star.str("reason").isNullOrEmpty())
}

/** Inverse of the Canvas placement below. Pointer coordinates are in display pixels. */
internal fun sourcePixel(at: Offset, center: Offset, image: IntSize, scale: Float, frame: StarFrame): Offset? {
    if (scale <= 0f) return null
    val x = (at.x - center.x) / scale * (if (frame.flipH) -1f else 1f)
    val y = (at.y - center.y) / scale * (if (frame.flipV) -1f else 1f)
    val point = when (frame.rotation) {
        90 -> Offset(y, -x)
        180 -> Offset(-x, -y)
        270 -> Offset(-y, x)
        else -> Offset(x, y)
    } + Offset(image.width / 2f, image.height / 2f)
    return point.takeIf { it.x >= 0 && it.y >= 0 && it.x < image.width && it.y < image.height }
}

internal fun DrawScope.axis(degrees: Float, center: Offset, radius: Float, color: Color) {
    rotate(degrees, center) {
        val length = Offset(radius, 0f)
        drawLine(color, center - length, center + length, 1.8.dp.toPx())
    }
}

@Composable
internal fun FieldImage(
    frame: StarFrame, layout: FieldLayout, mode: FieldMode, position: CropPosition?, bitmap: ImageBitmap,
    zoom: ObservatoryImageZoomState, data: JsonObject?, marks: Boolean, directions: Boolean, selected: JsonObject?,
    select: (CropPosition, JsonObject?) -> Unit,
    toolbarFit: ((Float) -> Unit)? = null
) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val image = IntSize(bitmap.width, bitmap.height)
    val w = image.width.toFloat()
    val h = image.height.toFloat()
    val fit = ObservatoryImageZoomMath.fitScale(viewport.width.toFloat(), viewport.height.toFloat(), w, h, frame.rotation)
    val mosaic = mode == FieldMode.MOSAIC && position == null
    val points = remember(data, layout, mode, position, image) {
        imageMarkers(data?.arr("stars").objects(), layout, !mosaic, position != null, frame, image)
    }
    // Small enough to inspect without filling the field with labels. In a crop reveal all samples.
    val markers = remember(points, selected, position, marks, directions) {
        if (!marks && !directions) emptyList() else if (position != null) points else
            points.groupBy { it.source.integer("region") }.values.flatMap { group ->
                group.sortedByDescending { it.accepted }.take(3)
            }
    }
    val color = MaterialTheme.colorScheme.onPrimaryContainer
    val secondary = MaterialTheme.colorScheme.tertiary
    val onTap by rememberUpdatedState(select)
    fun center(size: IntSize) = Offset(size.width * (.5f + zoom.panX), size.height * (.5f + zoom.panY))

    LaunchedEffect(viewport, image, zoom) {
        toolbarFit?.invoke(fit)
        if (fit > 0) zoom.clamp(viewport.width.toFloat(), viewport.height.toFloat(), w, h)
    }
    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds().onSizeChanged { viewport = it }) {
        Canvas(Modifier.fillMaxSize().testTag("star-pixels")
            .pointerInput(zoom, image) {
                detectTransformGestures { centroid, pan, delta, _ ->
                    zoom.applyGesture(centroid, pan, delta, 0f, size.width.toFloat(), size.height.toFloat(), w, h)
                }
            }
            .pointerInput(frame.key, layout, mode, position, image, fit, markers) {
                detectTapGestures(
                    onDoubleTap = { if (position != null || mosaic) zoom.toggleDoubleTap(fit) else zoom.resetZoom() },
                    onTap = { at ->
                        val scale = fit * zoom.zoom
                        val raw = sourcePixel(at, center(size), image, scale, frame) ?: return@detectTapGestures
                        val radius = 16.dp.toPx()
                        val point = markers.minByOrNull { (it.point - raw).getDistanceSquared() }
                            ?.takeIf { (it.point - raw).getDistance() * scale <= radius }
                        if (point != null) {
                            onTap(CropPosition(point.source.dbl("x")!!.roundToInt(), point.source.dbl("y")!!.roundToInt()),
                                point.source)
                        } else if (mosaic) {
                            val index = raw.y.toInt() / layout.block * 3 + raw.x.toInt() / layout.block
                            layout.tiles.getOrNull(index)?.let { onTap(it.center(tile = true), null) }
                        } else {
                            val x = if (position == null) (raw.x * frame.width / w).toInt() else layout.window.left + raw.x.toInt()
                            val y = if (position == null) (raw.y * frame.height / h).toInt() else layout.window.top + raw.y.toInt()
                            onTap(CropPosition(x.coerceIn(0, frame.width - 1), y.coerceIn(0, frame.height - 1)), null)
                        }
                    }
                )
            }) {
            val scale = fit * zoom.zoom
            if (scale <= 0f) return@Canvas
            val center = center(viewport)
            val left = center.x - w * scale / 2
            val top = center.y - h * scale / 2
            withTransform({
                scale(if (frame.flipH) -1f else 1f, if (frame.flipV) -1f else 1f, center)
                rotate(frame.rotation.toFloat(), center)
            }) {
                drawImage(bitmap, dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1)),
                    filterQuality = if (scale >= 1) FilterQuality.None else FilterQuality.Low)
                if (mosaic) {
                    for (i in 1..2) {
                        val d = i * layout.block * scale
                        drawLine(Color.Black, Offset(left + d, top), Offset(left + d, top + h * scale), 2.dp.toPx())
                        drawLine(Color.Black, Offset(left, top + d), Offset(left + w * scale, top + d), 2.dp.toPx())
                    }
                }
                for (p in markers) {
                    val midpoint = Offset(left + p.point.x * scale, top + p.point.y * scale)
                    val isSelected = selected == p.source
                    val c = if (p.accepted) color else secondary
                    if (marks) drawCircle(c.copy(alpha = if (isSelected) 1f else .8f),
                        if (isSelected) 11.dp.toPx() else 7.dp.toPx(), midpoint,
                        style = Stroke(if (isSelected) 2.dp.toPx() else 1.dp.toPx()))
                    if (directions && p.direction != null) axis(p.direction, midpoint, 12.dp.toPx(), c)
                }
            }
        }
        if (toolbarFit == null) Row(Modifier.align(Alignment.BottomEnd).padding(4.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = .82f), MaterialTheme.shapes.small),
            verticalAlignment = Alignment.CenterVertically) {
            FieldZoomTools(zoom, fit, mosaic || position != null)
        }
    }
}

@Composable
internal fun FieldZoomTools(zoom: ObservatoryImageZoomState, fit: Float, nativeScale: Boolean) {
    if (zoom.isTransformed) InspectionAction(zoom::resetZoom) { Text(stringResource(Res.string.star_shortcut)) }
    if (nativeScale) {
        Text("${ObservatoryImageZoomMath.pixelPercent(fit, zoom.zoom)}%",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp))
        OutlinedButton({ zoom.oneToOne(fit) }, enabled = fit > 0f,
            modifier = Modifier.padding(end = 4.dp).testTag("star-native-scale"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 3.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
        ) { Text(stringResource(Res.string.star_original_scale)) }
    }
}
