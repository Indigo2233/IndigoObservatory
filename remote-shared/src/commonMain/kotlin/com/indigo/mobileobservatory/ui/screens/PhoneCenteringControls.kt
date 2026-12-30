package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import org.jetbrains.compose.resources.stringResource

@Composable
private fun phoneAxis(eyepiece: Boolean) = stringResource(
    if (eyepiece) Res.string.phone_center_eye else Res.string.phone_center_scope
)

/** Shares the existing confirmation and never adds a write-back or guide-handoff choice. */
@Composable
fun rememberPhoneCenterEntry(
    offer: AuxiliaryCenterUi?,
    foreground: Boolean
): CenteringEntry {
    val source = offer?.copy(
        pathLabel = phoneAxis(offer.eyepiece),
        acknowledgement = stringResource(Res.string.phone_center_locked)
    )
    return rememberCenteringEntry(false, source, true, foreground)
}

@Composable
fun PhoneCenterActions(
    entry: CenteringEntry,
    enabled: Boolean,
    active: Boolean,
    onCheckMount: (() -> Unit)?,
    onMirrorCalibration: (() -> Unit)?,
    onDetails: (() -> Unit)?
) {
    if (!active) {
        val align = onCheckMount ?: onMirrorCalibration
        if (align != null) {
            TextButton(onClick = align, enabled = enabled, modifier = Modifier.testTag("phone-center-check")) {
                Text(stringResource(if (onCheckMount != null) Res.string.phone_center_recheck
                    else Res.string.phone_center_mirror))
            }
        } else PointAndCenterButton(entry, enabled, {})
    }
    if (active) Text(stringResource(Res.string.phone_center_change_target),
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("phone-center-target-locked"))
    if (onDetails != null) CenteringDetailsButton(onDetails)
}

@Composable
fun PhoneCenterProgressDialog(
    target: String,
    eyepiece: Boolean,
    active: Boolean,
    message: String,
    failed: Boolean,
    residualArcmin: Double?,
    uncertaintyArcmin: Double?,
    onStop: () -> Unit,
    onDismiss: () -> Unit
) {
    CenteringProgressDialog(target, active, message, failed, onStop, onDismiss, compact = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(phoneAxis(eyepiece), style = MaterialTheme.typography.titleSmall)
            if (active) Text(stringResource(Res.string.phone_center_foreground))
            if (failed) {
                residualArcmin?.let { Text(stringResource(Res.string.aux_center_separation, formatDecimal(it, 2))) }
                uncertaintyArcmin?.let { Text(stringResource(Res.string.aux_center_uncertainty, formatDecimal(it, 2))) }
            }
        }
    }
}
