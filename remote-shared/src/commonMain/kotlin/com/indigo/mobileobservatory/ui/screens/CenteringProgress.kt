package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import org.jetbrains.compose.resources.stringResource

/** Transient route arguments, never a permission to move or to start imaging. */
enum class CenteringSetup(val mainCamera: Boolean, val settings: Boolean) {
    EYEPIECE(false, false), EYEPIECE_SETTINGS(false, true), SENSOR(true, false), SENSOR_SETTINGS(true, true);

    companion object {
        fun forCalibration(eyepiece: Boolean, settings: Boolean) =
            entries.first { it.mainCamera != eyepiece && it.settings == settings }
        const val MISSED = "center-missed"
    }
}

/** Keep the library scrollable even on short screens and at large text scales. */
@Composable
fun LibraryMountActions(
    centering: CenteringEntry,
    hasTarget: Boolean,
    enabled: Boolean,
    hasProgress: Boolean,
    onGoto: () -> Unit,
    onCenter: () -> Unit,
    onDetails: () -> Unit
) {
    if (!hasTarget && !hasProgress && centering.auxiliary?.issue?.isMountIssue != true) return
    Column(Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hasProgress) CenteringDetailsButton(onDetails)
            if (hasTarget) {
                ObservatorySecondaryButton(onClick = onGoto, enabled = enabled) {
                    Text(stringResource(Res.string.goto_label))
                }
                PointAndCenterButton(centering, enabled, onCenter)
            } else CenteringMountRepair(centering, enabled)
        }
    }
}

@Composable
fun CenteringDetailsButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("precision-goto-details")) {
        Text(stringResource(Res.string.precision_goto_show_progress))
    }
}

@Composable
fun CenteringProgressDialog(
    targetName: String,
    active: Boolean,
    message: String,
    failed: Boolean,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Only direct, main-camera tasks have an image to inspect. Keep the controls above the
        // scrolling results and reserve a stable stage area while the mount is moving.
        val bounds = if (compact) Modifier.padding(16.dp).widthIn(max = 480.dp).fillMaxWidth()
            else Modifier.fillMaxSize()
        Surface(bounds, shape = if (compact) MaterialTheme.shapes.extraLarge else androidx.compose.ui.graphics.RectangleShape,
            tonalElevation = if (compact) 6.dp else 0.dp) {
            Column(Modifier.fillMaxWidth().padding(if (compact) 16.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.precision_goto_label), Modifier.weight(1f),
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    if (active) Button(onClick = onStop, modifier = Modifier.testTag("precision-goto-stop"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError)) {
                        Text(stringResource(Res.string.stop), maxLines = 1)
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(Res.string.close)) }
                }
                if (compact && active) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.heightIn(min = if (compact && active) 84.dp else 0.dp, max = 116.dp)
                    .verticalScroll(rememberScrollState())) {
                    if (targetName.isNotBlank()) Text(targetName, style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.testTag("precision-goto-target"))
                    if (message.isNotBlank()) Text(message, modifier = Modifier.testTag("precision-goto-stage"),
                        color = if (failed) MaterialTheme.colorScheme.error else LocalContentColor.current)
                }
                content()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AuxiliaryCenterResult(
    eyepiece: Boolean,
    active: Boolean,
    errorArcmin: Double?,
    uncertaintyArcmin: Double?,
    retry: CenteringEntry?,
    onAlign: () -> Unit,
    onPush: () -> Unit,
    onMissed: () -> Unit,
    onGuide: (() -> Unit)?,
    secondaryOnly: Boolean = false,
    mainCheck: PrimaryCheckUi? = null
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(when {
            secondaryOnly -> Res.string.finder_only
            eyepiece -> Res.string.aux_center_path_eye
            else -> Res.string.aux_center_path_sensor
        }))
        errorArcmin?.let { Text(stringResource(Res.string.aux_center_separation, formatDecimal(it, 2))) }
        uncertaintyArcmin?.let { Text(stringResource(Res.string.aux_center_uncertainty, formatDecimal(it, 2))) }
        if (!active) {
            mainCheck?.let { check ->
                if (check.errorArcmin != null) {
                    Text(stringResource(Res.string.finder_verified, formatDecimal(check.errorArcmin, 2)),
                        modifier = Modifier.testTag("center-primary-residual"))
                }
                if (check.failed) Text(stringResource(Res.string.finder_verify_failed),
                    color = MaterialTheme.colorScheme.error)
                TextButton(enabled = !check.running, onClick = check.start,
                    modifier = Modifier.testTag("center-verify-primary")) {
                    Text(stringResource(if (check.running) Res.string.finder_verifying else Res.string.finder_verify))
                }
            }
            if (retry != null) PointAndCenterButton(retry, true, {}, retry = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (eyepiece) TextButton(onClick = onMissed, modifier = Modifier.testTag("center-missed")) {
                    Text(stringResource(Res.string.aux_center_missed))
                }
                TextButton(onClick = onPush, modifier = Modifier.testTag("center-manual")) {
                    Text(stringResource(Res.string.push_to_title))
                }
                if (!secondaryOnly && retry?.auxiliary?.issue != CenteringIssue.CALIBRATION) TextButton(onClick = onAlign) {
                    Text(stringResource(Res.string.aux_center_align))
                }
                if (onGuide != null && retry?.auxiliary?.issue != CenteringIssue.GUIDING) TextButton(onClick = onGuide) {
                    Text(stringResource(Res.string.aux_center_guide_status))
                }
            }
        }
    }
}

data class PrimaryCheckUi(
    val running: Boolean, val failed: Boolean, val errorArcmin: Double?, val start: () -> Unit
)
