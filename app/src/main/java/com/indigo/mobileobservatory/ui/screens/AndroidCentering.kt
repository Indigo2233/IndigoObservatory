package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.indigo.mobileobservatory.astro.OpticsTrainId
import com.indigo.mobileobservatory.camera.ConnectionState
import com.indigo.mobileobservatory.mount.AuxiliaryCenterTask
import com.indigo.mobileobservatory.mount.PrecisionGotoMath
import com.indigo.mobileobservatory.mount.PrecisionGotoPhase
import com.indigo.mobileobservatory.mount.PrecisionGotoProgress
import com.indigo.mobileobservatory.ui.model.CenteringIssue
import com.indigo.mobileobservatory.ui.model.centerTargetIdentity
import com.indigo.mobileobservatory.ui.viewmodel.AuxiliaryCenterOffer
import com.indigo.mobileobservatory.ui.viewmodel.CameraViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Platform callbacks for the existing guide, star catalog, calibration and manual guide routes. */
internal data class CenteringNavigation(
    val calibrate: (eyepiece: Boolean, settings: Boolean) -> Unit,
    val guide: () -> Unit,
    val catalog: () -> Unit,
    val mount: () -> Unit,
    val push: (target: StarMapTarget, missed: Boolean) -> Unit
)

internal fun StarMapTarget.confirmationTarget(): Any =
    centerTargetIdentity(this, name, frame, solarBody?.name)

internal fun AuxiliaryCenterTask.target() = StarMapTarget(name, raHours, decDeg, frame, solarBody = solarBody)

@Composable
internal fun storedCenterTolerance(): Double {
    val prefs = LocalContext.current.getSharedPreferences("mobile_observatory", android.content.Context.MODE_PRIVATE)
    return PrecisionGotoMath.initialToleranceArcmin(
        prefs.getFloat(PrecisionGotoMath.PREFS_TOLERANCE_ARCMIN, PrecisionGotoMath.TOLERANCE_ARCMIN.toFloat()).toDouble(),
        prefs.getBoolean(PrecisionGotoMath.PREFS_ONE_ARCMIN_DEFAULT, false)
    )
}

internal data class CenteringOffers(
    val primary: AuxiliaryCenterOffer,
    val secondary: AuxiliaryCenterOffer?
)

/** A single visible-page producer serves both axes. SDK writes and index installation have no
 * common change signal, so keep a slow idle check as well as reacting to device state. */
@Composable
internal fun rememberAuxiliaryOffer(
    vm: CameraViewModel, requested: Boolean, includeSecondary: Boolean = true
): CenteringOffers? {
    if (!requested || !rememberPageForeground()) return null
    val remote by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    if (remote.isRemoteActive) {
        val primary = vm.remoteClient.auxiliaryCenterOffer(false) ?: return null
        return CenteringOffers(primary, if (includeSecondary) vm.remoteClient.auxiliaryCenterOffer(true) else null)
    }
    val guide by vm.guideConnectionState.collectAsStateWithPageLifecycle()
    if (guide !is ConnectionState.Connected) return null
    val mount by vm.mountConnectionState.collectAsStateWithPageLifecycle()
    val capabilities by vm.mountPointingCapabilities.collectAsStateWithPageLifecycle()
    val revision by vm.pointingOpticsRevision.collectAsStateWithPageLifecycle()
    val exposing by vm.guideExposing.collectAsStateWithPageLifecycle()
    val guiding by vm.guideRunning.collectAsStateWithPageLifecycle()
    val busy by vm.mountBusy.collectAsStateWithPageLifecycle()
    return key(vm, guide, mount, capabilities, revision, exposing, guiding, busy, includeSecondary) {
        produceState<CenteringOffers?>(null) {
            while (isActive) {
                val next = withContext(Dispatchers.IO) {
                    vm.auxiliaryCenterOffer()?.let { primary ->
                        val secondary = if (includeSecondary && primary.problem?.isMountIssue != true) {
                            vm.auxiliaryCenterOffer(secondaryOnly = true)
                        } else null
                        CenteringOffers(primary, secondary)
                    }
                }
                value = next
                when (next?.primary?.problem) {
                    // Re-entered immediately by the connection/capability keys above.
                    CenteringIssue.MOUNT_DISCONNECTED, CenteringIssue.MOUNT_READ_ONLY -> break
                    CenteringIssue.BUSY, CenteringIssue.MOUNT -> delay(500)
                    else -> delay(2_500)
                }
            }
        }.value
    }
}

