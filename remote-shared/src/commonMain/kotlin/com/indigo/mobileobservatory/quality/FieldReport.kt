package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.*
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.stringResource

internal fun Double?.formatted(places: Int = 2): String =
    if (this == null || !isFinite()) "–" else formatDecimal(this, places)

private fun JsonObject.quantity(field: String) =
    dbl(field).formatted(if (field == "eccentricity") 3 else 2)

private fun fieldName(key: String, precise: Boolean) = when (key) {
    "hfr" -> Res.string.star_hfr
    "fwhm" -> if (precise) Res.string.star_fit_fwhm else Res.string.star_fwhm
    else -> if (precise) Res.string.star_e_short else Res.string.star_e
}

private fun rejection(key: String?) = when (key) {
    "hot_pixel" -> Res.string.star_hot
    "saturated" -> Res.string.star_saturated
    "edge" -> Res.string.star_edge
    "blended" -> Res.string.star_blended
    "low_snr" -> Res.string.star_low_snr
    "aperture" -> Res.string.star_aperture
    "undersampled" -> Res.string.star_sampling
    "timeout" -> Res.string.star_measure_timeout
    "few_stars" -> Res.string.star_sparse
    else -> Res.string.star_unstable
}

@Composable
internal fun FieldSummary(
    data: JsonObject?, selected: JsonObject?, measuring: Boolean, failed: Boolean,
    model: String?, onClick: () -> Unit
) {
    val label = when {
        measuring -> stringResource(Res.string.star_measuring)
        failed || data == null -> stringResource(Res.string.star_failed)
        selected != null -> stringResource(Res.string.star_star) + "   " +
            (selected.str("reason")?.let { stringResource(rejection(it)) } ?: if (model == null)
                "HFR ${selected.quantity("hfr")} px" else "FWHM ${selected.quantity("fwhm")} px")
        data.str("status") == "timeout" -> stringResource(Res.string.star_measure_timeout)
        data.str("reason") == "undersampled" -> stringResource(Res.string.star_sampling)
        data.str("status") != "valid" -> stringResource(Res.string.star_sparse) + " · " +
            stringResource(Res.string.star_cell_count, data.integer("validStars") ?: 0)
        else -> (if (model == null) "HFR ${data.quantity("hfr")} px" else
            "FWHM ${data.quantity("fwhm")} px") + "   " +
            (data.integer("coverage")?.let { stringResource(Res.string.star_coverage, data.integer("validStars") ?: 0, it) }
                ?: stringResource(Res.string.star_cell_count, data.integer("validStars") ?: 0))
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onClick)
        .testTag("star-summary").padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Icon(Icons.Default.ChevronRight, stringResource(Res.string.star_details))
    }
}

