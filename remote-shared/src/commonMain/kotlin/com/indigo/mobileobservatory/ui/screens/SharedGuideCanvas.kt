package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.guide.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.min

@Composable
private fun guideRaColor(): Color =
    if (ObservatoryTheme.redNight) ObservatoryTheme.colors.status.ready else Color(0xFF42A5F5)

@Composable
private fun guideDecColor(): Color =
    if (ObservatoryTheme.redNight) ObservatoryTheme.colors.status.danger else Color(0xFFEF5350)

@Composable
fun SharedGuidePlots(window: GuidePlotWindow, factor: Float, unit: String, range: Float,
    pulses: Boolean, plotHeight: Dp, onSettings: () -> Unit, onClear: (() -> Unit)?, rmsText: String) {
    val raColor = guideRaColor()
    val decColor = guideDecColor()
    val axisLabelColor = ObservatoryTheme.colors.onImage.copy(alpha = 0.75f)
    Column(Modifier.fillMaxWidth().testTag("guide-plots")) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) {
                Text("RA", color = raColor, fontSize = 13.sp)
                Text(" / DEC", color = decColor, fontSize = 13.sp, maxLines = 1)
            }
            Text(stringResource(Res.string.gw_sample_count, window.points.size, window.capacity),
                fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("guide-sample-count"))
            IconButton(onClick = onSettings) { Icon(Icons.Default.Tune, stringResource(Res.string.gw_plot_settings), Modifier.size(20.dp)) }
            if (onClear != null) IconButton(onClick = onClear) { Icon(Icons.Default.DeleteOutline, stringResource(Res.string.clear_graph), Modifier.size(20.dp)) }
        }
        Row(Modifier.fillMaxWidth().height(plotHeight).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                GuideGraph(window, factor, range, pulses, Modifier.fillMaxSize())
                Text("+${range.toInt()} $unit", color = axisLabelColor, fontSize = 10.sp, modifier = Modifier.align(Alignment.TopEnd))
                Text("−${range.toInt()} $unit", color = axisLabelColor, fontSize = 10.sp, modifier = Modifier.align(Alignment.BottomEnd))
            }
            GuideScatter(window, factor, range, Modifier.size(plotHeight))
        }
        Text(rmsText, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun GuidePlotSettings(samples: Int, onSamples: (Int) -> Unit, pulses: Boolean, onPulses: (Boolean) -> Unit,
    range: Float, onRange: (Float) -> Unit, unit: String) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.gw_samples))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(50, 100, 200).forEach { count ->
                FilterChip(selected = samples == count, onClick = { onSamples(count) },
                    label = { Text(count.toString()) },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("guide-samples-$count"))
            }
        }
        Text(stringResource(Res.string.gw_plot_range))
        GuideChoice(listOf(1f, 2f, 4f, 8f, 16f), range, { "±${it.toInt()} $unit" }, onRange)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = pulses, onCheckedChange = onPulses, modifier = Modifier.testTag("guide-pulses"))
            Text(stringResource(Res.string.gw_corrections))
        }
    }
}

@Composable
private fun <T> GuideChoice(values: List<T>, selected: T, label: (T) -> String, change: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled && values.isNotEmpty()) { Text(label(selected), fontSize = 12.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEach { value -> DropdownMenuItem(text = { Text(label(value)) }, onClick = { open = false; change(value) }) }
        }
    }
}

data class GuideImageUi(val bitmap: ImageBitmap, val width: Int, val height: Int,
    val stars: List<GuideStar>, val primary: GuideStar?)

