package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.*
import com.indigo.mobileobservatory.ui.model.*

/** The only authority given to a client is a short-lived reference to the Host offer. */
@Composable
internal fun rememberHostCentering(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    target: ObservatoryTargetUi?,
    tolerance: Double?,
    allowMain: Boolean = true,
    secondaryOnly: Boolean? = null,
    onStart: () -> Unit = {}
): CenteringEntry? {
    val projection = state.mount.auxiliary
    var issue by remember(projection?.camera) { mutableStateOf<CenteringIssue?>(null) }
    issue?.let { HostCenterRepair(it, { issue = null }, { issue = null; actions.navigation.openGuide() }) }
    fun selection(offer: AuxiliaryOfferUi?, secondary: Boolean): AuxiliaryCenterUi? {
        if (target == null || !target.hasPosition || projection == null || offer == null ||
            (secondaryOnly != null && secondary != secondaryOnly)) return null
        return AuxiliaryCenterUi(
            revision = listOf(state.mount.sessionId, state.mount.controlEpoch, projection.revision, target.confirmationTarget(), secondary),
            target = target.name, coordinates = target.coordinatesText(),
            camera = projection.camera, eyepiece = offer.eyepiece, fieldDiameterDeg = offer.fieldDiameterDeg,
            residualArcmin = offer.residualArcmin, handoff = offer.handoff,
            temporaryExposureUs = offer.temporaryExposureUs, issue = offer.issue,
            toleranceArcmin = if (offer.eyepiece && secondaryOnly == null) null else tolerance,
            onResolve = { if (it.isMountIssue) actions.navigation.openMountControls() else issue = it },
            onStart = { requested ->
                actions.mount.startAuxiliaryCenter(projection, target, secondary, requested).also { if (it) onStart() }
            },
            secondaryOnly = secondary
        )
    }
    val entry = rememberCenteringEntry(
        mainAvailable = allowMain && state.camera.connected,
        auxiliary = selection(projection?.primary, false), preferAuxiliary = !allowMain,
        foreground = state.canControl && projection != null && (state.mount.canChangeMotion ||
            projection.primary?.issue?.isMountIssue == true),
        repairOpen = issue != null, secondary = selection(projection?.secondary, true)
    )
    return entry.takeIf { allowMain || projection != null }
}

@Composable
internal fun HostCenterProgress(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    onDismiss: () -> Unit
) {
    val mount = state.mount
    val progress = mount.auxiliaryProgress ?: return
    val retry = if (!mount.precisionGotoActive && mount.precisionGotoPhase != "SUCCEEDED") {
        rememberHostCentering(state, actions, progress.target, progress.toleranceArcmin,
            allowMain = false, secondaryOnly = progress.secondaryOnly)
    } else null
    var repair by remember(progress.id) { mutableStateOf(false) }
    val manual = {
        onDismiss()
        actions.navigation.openPushToTarget(progress.target, auxiliary = true)
    }
    CenteringProgressDialog(progress.target.name, mount.precisionGotoActive,
        mount.precisionGotoMessage.orEmpty(), mount.precisionGotoPhase == "FAILED",
        actions.mount::stopMountMotion, onDismiss, compact = true) {
        AuxiliaryCenterResult(progress.eyepiece, mount.precisionGotoActive,
            progress.errorArcmin, progress.uncertaintyArcmin, retry,
            onAlign = { repair = true }, onPush = manual, onMissed = manual,
            onGuide = if (progress.handoff) ({ onDismiss(); actions.navigation.openGuide() }) else null,
            secondaryOnly = progress.secondaryOnly)
    }
    if (repair) HostCenterRepair(CenteringIssue.CALIBRATION, { repair = false }, actions.navigation::openGuide)
}
