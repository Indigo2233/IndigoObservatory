package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.camera.CaptureSelection
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource


enum class RecordLimitType { NONE, FRAMES, TIME }
data class RecordLimit(val type: RecordLimitType, val value: Int) {
    fun displayText(): String = when (type) {
        RecordLimitType.NONE -> "∞"
        RecordLimitType.FRAMES -> "${value}f"
        RecordLimitType.TIME -> formatRecordLimitDuration(value)
    }
}


private fun formatRecordDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSeconds / 3600L
    val m = totalSeconds % 3600L / 60L
    val s = totalSeconds % 60L
    return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
}

private fun formatRecordDecimal(value: Double): String {
    val rounded = kotlin.math.round(value * 10.0) / 10.0
    val text = rounded.toString()
    return if (text.contains('.')) text else "$text.0"
}

private fun formatRecordBytes(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "${formatRecordDecimal(bytes / 1_073_741_824.0)} GB"
    bytes >= 1_048_576L -> "${formatRecordDecimal(bytes / 1_048_576.0)} MB"
    bytes >= 1024L -> "${formatRecordDecimal(bytes / 1024.0)} KB"
    else -> "$bytes B"
}

private val FRAME_OPTIONS = listOf(500, 1000, 2000, 5000)
private val TIME_OPTIONS = listOf(5, 10, 20, 30, 60, 120, 300, 600)

const val MAX_CUSTOM_RECORD_FRAMES = 2_000_000_000
const val MAX_CUSTOM_RECORD_SECONDS = 99 * 3600 + 59 * 60 + 59

fun parseCustomRecordFrames(text: String): Int? =
    text.toIntOrNull()?.takeIf { it in 1..MAX_CUSTOM_RECORD_FRAMES }

fun parseCustomRecordDuration(hours: String, minutes: String, seconds: String): Int? {
    if (hours.any { !it.isDigit() } || minutes.any { !it.isDigit() } || seconds.any { !it.isDigit() }) return null
    val h = hours.ifEmpty { "0" }.toIntOrNull() ?: return null
    val m = minutes.ifEmpty { "0" }.toIntOrNull() ?: return null
    val s = seconds.ifEmpty { "0" }.toIntOrNull() ?: return null
    if (m !in 0..59 || s !in 0..59) return null
    val total = h.toLong() * 3600L + m * 60L + s
    return total.takeIf { it in 1..MAX_CUSTOM_RECORD_SECONDS.toLong() }?.toInt()
}

fun formatRecordLimitDuration(totalSeconds: Int): String {
    val h = totalSeconds / 3600
    val m = totalSeconds % 3600 / 60
    val s = totalSeconds % 60
    return when {
        h > 0 && (m > 0 || s > 0) -> "${h}h${m.toString().padStart(2, '0')}m${s.toString().padStart(2, '0')}s"
        h > 0 -> "${h}h"
        m > 0 && s > 0 -> "${m}m${s.toString().padStart(2, '0')}s"
        m > 0 -> "${m}m"
        else -> "${s}s"
    }
}

@Composable
private fun CustomFrameLimitDialog(
    initial: RecordLimit,
    onDismiss: () -> Unit,
    onConfirm: (RecordLimit) -> Unit
) {
    var text by remember {
        mutableStateOf(if (initial.type == RecordLimitType.FRAMES) initial.value.toString() else "")
    }
    val frames = parseCustomRecordFrames(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.observatory_record_custom_frame_limit_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter(Char::isDigit).take(10) },
                label = { Text(stringResource(Res.string.observatory_record_custom_frame_limit_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { frames?.let { onConfirm(RecordLimit(RecordLimitType.FRAMES, it)) } }
                ),
                supportingText = {
                    Text(stringResource(Res.string.observatory_record_custom_frame_limit_range, MAX_CUSTOM_RECORD_FRAMES))
                },
                isError = text.isNotEmpty() && frames == null,
                modifier = Modifier.fillMaxWidth().testTag("custom-frame-limit")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { frames?.let { onConfirm(RecordLimit(RecordLimitType.FRAMES, it)) } },
                enabled = frames != null
            ) { Text(stringResource(Res.string.observatory_record_apply_limit)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.observatory_record_cancel)) }
        }
    )
}