@Composable
internal fun rememberAndroidCentering(
    vm: CameraViewModel,
    target: StarMapTarget?,
    offer: CenteringOffers?,
    navigation: CenteringNavigation,
    allowMain: Boolean = false,
    preferAuxiliary: Boolean = true,
    retry: AuxiliaryCenterTask? = null,
    manualEyepiece: Boolean = true,
    fixedTolerance: Double? = null,
    onStarted: () -> Unit
): CenteringEntry {
    val foreground = rememberPageForeground()
    val remote by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    var repair by remember(foreground, remote.isRemoteActive) { mutableStateOf<CenteringIssue?>(null) }
    if (remote.isRemoteActive) {
        repair?.let { HostCenterRepair(it, { repair = null }, { repair = null; navigation.guide() }) }
    } else when (repair) {
        CenteringIssue.SITE -> ObserverSiteDialog(rememberSavedObserverSite()?.site) { repair = null }
        CenteringIssue.OPTICS -> {
            val revision by vm.pointingOpticsRevision.collectAsStateWithPageLifecycle()
            val optics = remember(revision) { vm.pointingOpticsConfiguration() }
            PointingOpticsConfigurationSheet(optics.primaryGeometry, optics.secondaryGeometry,
                onOpticalPathInvalidated = { train, reason ->
                    vm.pointingRepository.invalidateOpticalPath(train.prefValue(), reason.name)
                }, onDismiss = { repair = null }, opticsPreferencesRevision = revision,
                initialTrain = if (OpticsTrainId.SECONDARY in optics.confirmedTrains) OpticsTrainId.PRIMARY
                    else OpticsTrainId.SECONDARY)
        }
        else -> Unit
    }
    val recovery = CenteringRecovery(
        site = { repair = CenteringIssue.SITE },
        optics = { repair = CenteringIssue.OPTICS },
        catalog = navigation.catalog,
        preview = { vm.setGuideExposureRunning(true) },
        calibrate = navigation.calibrate,
        guide = navigation.guide,
        mount = navigation.mount
    )
    @Composable
    fun selection(offer: AuxiliaryCenterOffer?): AuxiliaryCenterUi? {
        if (offer == null || target == null) return null
        val tolerance = fixedTolerance ?: retry?.toleranceArcmin ?: if (offer.eyepiece) null else storedCenterTolerance()
        return AuxiliaryCenterUi(
            // The dialog owns a fixed coordinate snapshot. Map ephemeris refreshes are not new selections.
            revision = offer to target.confirmationTarget(),
            target = target.name, coordinates = target.coordinatesText(),
            camera = offer.cameraName, eyepiece = offer.eyepiece, fieldDiameterDeg = offer.fieldDiameterDeg,
            residualArcmin = offer.residualArcmin, handoff = offer.handoff, temporaryExposureUs = offer.temporaryExposureUs,
            issue = offer.problem, toleranceArcmin = tolerance,
            onStart = { requested ->
                vm.startAuxiliaryCenter(offer, target.name, target.raHours, target.decDegrees, target.frame,
                    requested, target.solarBody).also { if (it) onStarted() }
            },
            onResolve = {
                if (remote.isRemoteActive && !it.isMountIssue && it !in setOf(CenteringIssue.GUIDING, CenteringIssue.PREVIEW)) repair = it
                else recovery.resolve(it, offer.eyepiece)
            },
            secondaryOnly = offer.secondaryOnly
        )
    }
    val motion by vm.mountMotionState.collectAsStateWithPageLifecycle()
    return rememberCenteringEntry(allowMain, selection(offer?.primary?.takeUnless { retry?.secondaryOnly == true }),
        preferAuxiliary, foreground && !motion.isActive, secondary = selection(offer?.secondary),
        repairOpen = repair != null,
        onManualRepair = { reason -> recovery.resolve(reason, manualEyepiece) })
}

