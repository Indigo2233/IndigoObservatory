package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton
import com.indigo.mobileobservatory.ui.components.ObservatorySecondaryButton
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import org.jetbrains.compose.resources.stringResource

/** The host supplies a stable revision of the equipment, target and permissions. Never compare live frames. */
data class AuxiliaryCenterUi(
    val revision: Any,
    val target: String,
    val coordinates: String,
    val camera: String,
    val eyepiece: Boolean,
    val fieldDiameterDeg: Double?,
    val residualArcmin: Double?,
    val handoff: Boolean,
    val temporaryExposureUs: Float?,
    val issue: CenteringIssue?,
    val toleranceArcmin: Double?,
    val onStart: (Double?) -> Boolean,
    val onResolve: (CenteringIssue) -> Unit,
    val secondaryOnly: Boolean = false,
    val pathLabel: String? = null,
    val acknowledgement: String? = null
)

class CenteringEntry internal constructor(
    val mainAvailable: Boolean,
    val auxiliary: AuxiliaryCenterUi?,
    val preferAuxiliary: Boolean,
    val confirming: Boolean,
    internal val onManualRepair: (CenteringIssue) -> Unit,
    internal val secondary: AuxiliaryCenterUi?,
    internal val open: (AuxiliaryCenterUi) -> Unit
)

/**
 * Hold a single explicit request. Leaving the page drops the confirmation. A changed device,
 * pairing, mount or authority invalidates it permanently, even if the same device reconnects.
 */
@Composable
fun rememberCenteringEntry(
    mainAvailable: Boolean,
    auxiliary: AuxiliaryCenterUi?,
    preferAuxiliary: Boolean,
    foreground: Boolean,
    repairOpen: Boolean = false,
    onManualRepair: (CenteringIssue) -> Unit = {},
    secondary: AuxiliaryCenterUi? = null
): CenteringEntry {
    var pending by remember(foreground) { mutableStateOf<AuxiliaryCenterUi?>(null) }
    pending?.let { snapshot ->
        val current = if (snapshot.secondaryOnly) secondary else auxiliary
        val changed = current == null || snapshot.revision != current.revision || current.issue != null
        var invalid by remember(snapshot) { mutableStateOf(false) }
        LaunchedEffect(changed) { if (changed) invalid = true }
        AuxiliaryCenterConfirmation(snapshot, changed || invalid, onDismiss = { pending = null }) { tolerance ->
            if (pending === snapshot && !changed && !invalid) {
                if (snapshot.onStart(tolerance)) pending = null else invalid = true
            }
        }
    }
    return CenteringEntry(mainAvailable, auxiliary, preferAuxiliary, pending != null || repairOpen, onManualRepair, secondary) { requested ->
        if (foreground && pending == null && (requested === auxiliary || requested === secondary)) {
            val issue = requested.issue
            if (issue == null) pending = requested else requested.onResolve(issue)
        }
    }
}

@Composable
internal fun CenteringIssue.label(): String = stringResource(when (this) {
    CenteringIssue.MOUNT_DISCONNECTED -> Res.string.aux_center_disconnected
    CenteringIssue.MOUNT_READ_ONLY -> Res.string.aux_center_read_only
    CenteringIssue.MOUNT -> Res.string.aux_center_readback
    CenteringIssue.SITE -> Res.string.aux_center_site
    CenteringIssue.OPTICS -> Res.string.aux_center_optics
    CenteringIssue.DATABASE -> Res.string.aux_center_database
    CenteringIssue.EXPOSURE -> Res.string.aux_center_exposure
    CenteringIssue.RAW -> Res.string.aux_center_raw
    CenteringIssue.PREVIEW -> Res.string.aux_center_preview
    CenteringIssue.CALIBRATION -> Res.string.aux_center_align
    CenteringIssue.GUIDING -> Res.string.aux_center_guide_status
    CenteringIssue.BUSY -> Res.string.aux_center_busy
    CenteringIssue.SAME_CAMERA -> Res.string.aux_center_same_camera
})