@Composable
private fun CustomDurationLimitDialog(
    initial: RecordLimit,
    onDismiss: () -> Unit,
    onConfirm: (RecordLimit) -> Unit
) {
    val initialSeconds = if (initial.type == RecordLimitType.TIME) initial.value else 0
    var hours by remember { mutableStateOf(if (initialSeconds > 0) (initialSeconds / 3600).toString() else "") }
    var minutes by remember {
        mutableStateOf(if (initialSeconds > 0) (initialSeconds % 3600 / 60).toString().padStart(2, '0') else "")
    }
    var seconds by remember {
        mutableStateOf(if (initialSeconds > 0) (initialSeconds % 60).toString().padStart(2, '0') else "")
    }
    val total = parseCustomRecordDuration(hours, minutes, seconds)
    val confirm = {
        val value = total
        if (value != null) onConfirm(RecordLimit(RecordLimitType.TIME, value))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.observatory_record_custom_duration_limit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    OutlinedTextField(
                        value = hours,
                        onValueChange = { hours = it.filter(Char::isDigit).take(2) },
                        label = { Text(stringResource(Res.string.observatory_record_duration_hours)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).testTag("custom-duration-hours")
                    )
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { minutes = it.filter(Char::isDigit).take(2) },
                        label = { Text(stringResource(Res.string.observatory_record_duration_minutes)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = minutes.any(Char::isDigit) && (minutes.toIntOrNull() ?: 60) !in 0..59,
                        modifier = Modifier.weight(1f).testTag("custom-duration-minutes")
                    )
                    OutlinedTextField(
                        value = seconds,
                        onValueChange = { seconds = it.filter(Char::isDigit).take(2) },
                        label = { Text(stringResource(Res.string.observatory_record_duration_seconds)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { confirm() }),
                        isError = seconds.any(Char::isDigit) && (seconds.toIntOrNull() ?: 60) !in 0..59,
                        modifier = Modifier.weight(1f).testTag("custom-duration-seconds")
                    )
                }
                Text(
                    if (total != null) stringResource(Res.string.observatory_record_custom_duration_summary, formatRecordLimitDuration(total))
                    else stringResource(Res.string.observatory_record_custom_duration_range),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (total != null) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            TextButton(onClick = confirm, enabled = total != null) {
                Text(stringResource(Res.string.observatory_record_apply_limit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.observatory_record_cancel)) }
        }
    )
}

@Composable
fun RecordLimitSelector(
    limit: RecordLimit,
    onSelect: (RecordLimit) -> Unit,
    liveFrameCount: Int?,
    liveExposureSeconds: Double?,
    limitPaused: Boolean,
    onContinueWithoutLimit: () -> Unit,
    enabled: Boolean = true,
    anchor: (@Composable (open: () -> Unit) -> Unit)? = null
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    var customFrames by remember(enabled) { mutableStateOf(false) }
    var customDuration by remember(enabled) { mutableStateOf(false) }

    if (customFrames) CustomFrameLimitDialog(
        initial = limit,
        onDismiss = { customFrames = false },
        onConfirm = { onSelect(it); customFrames = false }
    )
    if (customDuration) CustomDurationLimitDialog(
        initial = limit,
        onDismiss = { customDuration = false },
        onConfirm = { onSelect(it); customDuration = false }
    )
    
    Box {
        if (anchor != null) anchor { expanded = true }
        else CaptureSetting(
            label = stringResource(Res.string.observatory_record_limit_label), icon = Icons.Default.Timer,
            value = limit.displayText(),
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.testTag("record-limit")
        )
        
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            ObservatoryPopupBackHandler(enabled = expanded) { expanded = false }
            Column(
                Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.observatory_record_no_limit)) },
                    onClick = {
                        onSelect(RecordLimit(RecordLimitType.NONE, 0))
                        expanded = false
                    }
                )
                HorizontalDivider()
                Text(stringResource(Res.string.observatory_record_frames_header), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                FRAME_OPTIONS.forEach { f ->
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.observatory_record_frames_option, f)) },
                        onClick = {
                            onSelect(RecordLimit(RecordLimitType.FRAMES, f))
                            expanded = false
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.observatory_record_custom_frame_limit)) },
                    onClick = {
                        customFrames = true
                        expanded = false
                    }
                )
                HorizontalDivider()
                Text(stringResource(Res.string.observatory_record_duration_header), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                TIME_OPTIONS.forEach { t ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (t >= 60) stringResource(Res.string.observatory_record_duration_min, t / 60)
                                else stringResource(Res.string.observatory_record_duration_sec, t)
                            )
                        },
                        onClick = {
                            onSelect(RecordLimit(RecordLimitType.TIME, t))
                            expanded = false
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.observatory_record_custom_duration_limit)) },
                    onClick = {
                        customDuration = true
                        expanded = false
                    }
                )
                if (liveFrameCount != null || liveExposureSeconds != null) {
                    HorizontalDivider()
                    Text(
                        stringResource(
                            Res.string.observatory_record_record_limit_live_summary,
                            (liveFrameCount ?: 0).toString(),
                            formatRecordDecimal(liveExposureSeconds ?: 0.0)
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (limitPaused) {
                        Text(
                            stringResource(Res.string.observatory_record_capture_limit_paused_hint),
                            modifier = Modifier.padding(horizontal = 12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.observatory_record_capture_limit_continue)) },
                            onClick = {
                                onContinueWithoutLimit()
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FrameTypeSelector(
    frameType: CalibrationType?, enabled: Boolean, onFrameType: (CalibrationType?) -> Unit, modifier: Modifier
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    Box(modifier) {
        CaptureSetting(
            label = stringResource(Res.string.observatory_record_capture_frame_type_label), icon = Icons.Default.Layers,
            value = frameTypeLabel(frameType),
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag("record-frame-type")
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ObservatoryPopupBackHandler(enabled = expanded) { expanded = false }
            (listOf(null) + CalibrationType.entries).forEach { type ->
                DropdownMenuItem(text = { Text(frameTypeLabel(type)) }, onClick = {
                    onFrameType(type)
                    expanded = false
                }, trailingIcon = { if (frameType == type) Icon(Icons.Default.Check, null) })
            }
        }
    }
}

private val LocalCompactDock = staticCompositionLocalOf { false }

/** The caption and current value share one touch target. Long subject names cannot displace adjacent controls. */
@Composable
private fun CaptureSetting(
    label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: ImageVector, iconLabel: String = label, enabled: Boolean = true, opensLibrary: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val clickLabel = if (opensLibrary) stringResource(Res.string.observatory_record_wf_choose_target) else null
    val button = modifier.clip(MaterialTheme.shapes.small)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = clickLabel, onClick = onClick)
        .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 2.dp)
    val captionColor = if (enabled) colors.onSurfaceVariant else colors.onSurface.copy(alpha = 0.38f)
    val valueColor = if (enabled) colors.primary else colors.onSurface.copy(alpha = 0.38f)
    val arrow = if (opensLibrary) Icons.Default.ChevronRight else Icons.Default.ExpandMore
    if (LocalCompactDock.current) {
        Row(button, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = iconLabel, modifier = Modifier.size(16.dp), tint = captionColor)
            Text(value, style = MaterialTheme.typography.labelMedium, color = valueColor,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(IntrinsicSize.Max))
        }
        return
    }
    Column(
        modifier = button,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = captionColor, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(arrow, contentDescription = null, modifier = Modifier.size(14.dp), tint = captionColor)
        }
        Text(value, style = MaterialTheme.typography.labelLarge,
            color = valueColor,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(IntrinsicSize.Max))
    }
}

