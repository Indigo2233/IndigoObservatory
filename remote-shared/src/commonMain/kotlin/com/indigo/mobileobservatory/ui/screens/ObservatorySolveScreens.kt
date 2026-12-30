package com.indigo.mobileobservatory.ui.screens
import com.indigo.mobileobservatory.ui.components.ObservatoryPrimaryButton

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.astro.OpticsEquipment
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDec
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.components.formatRa
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPolarSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.PolarAxisReading
import com.indigo.mobileobservatory.ui.model.PolarWorkflowRequest
import org.jetbrains.compose.resources.stringResource

/** A Host solve publishes a new sequence, status and source together. While waiting for
 * that snapshot, never present a previous push instruction as a plate solution. */
internal fun ObservatoryPlateSolveUi.matchesPlateSource(
    clearedAtSequence: Long?, guideSelected: Boolean, guideCamera: String?
): Boolean {
    if (clearedAtSequence != null && sequence <= clearedAtSequence) return false
    if (pushSample != null) return false
    return if (guideSelected) guideCamera != null && auxiliaryCamera == guideCamera else auxiliaryCamera == null
}

@Composable
fun ObservatoryPlateSolveScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    initialFileId: String? = null,
    initialFileName: String? = null,
    initialCurrentFrame: Boolean = false,
    autoSolve: Boolean = false,
    onOpenFrame: ((ObservatoryExposureFrame) -> Unit)? = null,
    localSlot: (@Composable () -> Unit)? = null
) {
    val plate = state.plateSolve
    val auxiliary = state.mount.auxiliary.takeIf { state.canControl && state.capabilities.plateSolve }
    // Keep a lost camera selected (disabled). Never dispatch a primary capture on its behalf.
    var auxiliarySelected by rememberSaveable(initialFileId, initialCurrentFrame) {
        mutableStateOf(initialFileId == null && !initialCurrentFrame && !state.camera.connected && auxiliary != null)
    }
    val hints = plate.hints
    val focalText = rememberSaveable {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    val pixelText = rememberSaveable {
        mutableStateOf(hints.pixelSizeUm?.let(::formatPixelSizeUm).orEmpty())
    }
    var selectedSensorId by rememberSaveable {
        mutableStateOf(
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    LaunchedEffect(hints.focalLengthMm) {
        if (focalText.value.isBlank() && hints.focalLengthMm?.let { it.isFinite() && it > 0.0 } == true) {
            focalText.value = formatDecimal(hints.focalLengthMm, 2)
        }
    }
    LaunchedEffect(hints.pixelSizeUm) {
        if (pixelText.value.isBlank() && hints.pixelSizeUm?.let { it.isFinite() && it > 0.0 } == true) {
            pixelText.value = formatPixelSizeUm(hints.pixelSizeUm)
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)
                ?.let { selectedSensorId = it.id }
        }
    }
    var searchRadiusText by rememberSaveable { mutableStateOf("30.0") }
    var blindFallback by rememberSaveable { mutableStateOf(true) }
    var fileId by rememberSaveable(initialFileId, initialCurrentFrame) {
        mutableStateOf(if (initialCurrentFrame) null else initialFileId)
    }
    var fileName by rememberSaveable(initialFileId, initialCurrentFrame) {
        mutableStateOf(if (initialCurrentFrame) null else initialFileName)
    }
    var sourceMode by rememberSaveable(initialFileId, initialCurrentFrame) {
        mutableStateOf(
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = initialCurrentFrame,
                hasInitialFile = !initialFileId.isNullOrBlank(),
                canCaptureCurrentFrame = state.camera.connected || auxiliarySelected
            )
        )
    }
    var clearedAtSequence by rememberSaveable(initialFileId, initialCurrentFrame) {
        mutableStateOf<Long?>(if (initialFileId != null || initialCurrentFrame) plate.sequence else null)
    }
    var autoSolveAttempted by rememberSaveable(initialFileId, initialCurrentFrame, autoSolve) {
        mutableStateOf(false)
    }
    var picking by remember(state.canControl) { mutableStateOf(false) }
    val coordinates = state.mount.let { mount ->
        if (mount.raHours != null && mount.decDegrees != null && mount.connected) {
            "${formatRa(mount.raHours)}  ${formatDec(mount.decDegrees)}"
        } else null
    }
    var useHint by rememberSaveable(coordinates != null) { mutableStateOf(coordinates != null) }
    val solving = plate.status.equals("SOLVING", true) || plate.status.equals("CAPTURING", true)
    val focal = focalText.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val pixel = pixelText.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val selectedSensor = OpticsEquipment.defaultSensors.firstOrNull { it.id == selectedSensorId }
    val isCurrentFrame = sourceMode == PlateSolveSourceMode.CURRENT_FRAME
    val frameGeometry = if (isCurrentFrame) {
        resolveRemoteCurrentFrameGeometry(
            sensorWidth = state.camera.sensorWidth,
            sensorHeight = state.camera.sensorHeight,
            appBinning = state.camera.binning,
            fallbackWidth = hints.width,
            fallbackHeight = hints.height,
            fallbackBinning = hints.binning
        )
    } else {
        PlateSolveFrameGeometry(
            widthPx = hints.width,
            heightPx = hints.height,
            binning = hints.binning.coerceAtLeast(1)
        )
    }
    val activeWidth = frameGeometry.widthPx
    val activeHeight = frameGeometry.heightPx
    val activeBinning = frameGeometry.binning
    val effectivePixel = pixel ?: hints.pixelSizeUm
    val computedFov = when {
        focal != null && effectivePixel != null && activeHeight > 0 ->
            206.265 * effectivePixel * activeBinning * activeHeight / focal / 3600.0
        focal != null && selectedSensor != null && selectedSensor.id != OpticsEquipment.CUSTOM_SENSOR_ID ->
            OpticsEquipment.computeSensor(focal, selectedSensor).rectHeightDeg
        else -> null
    }
    val hintText = buildString {
        if (activeWidth > 0 && activeHeight > 0) append("${activeWidth}x${activeHeight}")
        if (effectivePixel != null) append("  pixel=${formatPixelSizeUm(effectivePixel)}um")
        if (activeWidth > 0 && activeHeight > 0 || effectivePixel != null) append("  bin=$activeBinning")
        if (focal != null) append("  focal=${formatDecimal(focal, 1)}mm")
        computedFov?.let { append("  fovH=${formatDecimal(it, 4)}°") }
    }.trim().takeIf(String::isNotBlank)
    val searchRadius = parsePlateSolveSearchRadiusDeg(searchRadiusText)
    val canControl = state.canControl && state.capabilities.plateSolve && !solving
    val canSolve = plateSolveRunEnabled(
        canControl = canControl,
        hasSource = when {
            auxiliarySelected -> auxiliary != null
            isCurrentFrame -> state.camera.connected
            else -> !fileId.isNullOrBlank()
        },
        paramsValid = auxiliarySelected || searchRadius != null
    )
    val sourceImages = if (state.media.loading) emptyList() else state.media.items.filter {
        it.kind.uppercase() in setOf("FITS", "FIT", "JPG", "JPEG", "PNG")
    }
    val resultVisible = plate.matchesPlateSource(clearedAtSequence, auxiliarySelected, auxiliary?.camera)
    val openFrame = onOpenFrame
    val framing = plate.framing
    val framingAvailable = resultVisible && openFrame != null && framing != null &&
        state.canControl && plate.status.equals("READY", true)
    val openFramingAction: (() -> Unit)? = if (framingAvailable) {
        val open = openFrame
        val targetFrame = framing
        val offline = !isCurrentFrame
        val label = if (isCurrentFrame) state.camera.name else fileName
        { open(if (auxiliarySelected) targetFrame else targetFrame.copy(offlineImage = offline, sourceLabel = label)) }
    } else null
    val result = if (resultVisible) plate.toPlateSolveResultUi(framingAvailable = framingAvailable) else null
    val hintsUi = if (!auxiliarySelected && resultVisible && hints.width > 0 && hints.height > 0) {
        PlateSolveDeviceHintsUi(hints.width, hints.height, hints.binning, hints.instrumentName)
    } else null

    fun runSolve() {
        if (!canSolve) return
        if (auxiliarySelected) {
            auxiliary?.let { actions.tasks.solveAuxiliary(it.revision) }
        } else if (isCurrentFrame) {
            actions.tasks.captureAndSolveCurrentFrame(
                focalLengthMm = focal,
                pixelSizeUm = pixel,
                blindFallback = blindFallback,
                searchRadiusDeg = searchRadius,
                useMountHint = useHint && coordinates != null
            )
        } else {
            fileId?.let { id ->
                actions.tasks.solveHostFile(
                    fileId = id,
                    focalLengthMm = focal,
                    pixelSizeUm = pixel,
                    blindFallback = blindFallback,
                    searchRadiusDeg = searchRadius,
                    useMountHint = useHint && coordinates != null
                )
            }
        }
    }

    LaunchedEffect(autoSolve, initialCurrentFrame, canSolve, isCurrentFrame) {
        if (!autoSolve || autoSolveAttempted || auxiliarySelected) return@LaunchedEffect
        if (isCurrentFrame && canSolve) {
            autoSolveAttempted = true
            runSolve()
        }
    }

    SharedPlateSolvePage(
        modifier = modifier,
        state = PlateSolvePageUi(
            title = PlateSolvePageTitle.PLATE_SOLVE,
            embedded = false,
            source = PlateSolveSourceUi(
                mode = sourceMode,
                supportsCurrentFrame = true,
                currentFrameAvailable = state.camera.connected,
                currentFrameLabel = state.camera.name,
                supportsDeviceFile = false,
                hostBacked = true,
                fileName = if (isCurrentFrame) null else fileName,
                hintText = hintText,
                enabled = canControl,
                auxiliaryCamera = auxiliary?.camera,
                auxiliarySelected = auxiliarySelected,
                onChooseAuxiliary = {
                    autoSolveAttempted = true
                    auxiliarySelected = true
                    sourceMode = PlateSolveSourceMode.CURRENT_FRAME
                    clearedAtSequence = plate.sequence
                },
                onChooseCurrentFrame = {
                    auxiliarySelected = false
                    autoSolveAttempted = true
                    sourceMode = PlateSolveSourceMode.CURRENT_FRAME
                    clearedAtSequence = plate.sequence
                },
                onOpenImageLibrary = {
                    autoSolveAttempted = true
                    actions.media.load(ObservatoryMediaCategory.RECENT, "")
                    picking = true
                }
            ),
            optics = SolveOpticsUi(
                focalLengthText = focalText.value,
                onFocalLengthChange = { autoSolveAttempted = true; focalText.value = it },
                pixelSizeText = pixelText.value,
                onPixelSizeChange = { autoSolveAttempted = true; pixelText.value = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    autoSolveAttempted = true
                    selectedSensorId = sensor.id
                    pixelText.value = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                sensors = OpticsEquipment.defaultSensors,
                computedFovHeightDeg = computedFov,
                enabled = canControl
            ),
            mountCoordinates = coordinates,
            useMountHint = useHint,
            mountHintEditable = canControl,
            searchRadiusText = searchRadiusText,
            showBlindFallback = true,
            blindFallback = blindFallback,
            solving = solving,
            canSolve = canSolve,
            runLabel = if (isCurrentFrame) PlateSolveRunLabel.CAPTURE_AND_SOLVE else PlateSolveRunLabel.SOLVE,
            readOnly = !state.canControl,
            readOnlyReason = state.control.reason,
            result = result,
            deviceHints = hintsUi
        ),
        actions = PlateSolvePageActions(
            onBack = actions.navigation::closePage,
            onSearchRadiusChange = { searchRadiusText = it },
            onBlindFallbackChange = { blindFallback = it },
            onMountHintChange = { useHint = it },
            onSolve = ::runSolve,
            onOpenFraming = openFramingAction
        ),
        localSlot = localSlot
    )
    if (picking && canControl) {
        HostSolvePicker(
            names = sourceImages.map { it.name },
            loading = state.media.loading,
            error = state.media.error,
            onClose = { picking = false },
            onPick = { index ->
                auxiliarySelected = false
                fileId = sourceImages[index].id
                fileName = sourceImages[index].name
                sourceMode = PlateSolveSourceMode.LIBRARY_IMAGE
                clearedAtSequence = plate.sequence
                picking = false
            }
        )
    }
}

@Composable
fun SolvedFrameAction(open: () -> Unit) {
    ObservatoryPrimaryButton(
        onClick = open,
        modifier = Modifier.fillMaxWidth().testTag("plate-solve-view-framing")
    ) {
        Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.solved_framing_view))
    }
}

