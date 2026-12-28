package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max

/** Shared preview focus assist, migrated from the Android FocusAssistOverlay. */
@Composable
fun SharedFocusAssistOverlay(
    bitmap: ImageBitmap?,
    selection: PreviewFocusSelection?,
    planned: Roi?,
    target: PreviewFocusTarget,
    samples: List<PreviewFocusReading>,
    available: Boolean,
    autoExposure: Boolean,
    onTargetChange: (PreviewFocusTarget) -> Unit,
    onApply: () -> Unit,
    onReselect: () -> Unit,
    onResetScale: () -> Unit,
    onDismiss: () -> Unit,
    onChangeSize: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    var collapsed by rememberSaveable(selection != null) { mutableStateOf(false) }
    var showDialog by rememberSaveable(selection != null) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val measuring = selection != null
    val region = selection?.region ?: planned
    val validFrame = available && bitmap != null && selection != null || planned != null && bitmap != null
    BoxWithConstraints(modifier.widthIn(max = 300.dp)) {
        val panelWidth = maxWidth
        val compact = panelWidth < 220.dp || maxHeight < 200.dp
        Surface(shape = shape, color = colors.surface.copy(alpha = .94f)) {
            if (!available) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.capture_focus_unavailable),
                        modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall
                    )
                    CloseFocus(onDismiss)
                }
            } else if (!measuring) {
                FocusSelectionBar(
                    target, region, validFrame, panelWidth < 245.dp, panelWidth < 155.dp,
                    onChangeSize, onTargetChange, onApply, onDismiss
                )
            } else if (compact || collapsed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { if (compact) showDialog = true else collapsed = false },
                        modifier = Modifier.testTag("focus-show-curves"),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(stringResource(Res.string.capture_focus_show))
                    }
                    if (panelWidth >= 140.dp) CloseFocus(onDismiss)
                }
            } else {
                FocusReadout(
                    target, samples, autoExposure, onReselect, onResetScale, onDismiss,
                    onCollapse = { collapsed = true }
                )
            }
        }
    }
    if (measuring && showDialog) {
        Dialog(onDismissRequest = { showDialog = false }) {
            Surface(shape = shape) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    FocusReadout(
                        target, samples, autoExposure,
                        onReselect = { showDialog = false; onReselect() },
                        onReset = onResetScale,
                        onDismiss = { showDialog = false },
                        onCollapse = null
                    )
                    TextButton(
                        onClick = { showDialog = false; onDismiss() },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(stringResource(Res.string.capture_focus_finish))
                    }
                }
            }
        }
    }
}

@Composable
private fun CloseFocus(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(Icons.Default.Close, stringResource(Res.string.close), Modifier.size(18.dp))
    }
}

@Composable
private fun FocusSelectionBar(
    target: PreviewFocusTarget,
    region: Roi?,
    canApply: Boolean,
    compact: Boolean,
    narrow: Boolean,
    onSize: (() -> Unit)?,
    onTarget: (PreviewFocusTarget) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val targetLabel = stringResource(
        if (target == PreviewFocusTarget.STAR) Res.string.capture_focus_select_star
        else Res.string.capture_focus_select_planet
    )
    val sizeLabel = region?.let { stringResource(Res.string.capture_focus_region, it.width, it.height) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 2.dp)) {
        Box {
            if (narrow) {
                IconButton(
                    onClick = { menu = true },
                    modifier = Modifier.size(36.dp).testTag("focus-target")
                ) {
                    Icon(Icons.Default.Tune, targetLabel, Modifier.size(18.dp))
                }
            } else {
                TextButton(
                    onClick = { menu = true },
                    modifier = Modifier.testTag("focus-target"),
                    contentPadding = PaddingValues(horizontal = 5.dp)
                ) {
                    Text(targetLabel, style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Default.ArrowDropDown, null, Modifier.size(16.dp))
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                for (choice in PreviewFocusTarget.entries) {
                    val label = stringResource(
                        if (choice == PreviewFocusTarget.STAR) Res.string.capture_focus_star
                        else Res.string.capture_focus_planet
                    )
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { menu = false; onTarget(choice) },
                        trailingIcon = { if (choice == target) Icon(Icons.Default.Check, null) }
                    )
                }
                if (compact && sizeLabel != null && onSize != null) {
                    DropdownMenuItem(
                        text = { Text(sizeLabel) },
                        onClick = { menu = false; onSize() },
                        modifier = Modifier.testTag("focus-size")
                    )
                }
                if (narrow) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.capture_focus_finish)) },
                        onClick = { menu = false; onDismiss() }
                    )
                }
            }
        }
        if (!compact && sizeLabel != null && onSize != null) {
            TextButton(
                onClick = onSize,
                modifier = Modifier.testTag("focus-size"),
                contentPadding = PaddingValues(horizontal = 3.dp)
            ) {
                Text(sizeLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
        if (narrow) {
            FilledTonalIconButton(
                onClick = onApply,
                enabled = canApply,
                modifier = Modifier.size(36.dp).testTag("focus-apply")
            ) {
                Icon(Icons.Default.Check, stringResource(Res.string.capture_focus_apply), Modifier.size(18.dp))
            }
        } else {
            FilledTonalButton(
                onClick = onApply,
                enabled = canApply,
                modifier = Modifier.testTag("focus-apply"),
                contentPadding = PaddingValues(horizontal = 8.dp),
                shape = MaterialTheme.shapes.small
            ) {
                Text(stringResource(Res.string.capture_focus_apply))
            }
            CloseFocus(onDismiss)
        }
    }
}

@Composable
private fun FocusReadout(
    target: PreviewFocusTarget,
    samples: List<PreviewFocusReading>,
    autoExposure: Boolean,
    onReselect: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onCollapse: (() -> Unit)?
) {
    Column(Modifier.widthIn(max = 340.dp).padding(start = 8.dp, end = 4.dp, bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onReselect,
                modifier = Modifier.testTag("focus-reselect"),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(stringResource(Res.string.capture_focus_reselect))
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = onReset,
                enabled = samples.isNotEmpty(),
                modifier = Modifier.testTag("focus-reset"),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(stringResource(Res.string.capture_focus_reset))
            }
            if (onCollapse != null) {
                IconButton(onClick = onCollapse, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.ExpandMore,
                        stringResource(Res.string.capture_focus_hide),
                        Modifier.size(18.dp)
                    )
                }
            }
            CloseFocus(onDismiss)
        }
        val star = target == PreviewFocusTarget.STAR
        val detail = remember(samples) { samples.map { it.detail } }
        val brightness = remember(samples) { samples.map { it.brightnessPercent } }
        PreviewFocusCurve(
            detail,
            stringResource(if (star) Res.string.capture_focus_hfd else Res.string.capture_focus_sharpness),
            if (star) " px" else "",
            false,
            ObservatoryTheme.colors.status.ready,
            onReset,
            Modifier.testTag("focus-detail-curve")
        )
        PreviewFocusCurve(
            brightness,
            stringResource(Res.string.capture_focus_peak),
            "%",
            true,
            MaterialTheme.colorScheme.primary,
            onReset,
            Modifier.testTag("focus-brightness-curve")
        )
        val issue = samples.lastOrNull()?.issue
        val lastBrightness = samples.lastOrNull()?.brightnessPercent
        val hint = when (issue) {
            PreviewFocusIssue.NO_SIGNAL -> stringResource(
                if (target == PreviewFocusTarget.STAR) Res.string.capture_focus_no_star
                else Res.string.capture_focus_no_planet
            )
            PreviewFocusIssue.SATURATED -> stringResource(Res.string.capture_focus_saturated)
            PreviewFocusIssue.INVALID_FRAME -> stringResource(Res.string.capture_focus_invalid)
            null -> when {
                samples.isEmpty() -> stringResource(Res.string.capture_focus_wait)
                autoExposure && lastBrightness != null ->
                    stringResource(Res.string.capture_focus_auto_exposure)
                else -> null
            }
        }
        Text(
            hint ?: stringResource(Res.string.capture_focus_window, PreviewFocusTrace.MAX_SAMPLES),
            style = MaterialTheme.typography.labelSmall,
            color = if (issue == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
        )
    }
}