@Composable
private fun CaptureSettingsLayout(
    modifier: Modifier,
    limitValue: String, portrait: Boolean,
    subjectControls: @Composable RowScope.() -> Unit,
    outputControls: @Composable RowScope.() -> Unit,
    limitControl: @Composable RowScope.() -> Unit
) {
    BoxWithConstraints(modifier.testTag("record-settings")) {
        val density = LocalDensity.current
        val fontScale = density.fontScale.coerceAtLeast(1f)
        val measurer = rememberTextMeasurer()
        val limitText = measurer.measure(limitValue, MaterialTheme.typography.labelLarge, maxLines = 1)
        val limitWidth = maxOf(48.dp * fontScale, with(density) { limitText.size.width.toDp() } + 4.dp)
        // Four weighted cells (the subject gets 1.4 shares) and the full, possibly custom, limit.
        val minWidthForOneRow = 52.dp * fontScale * (3f + SUBJECT_WEIGHT) + limitWidth
        if (maxWidth < minWidthForOneRow) {
            val compact = !portrait && fontScale > 1.1f
            val style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
            val cellWidth = with(density) { measurer.measure("PSER", style, maxLines = 1).size.width.toDp() } +
                if (compact) 24.dp else 4.dp
            val ownLimitRow = cellWidth * 2 + limitWidth + (if (compact) 20.dp else 0.dp) > maxWidth
            CompositionLocalProvider(LocalCompactDock provides compact) {
                Column {
                    Row(Modifier.fillMaxWidth(), content = subjectControls)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        outputControls()
                        if (!ownLimitRow) limitControl()
                    }
                    if (ownLimitRow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, content = limitControl)
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                subjectControls()
                outputControls()
                limitControl()
            }
        }
    }
}