@Composable
internal fun SolveResultCard(plate: ObservatoryPlateSolveUi) {
    SharedSolveResultCard(plate.toPlateSolveResultUi(framingAvailable = false))
}

private fun ObservatoryPlateSolveUi.toPlateSolveResultUi(framingAvailable: Boolean): PlateSolveResultUi {
    return buildPlateSolveResultUi(
        success = status.equals("READY", true),
        status = status,
        message = message,
        elapsedMs = elapsedMs,
        matchedStars = matchedStars,
        confidence = confidence,
        raDeg = raDeg,
        decDeg = decDeg,
        raHms = raHms,
        decDms = decDms,
        fovWidthDeg = fovWidthDeg,
        fovHeightDeg = fovHeightDeg,
        rotationDeg = rotationDeg,
        arcsecPerPixel = arcsecPerPixel,
        rmsResidualDeg = rmsResidualDeg,
        measuredFocalLengthMm = measuredFocalLengthMm,
        log = log,
        framingAvailable = framingAvailable
    ).copy(auxiliary = auxiliaryCamera != null, primaryEstimate = primaryEstimate)
}

@Composable
fun ObservatoryPolarSolveScreen(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    onSelectPreview: (Boolean?) -> Unit,
    preview: @Composable () -> ImageBitmap?
) {
    val polar = state.polarSolve
    DisposableEffect(Unit) {
        onSelectPreview(false)
        onDispose { onSelectPreview(null) }
    }
    key(state.mount.sessionId, state.mount.controlEpoch, state.canControl) {
        PolarHostPage(state, actions, modifier, preview)
    }
}