@Composable
internal fun AuxiliaryProgressDialog(
    vm: CameraViewModel,
    progress: PrecisionGotoProgress,
    navigation: CenteringNavigation,
    onDismiss: () -> Unit
) {
    val task = progress.auxiliary ?: return
    if (task.phone) {
        PhoneCenterProgress(vm, progress, onDismiss)
        return
    }
    val active = progress.isActive
    val failed = progress.phase == PrecisionGotoPhase.FAILED
    CenteringProgressDialog(task.name, active, progress.message, failed, vm::stopMountMotion, onDismiss, compact = true) {
        key(task.id) {
            val retry = if (!active && progress.phase != PrecisionGotoPhase.SUCCEEDED) {
                val offer = rememberAuxiliaryOffer(vm, true)
                rememberAndroidCentering(vm, task.target(), offer,
                    navigation.copy(mount = { onDismiss(); navigation.mount() }), retry = task, onStarted = {})
            } else null
            val connection by vm.connectionState.collectAsStateWithPageLifecycle()
            val remote by vm.remoteClient.state.collectAsStateWithPageLifecycle()
            var hostRepair by remember(remote.isRemoteActive) { mutableStateOf(false) }
            if (hostRepair) HostCenterRepair(CenteringIssue.CALIBRATION, { hostRepair = false }) {
                hostRepair = false
                onDismiss()
                navigation.guide()
            }
            val check = if (progress.phase == PrecisionGotoPhase.SUCCEEDED && !task.secondaryOnly &&
                !task.eyepiece && !remote.isRemoteActive && connection is ConnectionState.Connected &&
                !vm.sequenceRuntime.running()) {
                val scope = rememberCoroutineScope()
                var checking by remember { mutableStateOf(false) }
                var missed by remember { mutableStateOf(false) }
                var measured by remember { mutableStateOf<Double?>(null) }
                PrimaryCheckUi(checking, missed, measured) {
                    if (!checking) {
                        checking = true
                        missed = false
                        measured = null
                        scope.launch {
                            try {
                                val residual = withContext(Dispatchers.IO) { vm.checkPrimaryExposure(task) }
                                measured = residual
                                missed = !PrecisionGotoMath.withinTolerance(residual, checkNotNull(task.toleranceArcmin))
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { missed = true }
                            finally { checking = false }
                        }
                    }
                }
            } else null
            // Success already includes both measurements in the localized status.
            val measurements = progress.takeUnless { it.phase == PrecisionGotoPhase.SUCCEEDED }
            AuxiliaryCenterResult(task.eyepiece, active, measurements?.errorArcmin, measurements?.uncertaintyArcmin, retry,
                onAlign = {
                    if (remote.isRemoteActive) hostRepair = true
                    else { onDismiss(); navigation.calibrate(task.eyepiece, false) }
                },
                onPush = { onDismiss(); navigation.push(task.target(), false) },
                onMissed = {
                    if (remote.isRemoteActive) hostRepair = true
                    else { onDismiss(); navigation.push(task.target(), true) }
                },
                onGuide = if (task.handoff) ({ onDismiss(); navigation.guide() }) else null, secondaryOnly = task.secondaryOnly,
                mainCheck = check)
        }
    }
}

/** Uses the frozen guide target. A temporary check star or a later selection cannot rename a running task. */
@Composable
internal fun AuxiliaryPushCenterActions(
    vm: CameraViewModel,
    target: StarMapTarget?,
    navigation: CenteringNavigation,
    cancelSample: () -> Unit,
    onMissed: () -> Unit,
    manualRepair: CenteringIssue?,
    setupActions: Set<CenteringIssue>,
    eyepiece: Boolean,
    solving: Boolean
) {
    val foreground = rememberPageForeground()
    val progress by vm.precisionGotoProgress.collectAsStateWithPageLifecycle()
    val busy by vm.mountBusy.collectAsStateWithPageLifecycle()
    val task = progress.auxiliary
    val client by vm.remoteClient.state.collectAsStateWithPageLifecycle()
    val details = rememberCenterDetails(Triple(client.hostAddress, client.controlEpoch, client.isController),
        progress.phase.name, progress.isActive, task?.id, includeMain = false)
    val showProgress = details.visible
    val offer = rememberAuxiliaryOffer(vm, target != null && !showProgress && !progress.isActive)
    // The manual sample area already offers missing site and alignment. Keep its original entry points.
    val distinctOffer = offer?.takeUnless { it.primary.problem != CenteringIssue.CALIBRATION && it.primary.problem?.let(setupActions::contains) == true }
    val entry = rememberAndroidCentering(vm, target, distinctOffer, navigation,
        manualEyepiece = eyepiece, onStarted = { cancelSample(); details.open() })
    AuxiliaryGuideActions(entry, manualRepair.takeUnless { solving || showProgress }, progress.isActive,
        enabled = !solving && !busy,
        onDetails = details.open.takeIf { details.available })
    if (task != null) {
        if (showProgress && foreground) {
            val sameTarget = task.target() == target?.copy(positionAngleDeg = 0.0)
            val local = navigation.copy(push = { observed, missed ->
                if (!sameTarget) navigation.push(observed, missed) else if (missed) onMissed()
            })
            AuxiliaryProgressDialog(vm, progress, local, details.close)
        }
    }
}