private const val SUBJECT_WEIGHT = 1.4f

@Composable
private fun frameTypeLabel(type: CalibrationType?): String = stringResource(when (type) {
    null -> Res.string.observatory_record_capture_frame_light
    CalibrationType.BIAS -> Res.string.observatory_record_capture_target_bias
    CalibrationType.DARK -> Res.string.observatory_record_capture_target_dark
    CalibrationType.FLAT -> Res.string.observatory_record_capture_target_flat
})

@Composable
fun captureTargetDisplayName(code: String): String = when (code) {
    "Jupiter" -> stringResource(Res.string.observatory_record_capture_target_jupiter)
    "Saturn" -> stringResource(Res.string.observatory_record_capture_target_saturn)
    "Mars" -> stringResource(Res.string.observatory_record_capture_target_mars)
    "Venus" -> stringResource(Res.string.observatory_record_capture_target_venus)
    "Mercury" -> stringResource(Res.string.observatory_record_capture_target_mercury)
    "Uranus" -> stringResource(Res.string.observatory_record_target_uranus)
    "Neptune" -> stringResource(Res.string.observatory_record_target_neptune)
    "Pluto" -> stringResource(Res.string.observatory_record_target_pluto)
    "Moon" -> stringResource(Res.string.observatory_record_capture_target_moon)
    "Sun" -> stringResource(Res.string.observatory_record_capture_target_sun)
    else -> code
}