@Composable
private fun PolarHostPage(
    state: ObservatorySessionUi,
    actions: ObservatoryActions,
    modifier: Modifier,
    preview: @Composable () -> ImageBitmap?
) {
    val polar = state.polarSolve
    val hints = state.plateSolve.hints
    val focal = remember(hints.focalLengthMm) {
        mutableStateOf(hints.focalLengthMm?.let { formatDecimal(it, 2) }.orEmpty())
    }
    val pixel = remember(hints.pixelSizeUm) {
        mutableStateOf(hints.pixelSizeUm?.let(::formatPixelSizeUm).orEmpty())
    }
    var selectedSensorId by remember(hints.pixelSizeUm) {
        mutableStateOf(
            OpticsEquipment.matchCatalogSensor(pixelSizeUm = hints.pixelSizeUm)?.id
                ?: OpticsEquipment.CUSTOM_SENSOR_ID
        )
    }
    val focalValue = focal.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val pixelValue = pixel.value.toDoubleOrNull()?.takeIf { it > 0.0 }
    val selectedSensor = OpticsEquipment.defaultSensors.firstOrNull { it.id == selectedSensorId }
    val computedFov = if (
        focalValue != null && selectedSensor != null &&
        selectedSensor.id != OpticsEquipment.CUSTOM_SENSOR_ID
    ) {
        OpticsEquipment.computeSensor(focalValue, selectedSensor).rectHeightDeg
    } else null
    val canControl = state.canControl && state.capabilities.polarSolve
    val running = polar.workflow && polar.status in setOf(
        "CAPTURING", "MOVING", "ADJUSTING", "MEASURED", "UNSTABLE"
    )
    val busy = running || polar.status in setOf("CAPTURING", "SOLVING") || state.mount.busy
    val camera = state.camera
    var seconds by remember(camera.connected) { mutableStateOf(exposureSecondsLabel(camera.exposureUs)) }
    var samples by remember { mutableStateOf(emptyList<ObservatoryPolarSolveUi>()) }
    var pending by remember { mutableStateOf<Long?>(null) }
    var siteDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
    val latitude = siteDraft?.first ?: state.mount.siteLatitudeDeg?.toString().orEmpty()
    val longitude = siteDraft?.second ?: state.mount.siteLongitudeDeg?.toString().orEmpty()
    val lat = latitude.toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
    val lon = longitude.toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
    var axis by remember(samples, lat, lon) { mutableStateOf<PolarAxisReading?>(null) }
    var autoMove by remember { mutableStateOf(false) }
    var autoRefresh by remember { mutableStateOf(false) }
    var distance by remember { mutableStateOf("10") }
    var east by remember { mutableStateOf(true) }
    var rate by remember { mutableStateOf("3") }
    var tolerance by remember { mutableStateOf("0") }
    var referenceFloor by remember { mutableStateOf(polar.sequence) }
    val workflowEnabled = state.capabilities.polarWorkflow && canControl
    DisposableEffect(Unit) { onDispose { actions.tasks.stopPolarWorkflow() } }
    LaunchedEffect(polar.sequence, polar.axis, polar.workflow) {
        if (workflowEnabled && polar.workflow && polar.sequence > referenceFloor) axis = polar.axis
    }
    LaunchedEffect(pending, polar.sequence, polar.status) {
        val expected = pending ?: return@LaunchedEffect
        if (polar.sequence < expected || polar.status in setOf("CAPTURING", "SOLVING")) return@LaunchedEffect
        if (polar.sequence == expected && polar.status == "READY" && polar.capturedAtMs != null &&
            polar.raDeg != null && polar.decDeg != null && samples.size < 3
        ) samples = samples + polar
        pending = null
    }
    val polarAxisAvailable = state.capabilities.polarAxis && canControl
    val editable = !busy && pending == null && axis == null
    val motor = state.mount.canHoldManualMove && state.mount.raHours != null
    val exposure = parseExposureInputUs(seconds, camera.exposureMinUs, camera.exposureMaxUs)
    val degrees = distance.toDoubleOrNull()?.takeIf { it in 1.0..90.0 }
    val speed = rate.toDoubleOrNull()?.takeIf { it in 0.1..20.0 }
    val arcMin = if (autoRefresh) tolerance.toDoubleOrNull()?.takeIf { it in 0.0..600.0 } else 0.0
    val reference = axis?.reference ?: 0L
    val initialMove = axis == null
    val startWorkflow: () -> Unit = {
        val validArcMin = arcMin
        val validExposure = exposure
        val validFocal = focalValue
        val validPixel = pixelValue
        val validLat = lat
        val validLon = lon
        if (validArcMin != null && validExposure != null && validFocal != null &&
            validPixel != null && validLat != null && validLon != null
        ) {
            actions.tasks.startPolarWorkflow(
                PolarWorkflowRequest(
                    reference = reference,
                    continuous = autoRefresh,
                    toleranceArcMin = validArcMin,
                    exposureUs = validExposure.toDouble(),
                    focalLengthMm = validFocal,
                    pixelSizeUm = validPixel,
                    latitude = validLat,
                    longitude = validLon,
                    distance = degrees ?: 0.0,
                    east = east,
                    rate = speed ?: 0.0
                )
            )
        }
    }
    val workflowAction = if (workflowEnabled && (autoMove || axis != null) && !running) {
        PolarPrimaryActionUi(
            label = when {
                initialMove -> PolarActionLabel.START_AUTO
                autoRefresh -> PolarActionLabel.START_UPDATES
                else -> PolarActionLabel.REFRESH_ONCE
            },
            enabled = !busy && camera.connected && exposure != null && lat != null && lon != null &&
                focalValue != null && pixelValue != null && arcMin != null &&
                (if (initialMove) motor && degrees != null && speed != null else reference > 0),
            requiresConfirmation = initialMove,
            confirmationDistance = distance,
            onClick = startWorkflow
        )
    } else null
    val sampleCards = samples.mapIndexed { index, point ->
        PolarSampleUi(
            index = index,
            phase = PolarSamplePhaseUi.COMPLETE,
            solvedText = "RA ${formatRa(requireNotNull(point.raDeg) / 15.0)}  " +
                "Dec ${formatDec(requireNotNull(point.decDeg))}"
        )
    }
    val statusText = when (polar.status) {
        "MOVING" -> stringResource(Res.string.polar_workflow_moving)
        "UNSTABLE" -> stringResource(Res.string.polar_workflow_unstable)
        else -> if (polar.point in 1..3) stringResource(Res.string.point_number, polar.point)
        else stringResource(Res.string.polar_workflow_camera)
    }
    val liveError = if (polar.status == "FAILED") polar.message.orEmpty() else null
    SharedPolarWorkflowPage(
        state = PolarWorkflowPageUi(
            title = PolarPageTitle.POLAR_ALIGNMENT,
            canControl = state.canControl,
            readOnlyReason = state.control.reason,
            failureVisible = polar.status == "FAILED",
            resultVisible = polar.status == "READY",
            statusBanner = if (running && canControl) {
                PolarStatusBannerUi(
                    statusText = statusText,
                    stopEnabled = true,
                    onStop = { actions.tasks.stopPolarWorkflow(polar.sequence) }
                )
            } else null,
            exposure = PolarExposureUi(
                seconds = seconds,
                onSecondsChange = { seconds = it },
                minimumUs = camera.exposureMinUs,
                maximumUs = camera.exposureMaxUs,
                connected = camera.connected,
                busy = busy || !canControl || pending != null,
                captureEnabled = focalValue != null && pixelValue != null &&
                    samples.size < 3 && !autoMove && axis == null,
                onCapture = {
                    val us = parseExposureInputUs(seconds, camera.exposureMinUs, camera.exposureMaxUs)
                    if (us != null && focalValue != null && pixelValue != null) {
                        actions.tasks.capturePolarSolve(focalValue, pixelValue, us.toDouble()) {
                            if (state.capabilities.polarAxis) pending = it
                        }
                    }
                }
            ),
            inlineOptics = SolveOpticsUi(
                focalLengthText = focal.value,
                onFocalLengthChange = { focal.value = it },
                pixelSizeText = pixel.value,
                onPixelSizeChange = { pixel.value = it },
                selectedSensorId = selectedSensorId,
                onSensorSelected = { sensor ->
                    selectedSensorId = sensor.id
                    pixel.value = formatPixelSizeUm(sensor.pixelSizeUm)
                },
                sensors = OpticsEquipment.defaultSensors,
                computedFovHeightDeg = computedFov,
                enabled = canControl && !busy && samples.isEmpty() && axis == null
            ),
            quickWorkflow = if (polarAxisAvailable) {
                PolarQuickWorkflowUi(
                    enabled = polarAxisAvailable,
                    busy = busy,
                    autoMove = autoMove,
                    showAutoMove = workflowEnabled && axis == null && samples.isEmpty(),
                    onAutoMoveChange = { autoMove = it },
                    showManualInstructions = !autoMove && axis == null,
                    latitudeText = latitude,
                    onLatitudeChange = { siteDraft = it to longitude },
                    longitudeText = longitude,
                    onLongitudeChange = { siteDraft = latitude to it },
                    siteEditable = editable,
                    moveControlsVisible = workflowEnabled && (autoMove || axis != null),
                    initialMove = initialMove,
                    eastDirection = east,
                    onEastDirectionChange = { east = it },
                    targetDistanceText = distance,
                    onTargetDistanceChange = { distance = it },
                    moveRateText = rate,
                    onMoveRateChange = { rate = it },
                    motorAvailable = motor,
                    mountBusy = state.mount.busy,
                    refreshVisible = workflowEnabled && (autoMove || axis != null) && !running,
                    automaticRefresh = autoRefresh,
                    onRefreshMode = { autoRefresh = it },
                    toleranceVisible = autoRefresh,
                    toleranceText = tolerance,
                    onToleranceChange = { tolerance = it },
                    alignedVisible = polar.status == "ALIGNED" && axis != null,
                    workflowAction = workflowAction
                )
            } else null,
            samples = if (polarAxisAvailable) {
                PolarSamplesUi(
                    showToggle = false,
                    initiallyExpanded = true,
                    cards = sampleCards,
                    showCalculate = !autoMove && axis == null,
                    calculateEnabled = samples.size == 3 && lat != null && lon != null && !busy,
                    onCalculate = {
                        if (lat != null && lon != null) {
                            actions.tasks.calculatePolarAxis(samples.map { it.sequence }, lat, lon) { axis = it }
                        }
                    }
                )
            } else null,
            resetAction = if (polarAxisAvailable) {
                PolarResetUi(
                    label = PolarResetLabel.CLEAR_SAMPLES,
                    visible = true,
                    enabled = (samples.isNotEmpty() || axis != null) && !busy && pending == null,
                    onClick = {
                        referenceFloor = polar.sequence
                        axis = null
                        samples = emptyList()
                    }
                )
            } else null,
            axisResult = axis?.toPolarErrorResultUi(),
            solveSummary = polar.toPolarSolveSummaryUi()
        ),
        onBack = actions.navigation::closePage,
        modifier = modifier,
        preview = { pane ->
            Box(pane) {
                SharedPolarLivePreview(
                    image = preview(),
                    label = stringResource(Res.string.polar_camera_live),
                    error = liveError
                )
            }
        }
    )
}

