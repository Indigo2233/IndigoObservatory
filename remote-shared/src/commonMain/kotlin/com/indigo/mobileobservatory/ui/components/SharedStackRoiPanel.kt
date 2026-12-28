package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.camera.CameraBinningOptions
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.ui.screens.stackMessage
import kotlin.math.ceil
import kotlin.math.min

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SharedStackRoiPanel(
    context: StackRoiPanelUi, showBinning: Boolean,
    showTitle: Boolean = !showBinning,
    onBin: (Int) -> Unit,
    plan: @Composable (StackRoiChoice) -> StackRoiPlan?,
    onApply: (Roi, StackRoiChoice) -> Boolean
) {
    val application = context.application
    var aspect by rememberSaveable { mutableStateOf(StackRoiAspect.SENSOR) }
    var details by rememberSaveable { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    val current = context.current
    var centerX by rememberSaveable(context.sensorWidth, context.hardwareBin, current) {
        mutableDoubleStateOf(current.x + current.width / 2.0)
    }
    var centerY by rememberSaveable(context.sensorHeight, context.hardwareBin, current) {
        mutableDoubleStateOf(current.y + current.height / 2.0)
    }
    val choice = StackRoiChoice(aspect, centerX, centerY)
    val advice = plan(choice)
    val maximum = advice?.maximum
    val issue = advice?.issue
    val software = context.softwareBin.coerceAtLeast(1)
    val applying = application.phase == StackRoiApplyPhase.APPLYING
    Column(Modifier.fillMaxWidth().testTag("stack-roi-planner"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showTitle) Text(stringResource(Res.string.stack_roi_title), style = MaterialTheme.typography.titleSmall)
        if (showBinning) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Bin", modifier = Modifier.align(Alignment.CenterVertically))
            CameraBinningOptions.forEach { bin ->
                FilterChip(selected = context.hardwareBin * software == bin,
                    enabled = context.blockedReason == null && !applying, onClick = { onBin(bin) }, label = { Text("$bin×") }, shape = MaterialTheme.shapes.small)
            }
        }
        Text(stringResource(Res.string.stack_roi_bins, context.hardwareBin, software), style = MaterialTheme.typography.labelMedium)
        Text(stringResource(Res.string.stack_roi_current, current.width, current.height, current.width / software, current.height / software),
            style = MaterialTheme.typography.bodySmall)
        if (advice != null) Text(if (issue == null) stringResource(Res.string.stack_roi_fits) else stackMessage(issue),
            color = if (issue == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StackRoiAspect.entries.forEach { choice ->
                FilterChip(selected = aspect == choice, onClick = { aspect = choice },
                    modifier = Modifier.testTag("stack-roi-aspect-${choice.name}"),
                    label = { Text(when (choice) {
                        StackRoiAspect.SENSOR -> stringResource(Res.string.stack_roi_sensor_ratio)
                        StackRoiAspect.SQUARE -> "1:1"
                        StackRoiAspect.FOUR_THREE -> "4:3"
                        StackRoiAspect.SIXTEEN_NINE -> "16:9"
                    }) }, shape = MaterialTheme.shapes.small)
            }
        }
        val outline = MaterialTheme.colorScheme.outline
        val currentColor = if (issue == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
        val maxColor = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxWidth().height(156.dp).testTag("stack-roi-frame")
            .pointerInput(context.sensorWidth, context.sensorHeight, context.hardwareBin, current) {
                detectTapGestures { point ->
                    val scale = min(size.width.toFloat() / context.sensorWidth, size.height.toFloat() / context.sensorHeight)
                    val left = (size.width - context.sensorWidth * scale) / 2
                    val top = (size.height - context.sensorHeight * scale) / 2
                    centerX = ((point.x - left) / scale).toDouble().coerceIn(0.0, context.sensorWidth.toDouble())
                    centerY = ((point.y - top) / scale).toDouble().coerceIn(0.0, context.sensorHeight.toDouble())
                }
            }) {
            val scale = min(size.width / context.sensorWidth, size.height / context.sensorHeight)
            val origin = Offset((size.width - context.sensorWidth * scale) / 2, (size.height - context.sensorHeight * scale) / 2)
            drawRect(outline, origin, Size(context.sensorWidth * scale, context.sensorHeight * scale), style = Stroke(1.dp.toPx()))
            fun topLeft(roi: Roi) = origin + Offset(roi.x * scale, roi.y * scale)
            fun strokeRect(roi: Roi): androidx.compose.ui.geometry.Rect {
                val rect = androidx.compose.ui.geometry.Rect(
                    topLeft(roi),
                    Size(roi.width * scale, roi.height * scale)
                )
                return RoiEditing.insetStrokeRect(rect, 2.dp.toPx())
            }
            val currentStroke = strokeRect(current)
            drawRect(currentColor, currentStroke.topLeft, currentStroke.size, style = Stroke(2.dp.toPx()))
            maximum?.let { roi ->
                drawRect(maxColor.copy(alpha = .12f), topLeft(roi), Size(roi.width * scale, roi.height * scale))
                val stroke = strokeRect(roi)
                drawRect(maxColor, stroke.topLeft, stroke.size,
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 5.dp.toPx()))))
            }
        }
        Text(stringResource(Res.string.stack_roi_frame_hint), style = MaterialTheme.typography.labelSmall)
        if (maximum != null) {
            Text(stringResource(Res.string.stack_roi_maximum, maximum.width, maximum.height),
                modifier = Modifier.testTag("stack-roi-maximum"), color = maxColor, style = MaterialTheme.typography.titleSmall)
            Button(onClick = { changed = !onApply(maximum, choice) }, enabled = !applying && context.blockedReason == null && maximum != current,
                modifier = Modifier.fillMaxWidth().testTag("stack-roi-apply"), shape = MaterialTheme.shapes.small) { Text(stringResource(Res.string.stack_roi_apply)) }
        } else if (advice != null) Text(stringResource(Res.string.stack_roi_unavailable), style = MaterialTheme.typography.bodySmall)
        when (application.phase) {
            StackRoiApplyPhase.APPLYING -> Text(stringResource(Res.string.stack_roi_applying), Modifier.testTag("stack-roi-result"))
            StackRoiApplyPhase.APPLIED -> Text(stringResource(Res.string.stack_roi_applied), Modifier.testTag("stack-roi-result"),
                color = MaterialTheme.colorScheme.primary)
            StackRoiApplyPhase.FAILED -> Text(when (application.reason) {
                "roi_apply_failed" -> stringResource(Res.string.stack_roi_failed)
                "roi_calibration_selected" -> stringResource(Res.string.stack_roi_calibration_locked)
                "roi_capture_busy" -> stringResource(Res.string.stack_roi_capture_busy)
                else -> stackMessage(application.reason)
            }, Modifier.testTag("stack-roi-result"), color = MaterialTheme.colorScheme.error)
            StackRoiApplyPhase.IDLE -> if (changed) Text(stringResource(Res.string.stack_roi_changed), color = MaterialTheme.colorScheme.error)
        }
        context.blockedReason?.takeIf { !applying && application.phase != StackRoiApplyPhase.FAILED }?.let { reason ->
            Text(when (reason) {
                "roi_calibration_selected" -> stringResource(Res.string.stack_roi_calibration_locked)
                "roi_capture_busy" -> stringResource(Res.string.stack_roi_capture_busy)
                else -> stackMessage(reason)
            },
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { details = !details }) {
            Text(stringResource(Res.string.stack_roi_why))
            Icon(if (details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
        if (details && advice != null) {
            fun mib(value: Long) = ceil(value / 1048576.0).toLong()
            Text(stringResource(Res.string.stack_roi_memory, mib(advice.workingBytes), mib(advice.budgetBytes),
                mib(advice.totalBytes), mib(advice.systemBudgetBytes)), style = MaterialTheme.typography.bodySmall)
            advice.maximumWorkingBytes?.let { Text(stringResource(Res.string.stack_roi_estimated_max, mib(it)), style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(Res.string.stack_roi_explanation), style = MaterialTheme.typography.bodySmall)
        }
    }
}