@Composable
fun SharedGuideImage(frame: GuideImageUi?, references: List<GuideStar>, onSelect: (Float, Float) -> Unit,
    modifier: Modifier = Modifier, active: Boolean = true, quarterTurns: Int = 0,
    backHandler: @Composable (Boolean, () -> Unit) -> Unit = { _, _ -> }) {
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }; var panY by rememberSaveable { mutableFloatStateOf(0f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(frame?.width, frame?.height, quarterTurns) { zoom = 1f; panX = 0f; panY = 0f }
    backHandler(active && (zoom != 1f || panX != 0f || panY != 0f)) { zoom = 1f; panX = 0f; panY = 0f }
    val viewport = GuideViewport(canvasSize.width.toFloat(), canvasSize.height.toFloat(),
        frame?.width ?: 0, frame?.height ?: 0, zoom, panX, panY, quarterTurns)
    val currentViewport by rememberUpdatedState(viewport)
    val currentSelect by rememberUpdatedState(onSelect)
    val currentFrame by rememberUpdatedState(frame)
    val description = stringResource(Res.string.gw_image)
    val redNight = ObservatoryTheme.redNight
    val refStarColor = if (redNight) ObservatoryTheme.colors.status.ready else Color(0xFF70DDA0)
    val lockStarColor = if (redNight) ObservatoryTheme.colors.status.danger else Color(0xFFFFD54F)
    Canvas(modifier.background(Color.Black).clipToBounds().testTag("guide-image")
        .semantics { contentDescription = description }
        .onSizeChanged { canvasSize = it }
        .pointerInput(frame?.width, frame?.height, quarterTurns) {
            detectTransformGestures { centroid, pan, change, _ ->
                val next = (zoom * change).coerceIn(1f, 10f)
                val ratio = next / zoom
                panX = (panX + size.width / 2f - centroid.x) * ratio + centroid.x - size.width / 2f + pan.x
                panY = (panY + size.height / 2f - centroid.y) * ratio + centroid.y - size.height / 2f + pan.y
                zoom = next
            }
        }.pointerInput(Unit) { detectTapGestures(onTap = { point ->
            val star = currentViewport.starAt(currentFrame?.stars.orEmpty(), point.x, point.y, 24.dp.toPx())
            if (star != null) currentSelect(star.x, star.y)
            else currentViewport.toImage(point.x, point.y)?.let { currentSelect(it.x, it.y) }
        }, onDoubleTap = { zoom = 1f; panX = 0f; panY = 0f }) }) {
        val source = frame ?: return@Canvas
        if (viewport.scale <= 0f) return@Canvas
        withTransform({
            translate(viewport.centerX, viewport.centerY)
            rotate(quarterTurns * 90f, Offset.Zero)
            scale(viewport.scale, viewport.scale, Offset.Zero)
            translate(-source.width / 2f, -source.height / 2f)
        }) {
            clipRect(0f, 0f, source.width.toFloat(), source.height.toFloat()) {
                drawImage(source.bitmap, dstSize = IntSize(source.width, source.height))
                val stroke = 1.5.dp.toPx() / viewport.scale
                val radius = 8.dp.toPx() / viewport.scale
                // The region of interest stays on the locked reference positions, so a drifting
                // star leaves the marker and the offset becomes visible. PHD2 keeps the
                // lock-point crosshair on LockPosition() and the secondary markers on their
                // reference points (src/guider.cpp, Guider::PaintHelper and
                // src/guider_multistar.cpp, GuiderMultiStar::OnPaint).
                val selected = references.ifEmpty { source.stars }
                selected.filter { viewport.contains(it.x, it.y) }.forEach { star ->
                    drawCircle(refStarColor, radius, Offset(star.x, star.y), style = Stroke(stroke))
                }
                (references.firstOrNull() ?: source.primary)?.takeIf { viewport.contains(it.x, it.y) }?.let { star ->
                    val center = Offset(star.x, star.y); val color = lockStarColor
                    drawLine(color.copy(alpha = .65f), Offset(0f, star.y), Offset(source.width.toFloat(), star.y), stroke)
                    drawLine(color.copy(alpha = .65f), Offset(star.x, 0f), Offset(star.x, source.height.toFloat()), stroke)
                    drawRect(color, center - Offset(radius * 1.5f, radius * 1.5f), Size(radius * 3, radius * 3), style = Stroke(stroke))
                }
            }
        }
    }
}

@Composable
internal fun GuideGraph(window: GuidePlotWindow, factor: Float, range: Float, pulses: Boolean, modifier: Modifier = Modifier) {
    val raColor = guideRaColor()
    val decColor = guideDecColor()
    val plotBg = if (ObservatoryTheme.redNight) MaterialTheme.colorScheme.background else Color(0xFF101318)
    val gridColor = if (ObservatoryTheme.redNight) ObservatoryTheme.colors.hairline else Color(0x3368717D)
    Canvas(modifier.background(plotBg).clipToBounds().testTag("guide-graph")) {
        val center = size.height / 2
        for (i in 1..3) drawLine(gridColor, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
        val yScale = size.height * .48f / range
        fun y(value: Float) = center - (value * factor).coerceIn(-range, range) * yScale
        window.points.forEachIndexed { i, point ->
            val x = window.xFraction(i) * size.width
            if (pulses) {
                if (point.raPulseMs != 0) drawLine(raColor.copy(alpha = .45f), Offset(x, center), Offset(x, y(point.raCorrectionPx)), 3.dp.toPx())
                if (point.decPulseMs != 0) drawLine(decColor.copy(alpha = .45f), Offset(x + 2, center), Offset(x + 2, y(point.decCorrectionPx)), 3.dp.toPx())
            }
            drawCircle(raColor, 2f, Offset(x, y(point.raErrorPx)))
            drawCircle(decColor, 2f, Offset(x, y(point.decErrorPx)))
            if (i > 0) {
                val previous = window.points[i - 1]; val prevX = window.xFraction(i - 1) * size.width
                drawLine(raColor, Offset(prevX, y(previous.raErrorPx)), Offset(x, y(point.raErrorPx)), 1.5.dp.toPx())
                drawLine(decColor, Offset(prevX, y(previous.decErrorPx)), Offset(x, y(point.decErrorPx)), 1.5.dp.toPx())
            }
        }
    }
}

@Composable
private fun GuideScatter(window: GuidePlotWindow, factor: Float, range: Float, modifier: Modifier) {
    val raColor = guideRaColor()
    val decColor = guideDecColor()
    val plotBg = if (ObservatoryTheme.redNight) MaterialTheme.colorScheme.background else Color(0xFF101318)
    val gridColor = if (ObservatoryTheme.redNight) ObservatoryTheme.colors.hairline else Color(0x4468717D)
    Canvas(modifier.background(plotBg).clipToBounds().testTag("guide-scatter")) {
        val center = Offset(size.width / 2, size.height / 2); val radius = min(size.width, size.height) * .47f
        listOf(.5f, 1f).forEach { drawCircle(gridColor, radius * it, center, style = Stroke(1f)) }
        drawLine(gridColor, Offset(0f, center.y), Offset(size.width, center.y), 1f)
        drawLine(gridColor, Offset(center.x, 0f), Offset(center.x, size.height), 1f)
        window.points.forEachIndexed { index, point ->
            val dx = point.raErrorPx * factor / range
            val dy = -point.decErrorPx * factor / range
            val p = center + Offset(dx.coerceIn(-1f, 1f) * radius, dy.coerceIn(-1f, 1f) * radius)
            drawCircle(if (abs(dx) > 1 || abs(dy) > 1) decColor else raColor.copy(alpha = .25f + .75f * (index + 1) / window.points.size), 2.dp.toPx(), p)
        }
    }
}