@Composable
private fun PreviewFocusCurve(
    values: List<Float?>,
    label: String,
    unit: String,
    percent: Boolean,
    color: Color,
    onReset: () -> Unit,
    modifier: Modifier
) {
    val range = remember(values, percent) { previewFocusPlotRange(values, percent) }
    val value = values.lastOrNull()?.takeIf(Float::isFinite)
    val reset = stringResource(Res.string.capture_focus_reset)
    Column(
        modifier.fillMaxWidth().clickable(enabled = values.isNotEmpty(), onClickLabel = reset, onClick = onReset)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = color)
            Text(
                value?.let { formatFocusValue(it) + unit } ?: "—",
                style = MaterialTheme.typography.labelSmall
            )
        }
        Row(
            Modifier.fillMaxWidth().height(32.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val guide = MaterialTheme.colorScheme.outlineVariant
            Canvas(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 3.dp, vertical = 3.dp)) {
                drawLine(guide, Offset.Zero, Offset(size.width, 0f))
                drawLine(guide, Offset(0f, size.height), Offset(size.width, size.height))
                if (range == null) return@Canvas
                val stride = size.width / (PreviewFocusTrace.MAX_SAMPLES - 1)
                var previous: Offset? = null
                values.forEachIndexed { index, sample ->
                    if (sample == null || !sample.isFinite()) {
                        previous = null
                    } else {
                        val x = size.width - (values.lastIndex - index) * stride
                        val y = size.height * (range.endInclusive - sample) /
                            (range.endInclusive - range.start)
                        val point = Offset(x, y)
                        previous?.let { drawLine(color, it, point, 1.5.dp.toPx()) }
                        if (previous == null || index == values.lastIndex) {
                            drawCircle(color, 1.7.dp.toPx(), point)
                        }
                        previous = point
                    }
                }
            }
            if (range != null) {
                Column(
                    Modifier.padding(horizontal = 3.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    Text(formatFocusValue(range.endInclusive), style = MaterialTheme.typography.labelSmall)
                    Text(formatFocusValue(range.start), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun formatFocusValue(value: Float): String {
    val rounded = kotlin.math.round(value * 100f) / 100f
    val text = rounded.toString()
    val dot = text.indexOf('.')
    return when {
        dot < 0 -> "$text.00"
        text.length - dot - 1 >= 2 -> text.substring(0, dot + 3)
        text.length - dot - 1 == 1 -> "${text}0"
        else -> text
    }
}

/** Scale each trace to its visible finite observations, including a flat-trace margin. */
fun previewFocusPlotRange(values: List<Float?>, percent: Boolean): ClosedFloatingPointRange<Float>? {
    var low = Float.POSITIVE_INFINITY
    var high = Float.NEGATIVE_INFINITY
    for (value in values) {
        if (value == null || !value.isFinite()) continue
        low = minOf(low, value)
        high = maxOf(high, value)
    }
    if (low > high) return null
    val margin = max((high - low) * .08f, .02f)
    val upper = if (percent) (high + margin).coerceAtMost(100f) else high + margin
    return (low - margin).coerceAtLeast(0f)..upper
}