/** Use the same recovery actions from a manual guide. Resolving a blocker never submits a slew. */
class CenteringRecovery(
    val site: () -> Unit,
    val optics: () -> Unit,
    val catalog: () -> Unit,
    val preview: () -> Unit,
    val calibrate: (eyepiece: Boolean, settings: Boolean) -> Unit,
    val guide: () -> Unit,
    val mount: () -> Unit
) {
    fun resolve(issue: CenteringIssue, eyepiece: Boolean) {
        when (issue) {
            CenteringIssue.SITE -> site()
            CenteringIssue.OPTICS -> optics()
            CenteringIssue.DATABASE -> catalog()
            CenteringIssue.PREVIEW -> preview()
            CenteringIssue.CALIBRATION -> calibrate(eyepiece, false)
            CenteringIssue.RAW, CenteringIssue.EXPOSURE -> calibrate(eyepiece, true)
            CenteringIssue.GUIDING, CenteringIssue.SAME_CAMERA -> guide()
            CenteringIssue.MOUNT, CenteringIssue.MOUNT_DISCONNECTED, CenteringIssue.MOUNT_READ_ONLY -> mount()
            CenteringIssue.BUSY -> Unit
        }
    }
}

@Composable
fun AuxiliaryGuideActions(
    entry: CenteringEntry,
    manualRepair: CenteringIssue?,
    active: Boolean,
    enabled: Boolean,
    onDetails: (() -> Unit)?
) {
    // A manual observer may still need preview, optics, or an index with no motorized mount.
    if (!active) {
        if (entry.auxiliary == null || entry.auxiliary.issue?.isMountIssue == true) {
            CenteringMountRepair(entry, enabled)
            if (manualRepair != null) TextButton(
                onClick = { entry.onManualRepair(manualRepair) },
                modifier = Modifier.testTag("push-fix-${manualRepair.name}")
            ) {
                Text(manualRepair.label())
            }
        } else PointAndCenterButton(entry, enabled, {})
    }
    if (onDetails != null) CenteringDetailsButton(onDetails)
}

/** Opening device settings is independent of permission to issue a slew. */
@Composable
internal fun CenteringMountRepair(entry: CenteringEntry?, enabled: Boolean = true) {
    val offer = entry?.auxiliary ?: return
    val issue = offer.issue?.takeIf { it.isMountIssue } ?: return
    TextButton(onClick = { offer.onResolve(issue) }, enabled = enabled,
        modifier = Modifier.testTag("center-fix-${issue.name}")) {
        Text(issue.label())
    }
}

@Composable
private fun AuxiliaryCenterUi.path() = pathLabel ?: stringResource(when {
    secondaryOnly -> Res.string.finder_only
    eyepiece -> Res.string.aux_center_path_eye
    else -> Res.string.aux_center_path_sensor
})

@Composable
private fun AuxiliaryCenterUi.details() {
    Text(camera)
    fieldDiameterDeg?.let { Text(stringResource(Res.string.aux_center_field, formatDecimal(it, 2))) }
    residualArcmin?.let { Text(stringResource(Res.string.aux_center_residual, formatDecimal(it, 2))) }
}

