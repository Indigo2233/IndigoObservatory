package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.screens.AutofocusCurveChart
import org.jetbrains.compose.resources.stringResource

@Composable
private fun area(index: Int): String = stringResource(when (index) {
    0 -> Res.string.focus_field_region_0
    2 -> Res.string.focus_field_region_2
    6 -> Res.string.focus_field_region_6
    8 -> Res.string.focus_field_region_8
    else -> Res.string.focus_field_region_4
})

@Composable
private fun issue(reason: String?) = stringResource(when (reason) {
    "simulated" -> Res.string.focus_field_simulated
    "cancelled", "stopped" -> Res.string.focus_field_cancelled
    "disconnected" -> Res.string.focus_field_offline
    "timeout", "time_budget" -> Res.string.focus_field_timeout
    "memory_budget" -> Res.string.focus_field_memory
    "incomplete_field" -> Res.string.focus_field_crop
    "unsupported_format" -> Res.string.focus_field_format
    "failed", "interrupted" -> Res.string.focus_field_aborted
    "validation_failed" -> Res.string.focus_field_validation
    "invalid_position" -> Res.string.focus_field_position
    "non_monotonic" -> Res.string.focus_field_direction_changed
    "missing_metadata" -> Res.string.focus_field_metadata
    "setup_changed" -> Res.string.focus_field_setup
    "incomplete_regions" -> Res.string.focus_field_partial
    "too_few_samples", "degenerate_positions" -> Res.string.focus_field_few
    "insufficient_stars", "few_stars" -> Res.string.focus_field_stars
    "star_mismatch" -> Res.string.focus_field_changed
    "minimum_not_bracketed" -> Res.string.focus_field_range
    "zero_variance", "insufficient_hfr_rise" -> Res.string.focus_field_flat
    "invalid_parameters", "predicted_minimum_too_low", "r_squared_below_threshold", "uncertain_minimum" ->
        Res.string.focus_field_fit
    else -> Res.string.focus_field_unavailable
})

private fun FocusReading.label(): String =
    formatDecimal(steps, 1) + " ± " + formatDecimal(sigma, 2)

@Composable
internal fun FocusOverview(report: FocusFieldReport, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val direction = when (report.direction) {
        "inward" -> stringResource(Res.string.focus_field_inward)
        "outward" -> stringResource(Res.string.focus_field_outward)
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().testTag("focus-field-overview").verticalScroll(rememberScrollState())
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            listOfNotNull(
                stringResource(Res.string.focus_field_scan, report.positions, report.sampleCount), direction
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
        )
        val reason = report.reason
        if (reason != null) Text(
            issue(reason), Modifier.testTag("focus-field-reason"), style = MaterialTheme.typography.bodyMedium
        )
        if (report.leftRight != null || report.topBottom != null) {
            Text(
                stringResource(Res.string.focus_field_differences),
                Modifier.testTag("focus-field-plane"),
                style = MaterialTheme.typography.titleSmall
            )
            report.leftRight?.let { Difference(stringResource(Res.string.focus_field_right), it) }
            report.topBottom?.let { Difference(stringResource(Res.string.focus_field_bottom), it) }
            report.cornerCenter?.let { Difference(stringResource(Res.string.focus_field_corner), it) }
            report.diagonal?.let { Difference(stringResource(Res.string.focus_field_diagonal), it) }
            if (report.repeatStatus != null) {
                val repeat = when (report.repeatStatus) {
                    "consistent" -> stringResource(Res.string.focus_field_consistent, report.repeatCount)
                    "different" -> stringResource(Res.string.focus_field_different, report.repeatCount)
                    else -> stringResource(Res.string.focus_field_repeat)
                }
                Text(
                    repeat, Modifier.testTag("focus-field-repeat"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (report.repeatStatus == "different") colors.error else colors.onSurfaceVariant
                )
            }
            HorizontalDivider()
        }
        if (report.regions.isNotEmpty()) {
            Text(stringResource(Res.string.focus_field_best), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RegionTile(report, 0, select, Modifier.weight(1f))
                RegionTile(report, 2, select, Modifier.weight(1f))
            }
            RegionTile(report, 4, select, Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(.55f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RegionTile(report, 6, select, Modifier.weight(1f))
                RegionTile(report, 8, select, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Difference(name: String, value: FocusReading) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value.label(), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun RegionTile(report: FocusFieldReport, index: Int, select: (Int) -> Unit, modifier: Modifier) {
    val region = report.regions[index]
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = { select(index) }, enabled = region != null,
        modifier = modifier.testTag("focus-field-region-$index"),
        color = if (region?.best == null) colors.surfaceVariant else colors.primaryContainer,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(area(index), style = MaterialTheme.typography.labelMedium)
            Text(
                region?.best?.label() ?: "–", style = MaterialTheme.typography.titleSmall
            )
        }
    }
}

@Composable
internal fun FocusRegionDetail(region: FocusRegion) {
    val curve = region.curve
    val rejected = curve.fit?.rejectedPositions.orEmpty()
    LazyColumn(
        Modifier.fillMaxWidth().testTag("focus-field-detail"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item {
            Text(area(region.index), style = MaterialTheme.typography.titleMedium)
            val best = region.best
            if (best == null) {
                Text(issue(region.reason), Modifier.testTag("focus-field-region-reason"))
            } else {
                Difference(stringResource(Res.string.focus_field_best), best)
            }
        }
        if (curve.samples.isNotEmpty()) {
            item { AutofocusCurveChart(curve) }
            item { Text(stringResource(Res.string.focus_field_samples), style = MaterialTheme.typography.titleSmall) }
            items(curve.samples) { sample ->
                val excluded = sample.position in rejected
                val reading = formatDecimal(sample.hfr, 2) + " ± " + formatDecimal(sample.uncertainty, 2) + " px"
                Text(
                    listOfNotNull(
                        sample.position.toString(), reading,
                        stringResource(Res.string.seq_history_valid_stars, sample.stars),
                        if (excluded) stringResource(Res.string.focus_field_rejected) else null
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (excluded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        if (region.omitted.isNotEmpty()) {
            item { Text(stringResource(Res.string.focus_field_skipped), style = MaterialTheme.typography.titleSmall) }
            items(region.omitted) { (position, reason) ->
                Text("$position · ${issue(reason)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