@Composable
internal fun RegionMap(
    layout: FieldLayout, data: JsonObject?, model: String?, directions: Boolean, measuring: Boolean,
    frame: StarFrame, metric: String, onMetric: (String) -> Unit, pick: (CropPosition, JsonObject?) -> Unit
) {
    val distribution = data?.obj("distribution")?.obj(metric)
    val regions = data?.arr("regions").objects()
    val values = distribution?.arr("values")
    val colors = distribution?.arr("cells")
    val suffix = if (metric == "eccentricity") "" else " px"
    val low = MaterialTheme.colorScheme.surfaceVariant
    val high = MaterialTheme.colorScheme.primary
    val trend = distribution?.obj("trend")
    var interpolate by remember(metric, trend) { mutableStateOf(false) }
    val ink = MaterialTheme.colorScheme.onSurface
    val contrastInk = MaterialTheme.colorScheme.onPrimary
    val stars = remember(data) { data?.arr("stars").objects() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minCell = ((maxHeight - 110.dp) / 3).coerceIn(56.dp, 140.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                listOfNotNull("hfr".takeIf { model == null }, "fwhm", "eccentricity").forEach { name ->
                    InspectionAction({ onMetric(name) }, modifier = Modifier.testTag("star-metric-$name")
                        .semantics { selected = metric == name }) {
                        Text(stringResource(fieldName(name, model != null)),
                            fontWeight = if (metric == name) FontWeight.Bold else FontWeight.Normal,
                            textDecoration = if (metric == name) TextDecoration.Underline else null,
                            color = if (metric == name) MaterialTheme.colorScheme.onPrimaryContainer else ink)
                    }
                }
                if (trend != null) FilterChip(interpolate, { interpolate = !interpolate },
                    label = { Text(stringResource(Res.string.star_trend)) })
            }
            if (measuring) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (interpolate && trend != null) {
                val side = trend.integer("side") ?: 0
                val colorsForTrend = trend.arr("cells")
                val samples = trend.arr("values")
                val floor = distribution.dbl("min") ?: 0.0
                val ceiling = distribution.dbl("max") ?: floor
                if (side in 2..32 && samples?.size == side * side) Canvas(
                    Modifier.fillMaxWidth().height(minCell * 3).testTag("star-trend")
                ) {
                    val unit = size.minDimension / side
                    withTransform({
                        scale(if (frame.flipH) -1f else 1f, if (frame.flipV) -1f else 1f, center)
                        rotate(frame.rotation.toFloat(), center)
                    }) {
                        samples.forEachIndexed { index, value ->
                            val fraction = colorsForTrend?.getOrNull(index)?.jsonPrimitive?.floatOrNull
                                ?: if (ceiling > floor) ((value.jsonPrimitive.double - floor) / (ceiling - floor)).toFloat() else .5f
                            drawRect(lerp(low, high, fraction.coerceIn(0f, 1f)),
                                center + Offset((index % side - side / 2f) * unit, (index / side - side / 2f) * unit),
                                androidx.compose.ui.geometry.Size(unit + .5f, unit + .5f))
                        }
                    }
                }
                Text(stringResource(Res.string.star_trend_note), style = MaterialTheme.typography.bodySmall)
            } else {
                for (row in 0..2) Row(Modifier.fillMaxWidth()) {
                    for (column in 0..2) {
                        val rect = layout.regions.firstOrNull { it.display == row * 3 + column } ?: continue
                        val region = regions.firstOrNull { it.integer("index") == rect.index }
                        val value = values?.getOrNull(rect.index)?.jsonPrimitive?.doubleOrNull
                        val tint = colors?.getOrNull(rect.index)?.jsonPrimitive?.floatOrNull
                        val count = (if (metric == "hfr" || model != null) region?.integer("validStars")
                            else region?.integer(metric + "Count")) ?: 0
                        val angle = region?.obj("direction")?.dbl("angleDeg")
                        val foreground = if (tint != null && tint > .55f) contrastInk else ink
                        val color = if (tint == null) low.copy(alpha = .35f) else lerp(low, high, tint)
                        Box(Modifier.weight(1f).padding(2.dp).background(color, RoundedCornerShape(8.dp))
                            .clickable {
                                val star = stars.firstOrNull { it.integer("region") == rect.index && it.dbl(metric) != null }
                                val point = if (star != null) CropPosition(star.dbl("x")!!.toInt(), star.dbl("y")!!.toInt(),
                                    region = rect.index) else rect.center(tile = false)
                                pick(point, star)
                            }.testTag("star-region-${rect.index}").heightIn(min = minCell),
                            contentAlignment = Alignment.Center) {
                            if (value == null) Canvas(Modifier.matchParentSize().padding(6.dp)) {
                                val d = 9.dp.toPx()
                                var x = 0f
                                while (x < size.width + size.height) {
                                    drawLine(ink.copy(alpha = .11f),
                                        Offset(x.coerceAtMost(size.width), (x - size.width).coerceAtLeast(0f)),
                                        Offset((x - size.height).coerceAtLeast(0f), x.coerceAtMost(size.height)), 1.dp.toPx())
                                    x += d
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(4.dp)) {
                                if (directions && angle != null) Canvas(Modifier.size(30.dp, 23.dp)) {
                                    axis(frame.displayAxis(angle).toFloat(), center, 11.dp.toPx(), foreground)
                                }
                                Text(value.formatted(if (metric == "eccentricity") 3 else 2),
                                    style = MaterialTheme.typography.titleMedium, color = foreground)
                                Text(stringResource(Res.string.star_cell_count, count),
                                    style = MaterialTheme.typography.labelSmall, color = foreground)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(distribution?.dbl("min").formatted(), style = MaterialTheme.typography.labelMedium)
                Canvas(Modifier.weight(1f).height(8.dp).padding(horizontal = 6.dp)) {
                    drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(low, high)))
                }
                Text(distribution?.dbl("max").formatted() + suffix, style = MaterialTheme.typography.labelMedium)
                Text("   ${distribution?.integer("validRegions") ?: 0}/9",
                    style = MaterialTheme.typography.labelMedium)
            }
            if (distribution != null) Comparison(distribution, suffix)
        }
    }
}

@Composable
private fun Comparison(delta: JsonObject, suffix: String) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("leftRight" to Res.string.star_lr, "topBottom" to Res.string.star_tb, "cornerCenter" to Res.string.star_cc)
            .forEach { (key, text) ->
                delta.dbl(key)?.let {
                    Text(stringResource(text) + " " + it.formatted() + suffix, style = MaterialTheme.typography.bodySmall)
                }
            }
    }
    Text(stringResource(if (delta.str("reason") == "within_scatter") Res.string.star_low_spread
        else when (delta.str("advice")) {
            "collect_more_stars" -> Res.string.star_more_stars
            "compare_left_right" -> Res.string.star_sides
            "compare_top_bottom" -> Res.string.star_edges
            "compare_corners" -> Res.string.star_corners
            else -> Res.string.star_same_setup
        }), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun MeasureLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

// The image canvas rotates first and then mirrors across the display axes.
// An unoriented line repeats every half turn. CSV retains source coordinates.
internal fun StarFrame.displayAxis(angle: Double): Double {
    val rotated = angle + rotation
    return ((if (flipH != flipV) -rotated else rotated) % 180.0 + 180.0) % 180.0
}

@Composable
internal fun FieldReport(
    report: JsonObject?, data: JsonObject?, frame: StarFrame, model: String?, measuring: Boolean,
    failed: Boolean, selected: JsonObject?, onFast: () -> Unit, onRetry: () -> Unit, cancel: () -> Unit
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
        .testTag("star-report"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.star_details), style = MaterialTheme.typography.titleLarge)
        if (measuring) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(Res.string.star_measuring))
            InspectionAction(cancel) { Text(stringResource(Res.string.star_stop)) }
        }
        if (!measuring && (failed || data == null || data.interruptedMeasurement())) {
            Text(stringResource(if (data?.str("status") == "timeout") Res.string.star_measure_timeout
                else Res.string.star_failed))
            InspectionAction(onRetry, Modifier.testTag("star-retry-measure")) { Text(stringResource(Res.string.star_retry)) }
        }
        if (selected != null) {
            Text(stringResource(Res.string.star_star), style = MaterialTheme.typography.titleSmall)
            if (selected.str("reason") != null) Text(stringResource(rejection(selected.str("reason"))))
            MeasureLine(stringResource(Res.string.star_peak), selected.dbl("peak").formatted(1))
            MeasureLine(stringResource(Res.string.star_flux), selected.dbl("flux").formatted(1))
            if (selected.dbl("hfr") != null) MeasureLine("HFR", selected.quantity("hfr") + " px")
            MeasureLine(stringResource(fieldName("fwhm", selected.dbl("fwhmMajor") != null)),
                selected.quantity("fwhm") + " px")
            if (selected.dbl("fwhmMajor") != null) MeasureLine(stringResource(Res.string.star_axes),
                selected.quantity("fwhmMajor") + " / " + selected.quantity("fwhmMinor") + " px")
            MeasureLine(stringResource(fieldName("eccentricity", selected.dbl("fwhmMajor") != null)),
                selected.quantity("eccentricity"))
            selected.dbl("angleDeg")?.let {
                MeasureLine(stringResource(Res.string.star_axis_label), frame.displayAxis(it).formatted(1) + "°")
            }
            selected.dbl("residual")?.let { MeasureLine(stringResource(Res.string.star_residual), it.formatted(4)) }
            HorizontalDivider()
        }
        if (report != null) {
            Text(stringResource(Res.string.star_scope) + " · ${frame.width} × ${frame.height} px",
                style = MaterialTheme.typography.titleSmall)
            Text(stringResource(Res.string.star_count, report.integer("detected") ?: 0,
                report.integer("sampled") ?: 0, report.integer("validStars") ?: 0),
                style = MaterialTheme.typography.bodyMedium)
            listOf("hfr", "fwhm", "eccentricity").forEach { name ->
                val unit = if (name == "eccentricity") "" else " px"
                val n = report.integer(if (name == "hfr") "validStars" else name + "Count") ?: 0
                MeasureLine(stringResource(fieldName(name, false)) + " · $n", report.quantity(name) + unit)
                report.dbl(name + "Mad")?.let { MeasureLine("MAD", it.formatted(3) + unit) }
            }
            report.obj("rejected")?.forEach { (key, raw) ->
                val count = raw.jsonPrimitive.intOrNull ?: 0
                if (count > 0) MeasureLine(stringResource(rejection(key)), count.toString())
            }
            if (model != null && data != null && !data.interruptedMeasurement()) {
                HorizontalDivider()
                Text(stringResource(if (model == "gaussian") Res.string.star_model_gaussian
                        else Res.string.star_model_moffat), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(Res.string.star_fit_count, data.integer("validStars") ?: 0,
                    data.integer("attempted") ?: 0))
                if (data.str("status") == "valid") {
                    MeasureLine("FWHM", data.quantity("fwhm") + " px")
                    MeasureLine(stringResource(Res.string.star_e_short), data.quantity("eccentricity"))
                    MeasureLine(stringResource(Res.string.star_residual), data.dbl("residual").formatted(4))
                } else Text(stringResource(rejection(data.str("reason"))))
                data.obj("rejected")?.forEach { (reason, count) ->
                    if ((count.jsonPrimitive.intOrNull ?: 0) > 0)
                        MeasureLine(stringResource(rejection(reason)), count.toString())
                }
                InspectionAction(onFast) { Text(stringResource(Res.string.star_model_fast)) }
            }
            data?.obj("direction")?.dbl("angleDeg")?.let {
                MeasureLine(stringResource(Res.string.star_axis_label), frame.displayAxis(it).formatted(1) + "°")
                Text(stringResource(Res.string.star_aligned), style = MaterialTheme.typography.bodySmall)
            }
            if (!measuring && !failed && data != null && !data.interruptedMeasurement()) {
                StarCsvExport(frame, report, model)
            }
        }
    }
}