/** Null entry keeps the original host command on clients without source negotiation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PointAndCenterButton(
    entry: CenteringEntry?,
    enabled: Boolean,
    onMain: () -> Unit,
    modifier: Modifier = Modifier,
    showDetails: Boolean = false,
    retry: Boolean = false,
    fillButton: Boolean = false
) {
    val main = entry?.mainAvailable ?: true
    var finder by remember(entry?.secondary != null) { mutableStateOf(false) }
    val offer = if (finder || entry?.auxiliary == null) entry?.secondary else entry.auxiliary
    if (!main && offer == null && entry?.auxiliary == null) return
    var choice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val auxiliary = entry != null && offer != null && (!main || (choice ?: (entry.preferAuxiliary || entry.auxiliary?.eyepiece == true)))
    val issue = if (auxiliary) offer.issue else null
    val finderAvailable = entry?.secondary != null && entry.auxiliary != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (main && offer != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!auxiliary, { choice = false }, label = { Text(stringResource(Res.string.aux_center_main)) },
                    modifier = Modifier.testTag("center-source-main"))
                FilterChip(auxiliary, { choice = true }, label = { Text(stringResource(Res.string.aux_center_guide)) },
                    modifier = Modifier.testTag("center-source-guide"))
            }
        }
        if (auxiliary) {
            if (finderAvailable) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!finder, { finder = false }, label = { Text(stringResource(Res.string.finder_target_main)) },
                        modifier = Modifier.testTag("center-axis-primary"))
                    FilterChip(finder, { finder = true }, label = { Text(stringResource(Res.string.finder_target_only)) },
                        modifier = Modifier.testTag("center-axis-secondary"))
                }
            }
            Text(offer.path(), style = MaterialTheme.typography.bodySmall)
            if (showDetails) offer.details()
        }
        ObservatorySecondaryButton(
            enabled = enabled && issue != CenteringIssue.BUSY,
            onClick = if (auxiliary) ({ entry.open(offer) }) else onMain,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            modifier = (if (fillButton) Modifier.fillMaxWidth() else Modifier)
                .testTag(if (issue == null) "center-request" else "center-fix-${issue.name}")
        ) {
            Text(issue?.label() ?: stringResource(if (retry) Res.string.aux_center_retry else Res.string.precision_goto_label),
                maxLines = if (fillButton && issue == null) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PointAndCenterDialog(
    targetName: String,
    coordinates: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.confirm_precision_goto)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(targetName)
                Text(coordinates)
                content()
            }
        },
        confirmButton = {
            ObservatoryPrimaryButton(enabled = enabled, onClick = onConfirm, modifier = Modifier.testTag("center-confirm")) {
                Text(stringResource(Res.string.execute_precision_goto))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuxiliaryCenterConfirmation(
    offer: AuxiliaryCenterUi,
    invalid: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Double?) -> Unit
) {
    var useField by remember(offer) { mutableStateOf(offer.eyepiece && offer.toleranceArcmin == null) }
    var tolerance by remember(offer) {
        mutableStateOf(StarMapPrecisionTolerance.format(offer.toleranceArcmin ?: StarMapPrecisionTolerance.DEFAULT_ARCMIN))
    }
    var handoffApproved by remember(offer) { mutableStateOf(false) }
    val value = tolerance.replace(',', '.').toDoubleOrNull()?.takeIf {
        it in StarMapPrecisionTolerance.MIN_TOLERANCE_ARCMIN..StarMapPrecisionTolerance.MAX_TOLERANCE_ARCMIN
    }
    val needsConsent = offer.handoff || offer.acknowledgement != null
    val ready = !invalid && (useField || value != null) && (!needsConsent || handoffApproved)
    PointAndCenterDialog(offer.target, offer.coordinates, ready, onDismiss,
        onConfirm = { if (ready) onConfirm(if (useField) null else value) }) {
        if (invalid) {
            Text(stringResource(Res.string.aux_center_changed), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("center-withdrawn"))
        }
        Text(offer.path(), style = MaterialTheme.typography.titleSmall)
        offer.details()
        Text(stringResource(Res.string.aux_center_slew))
        if (offer.eyepiece) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(useField, { useField = true }, label = { Text(stringResource(Res.string.aux_center_eye_goal)) },
                    modifier = Modifier.testTag("center-goal-eye"))
                FilterChip(!useField, { useField = false }, label = { Text(stringResource(Res.string.aux_center_precision_goal)) },
                    modifier = Modifier.testTag("center-goal-precision"))
            }
        }
        if (!useField) {
            OutlinedTextField(value = tolerance, onValueChange = { tolerance = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("center-tolerance"),
                label = { Text(stringResource(Res.string.aux_center_precision)) },
                supportingText = { Text("1–30′") }, isError = value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        offer.temporaryExposureUs?.let {
            Text(stringResource(Res.string.aux_center_temp_exposure, formatDecimal(it / 1_000_000.0, 2)))
        }
        if (needsConsent) {
            Row(Modifier.fillMaxWidth().testTag("center-handoff").toggleable(handoffApproved, role = Role.Checkbox,
                onValueChange = { handoffApproved = it }), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(handoffApproved, onCheckedChange = null)
                Text(offer.acknowledgement ?: stringResource(Res.string.aux_center_handoff), Modifier.padding(8.dp))
            }
        }
    }
}

@Composable
fun AuxiliaryFallbackButton(entry: CenteringEntry) {
    val offer = entry.auxiliary ?: return
    if (offer.secondaryOnly) return
    TextButton(onClick = { entry.open(offer) }, enabled = offer.issue != CenteringIssue.BUSY,
        modifier = Modifier.testTag("center-fallback")) {
        val switch = stringResource(Res.string.finder_switch)
        Text(offer.issue?.let { "$switch · ${it.label()}" } ?: switch)
    }
}