private fun PolarAxisReading.toPolarErrorResultUi(): PolarErrorResultUi =
    PolarErrorResultUi(
        axisAzimuthText = "${formatDecimal(axisAzimuth, 4)}°",
        axisAltitudeText = "${formatDecimal(axisAltitude, 4)}°",
        altitudeErrorText = "${formatDecimal(altitudeError, 4)}°",
        azimuthErrorText = "${formatDecimal(azimuthError, 4)}°",
        totalErrorText = "${formatDecimal(totalError, 4)}°",
        qualityWarning = spreadLarge || errorLarge
    )

private fun ObservatoryPolarSolveUi.toPolarSolveSummaryUi(): PolarSolveSummaryUi {
    val center = if (raDeg != null || decDeg != null) {
        listOfNotNull(
            raDeg?.let { formatRa(it / 15.0) },
            decDeg?.let(::formatDec)
        ).joinToString("  ")
    } else null
    val field = if (fovWidthDeg != null || fovHeightDeg != null) {
        "${fovWidthDeg?.let { formatDecimal(it, 3) } ?: "--"}° × " +
            "${fovHeightDeg?.let { formatDecimal(it, 3) } ?: "--"}°"
    } else null
    return PolarSolveSummaryUi(
        status = status,
        message = message,
        matchedStars = matchedStars,
        elapsedMs = elapsedMs,
        confidenceText = confidence?.let { "${formatDecimal(it * 100.0, 0)}%" },
        centerText = center,
        fieldText = field,
        rotationText = rotationDeg?.let { "${formatDecimal(it, 2)}°" },
        scaleText = arcsecPerPixel?.let { "${formatDecimal(it, 2)}″/px" },
        residualText = rmsResidualDeg?.let { "${formatDecimal(it * 3600.0, 2)}″" }
    )
}