@Composable
fun RecordBar(
    isRecording: Boolean,
    frameCount: Int,
    durationMs: Long,
    bytesWritten: Long,
    selection: CaptureSelection,
    captureFormatLabel: String,
    recordFormatLabel: String,
    recordLimit: RecordLimit,
    selectionEditable: Boolean,
    onFrameType: (CalibrationType?) -> Unit,
    onChooseTarget: () -> Unit,
    onStartRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onCapture: () -> Unit,
    onSelectCaptureFormat: (String) -> Unit,
    onSelectRecordFormat: (String) -> Unit,
    onSelectRecordLimit: (RecordLimit) -> Unit,
    modifier: Modifier = Modifier,
    portrait: Boolean,
    panelExpanded: Boolean,
    onOpenLibrary: () -> Unit = {},
    isFinalizing: Boolean = false,
    liveFrameCount: Int? = null,
    liveExposureSeconds: Double? = null,
    limitPaused: Boolean = false,
    canControl: Boolean = true,
    onContinueWithoutLimit: () -> Unit = {}
) {
    val actions: @Composable () -> Unit = {
        OutlinedIconButton(
            onClick = onCapture,
            enabled = canControl,
            modifier = Modifier.size(48.dp).testTag("record-capture")
        ) {
            Icon(Icons.Default.Camera, stringResource(Res.string.observatory_record_capture_desc), Modifier.size(22.dp))
        }
        OutlinedIconButton(onClick = if (isRecording) onStopRecord else onStartRecord,
            enabled = canControl && !isFinalizing, modifier = Modifier.size(48.dp).testTag("record-toggle")) {
            if (isFinalizing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else Icon(if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                stringResource(if (isRecording) Res.string.observatory_record_stop_recording else Res.string.observatory_record_start_recording),
                Modifier.size(30.dp), tint = MaterialTheme.colorScheme.error)
        }
    }
    if (!portrait && !panelExpanded) {
        Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
            if (isRecording) Text(formatRecordDuration(durationMs), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isFinalizing) Text(stringResource(Res.string.observatory_record_recording_finishing), Modifier.testTag("record-finalizing"),
                style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            actions()
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        val boundedHeight = constraints.hasBoundedHeight
        Column(Modifier.fillMaxWidth()) {
            if (!portrait) HorizontalDivider()
            // Pin the shutter row only inside a bounded panel; scrolling pages keep natural height.
            val settingsSpace = if (portrait || !boundedHeight) Modifier
            else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            Column(settingsSpace.fillMaxWidth().padding(horizontal = if (portrait) 12.dp else 4.dp)) {
            if (isFinalizing) Text(stringResource(Res.string.observatory_record_recording_finishing), Modifier.testTag("record-finalizing"),
                style = MaterialTheme.typography.labelMedium)
            else if (isRecording) Text(stringResource(Res.string.observatory_record_recording_status, formatRecordDuration(durationMs), frameCount,
                formatRecordBytes(bytesWritten)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            else CaptureSettingsLayout(Modifier.fillMaxWidth(), limitValue = recordLimit.displayText(), portrait = portrait, subjectControls = {
                FrameTypeSelector(selection.calibration, canControl && selectionEditable, onFrameType, Modifier.weight(1f))
                CaptureSetting(
                    label = stringResource(Res.string.observatory_record_target), icon = Icons.Default.StarOutline,
                    value = selection.targetName?.let { captureTargetDisplayName(it) } ?: stringResource(Res.string.observatory_record_select),
                    onClick = onChooseTarget, enabled = canControl && selectionEditable, opensLibrary = true,
                    modifier = Modifier.weight(SUBJECT_WEIGHT).testTag("record-target-selector")
                )
            }, outputControls = {
                CaptureFormatSelector(stringResource(Res.string.observatory_record_capture_photo_label), listOf("JPG", "FITS"),
                    captureFormatLabel, onSelectCaptureFormat, Modifier.weight(1f),
                    Icons.Default.Camera, stringResource(Res.string.observatory_record_capture_still_format), canControl)
                CaptureFormatSelector(stringResource(Res.string.observatory_record_capture_video_label), listOf("SER", "PSER", "MP4", "FITS"),
                    recordFormatLabel, onSelectRecordFormat, Modifier.weight(1f),
                    Icons.Default.Videocam, stringResource(Res.string.observatory_record_capture_motion_format), canControl)
            }, limitControl = {
                RecordLimitSelector(recordLimit, onSelectRecordLimit, liveFrameCount, liveExposureSeconds,
                    limitPaused, onContinueWithoutLimit, enabled = canControl)
            })
            }
            Row(Modifier.fillMaxWidth().padding(vertical = if (portrait) 4.dp else 0.dp),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onOpenLibrary, modifier = Modifier.size(48.dp).testTag("record-open-library")) {
                    Icon(Icons.Default.PhotoLibrary, stringResource(Res.string.observatory_record_wf_media))
                }
                actions()
            }
        }
    }
}

@Composable
private fun CaptureFormatSelector(
    label: String, formats: List<String>, selected: String, onSelect: (String) -> Unit,
    modifier: Modifier, icon: ImageVector, iconLabel: String, enabled: Boolean
) {
    var open by remember(enabled) { mutableStateOf(false) }
    Box(modifier) {
        CaptureSetting(label, selected, { open = true }, Modifier.fillMaxWidth(), icon, iconLabel, enabled = enabled)
        DropdownMenu(open, onDismissRequest = { open = false }) {
            ObservatoryPopupBackHandler(enabled = open) { open = false }
            formats.forEach { format ->
                DropdownMenuItem(text = { Text(format) }, onClick = { onSelect(format); open = false },
                    trailingIcon = { if (format == selected) Icon(Icons.Default.Check, null) })
            }
        }
    }
}
