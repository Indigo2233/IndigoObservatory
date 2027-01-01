package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.camera.CaptureSelection
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainControlKind
import com.indigo.mobileobservatory.camera.GainHelperKind
import com.indigo.mobileobservatory.camera.GainValueNormalizer
import com.indigo.mobileobservatory.stacking.CalibrationType
import com.indigo.mobileobservatory.ui.components.RecordLimit
import com.indigo.mobileobservatory.ui.components.RecordLimitType
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraEnvironmentUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCameraUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCapabilities
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusFitUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusMeasurementUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusProgressUi
import com.indigo.mobileobservatory.ui.model.ObservatoryAutofocusSampleUi
import com.indigo.mobileobservatory.ui.model.ObservatoryControlActions
import com.indigo.mobileobservatory.ui.model.ObservatoryControlUi
import com.indigo.mobileobservatory.ui.model.ObservatoryCoverUi
import com.indigo.mobileobservatory.ui.model.ObservatoryDewHeaterUi
import com.indigo.mobileobservatory.ui.model.ObservatoryDeviceCandidate
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryEquipmentUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFeedbackUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFilterWheelUi
import com.indigo.mobileobservatory.ui.model.ObservatoryFocuserUi
import com.indigo.mobileobservatory.ui.model.ObservatoryGuideUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaCategory
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaPreviewUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaUi
import com.indigo.mobileobservatory.ui.model.MountControlRestriction
import com.indigo.mobileobservatory.ui.model.ObservatoryMountBluetoothDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryMountSetupUi
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUsbDevice
import com.indigo.mobileobservatory.ui.model.ObservatoryMountUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPolarSolveUi
import com.indigo.mobileobservatory.ui.model.ObservatoryPowerBoxUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRecordingUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRole
import com.indigo.mobileobservatory.ui.model.ObservatoryRoiUi
import com.indigo.mobileobservatory.ui.model.ObservatoryRotatorUi
import com.indigo.mobileobservatory.ui.model.ObservatorySequenceUi
import com.indigo.mobileobservatory.ui.model.ObservatorySessionPhase
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolarScanUi
import com.indigo.mobileobservatory.ui.model.ObservatorySolveHintsUi
import com.indigo.mobileobservatory.ui.model.ObservatoryStackUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetSelectionUi
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import com.indigo.mobileobservatory.ui.model.defaultObservatoryTargets

internal fun RemoteMediaPreview.toMediaPreviewUi() = ObservatoryMediaPreviewUi(
    itemId = itemId, name = name, kind = kind, bitmap = bitmap, loading = loading, error = error,
    frameIndex = frameIndex, frameCount = frameCount
)

fun RemoteUiState.toObservatorySessionUi(includePreviews: Boolean = true): ObservatorySessionUi {
    val snap = snapshot
    val phase = when (phase) {
        RemoteConnectionPhase.STOPPED -> ObservatorySessionPhase.DISCONNECTED
        RemoteConnectionPhase.CONNECTING -> ObservatorySessionPhase.CONNECTING
        RemoteConnectionPhase.CONNECTED -> ObservatorySessionPhase.CONNECTED
        RemoteConnectionPhase.RECONNECTING -> ObservatorySessionPhase.RECONNECTING
        RemoteConnectionPhase.ERROR -> ObservatorySessionPhase.ERROR
    }
    val role = when {
        snap == null -> ObservatoryRole.VIEW
        snap.role == RemoteWorkspaceRole.CONTROL -> ObservatoryRole.CONTROL
        else -> ObservatoryRole.VIEW
    }
    val connected = phase == ObservatorySessionPhase.CONNECTED
    val heldByOther = snap?.control?.held == true && !isController
    val control = ObservatoryControlUi(
        role = role,
        isController = isController,
        heldByOther = heldByOther,
        busy = controlBusy,
        expiresAt = snap?.control?.expiresAt,
        canClaim = connected && role == ObservatoryRole.CONTROL && !isController && !heldByOther && !controlBusy,
        canTakeover = connected && role == ObservatoryRole.CONTROL && !isController && heldByOther && !controlBusy,
        canRelease = connected && role == ObservatoryRole.CONTROL && isController,
        reason = when {
            !connected -> "尚未连接"
            role == ObservatoryRole.VIEW -> "此连接为只读观看"
            heldByOther -> "另一个控制端正在操作"
            !isController -> "需要先申请控制权"
            else -> null
        }
    )
    val privateAccess = canControl && snap?.role == RemoteWorkspaceRole.CONTROL && snap.control.isController
    val capabilities = if (snap == null) ObservatoryCapabilities() else ObservatoryCapabilities(
        camera = snap.supports("camera.exposure") || snap.supports("camera.gain"),
        cameraEnvironment = snap.supports("camera.environment"),
        mount = snap.supports("mount.goto") || snap.supports("mount.connect"),
        guide = snap.supports("guide.control") || snap.supports("guide.cameraSettings"),
        guideControl = snap.supports("guide.control"),
        guideSettings = snap.supports("guide.cameraSettings"),
        planTasks = snap.supports("sequence.simple") || snap.supports("stack.control"),
        sequence = snap.supports("sequence.simple"),
        sequenceTargetAdd = false,
        liveStack = snap.supports("stack.control"),
        plateSolve = snap.supports("plate.solve"),
        polarSolve = snap.supports("polar.solve"),
        polarAxis = snap.supports("polar.axis"),
        polarWorkflow = snap.supports("polar.workflow"),
        solarScan = snap.supports("solar.scan"),
        solarRoi = snap.supports("solar.roi"),
        virtualObservation = snap.supports("camera.virtualObservation"),
        accessories = snap.supports("filterWheel.control") ||
            snap.supports("cover.control") ||
            snap.supports("rotator.control") ||
            snap.supports("powerBox.control"),
        filesRead = privateAccess && snap.supports("files.browse"),
        filesWrite = privateAccess && snap.supports("files.browse"),
        filesImport = privateAccess && snap.supports("files.import"),
        filesDownload = privateAccess && snap.supports("files.browse"),
        filesTrash = privateAccess && snap.supports("files.browse") && snap.supports("files.trash"),
        imageEdit = false,
        postStack = false,
        starMap = snap.supports("mount.goto") || snap.supports("mount.manualLease"),
        targetLibrary = true
    )
    val feedback = feedback?.let {
        ObservatoryFeedbackUi(
            id = it.atMs,
            ok = it.ok,
            message = it.message
        )
    }
    val camera = snap?.let { mapCamera(it, this) } ?: ObservatoryCameraUi()
    val mount = snap?.let { mapMount(it, this) } ?: ObservatoryMountUi()
    val guide = snap?.let { mapGuide(it, privateAccess) } ?: ObservatoryGuideUi()
    val autofocusProgress = if (privateAccess) {
        snap?.autofocus?.toObservatoryAutofocusUi()
    } else null
    val sequence = snap?.sequence?.let {
        ObservatorySequenceUi(
            treeEditor = it.treeEditor,
            runNodeId = it.runNodeId,
            nodeStatus = it.nodeStatus,
            revision = it.revision,
            planTitle = it.planTitle,
            overviewZh = it.overviewZh,
            overviewEn = it.overviewEn,
            overviewComplete = it.overviewComplete,
            phase = it.phase,
            message = it.message,
            framesDone = it.framesDone,
            plannedFrames = it.plannedFrames,
            locked = it.locked,
            requiresSkip = it.requiresSkip,
            title = it.title,
            raHours = it.raHours,
            decDegrees = it.decDegrees,
            positionAngleDeg = it.positionAngleDeg,
            exposureSeconds = it.exposureSeconds,
            gain = it.gain,
            count = it.count,
            rowCount = it.rowCount,
            targetCount = it.targetCount,
            mode = it.mode,
            slewBefore = it.slewBefore,
            centerBefore = it.centerBefore,
            guideBefore = it.guideBefore,
            autofocusBefore = it.autofocusBefore,
            templates = it.templates,
            setTemplates = it.setTemplates,
            savedTargets = it.savedTargets,
            draft = it.draft,
            autofocus = if (privateAccess) it.autofocus else emptyList(),
            autofocusProgress = autofocusProgress,
            altitudeCurve = if (privateAccess) it.altitudeCurve else emptyList(),
            applying = busyCommand?.startsWith("sequence.") == true
        )
    } ?: ObservatorySequenceUi()
    val stack = snap?.stack?.let {
        ObservatoryStackUi(
            workbench = it.workbench.takeIf { privateAccess },
            phase = it.phase,
            target = it.target,
            received = it.received,
            accepted = it.accepted,
            rejected = it.rejected,
            dropped = it.dropped,
            exposureSeconds = it.exposureSeconds,
            stars = it.stars,
            rmsPixels = it.rmsPixels,
            rotationDegrees = it.rotationDegrees,
            generation = it.generation,
            targetLocked = it.targetLocked,
            hasResult = it.hasResult,
            reason = it.reason
        )
    } ?: ObservatoryStackUi()
    val plateSolve = snap?.plateSolve?.takeIf { it.auxiliaryCamera == null || privateAccess }?.let {
        ObservatoryPlateSolveUi(
            auxiliaryCamera = it.auxiliaryCamera.takeIf { privateAccess },
            primaryEstimate = it.primaryEstimate.takeIf { privateAccess },
            pushSample = it.pushSample.takeIf { privateAccess },
            framing = it.framing?.takeIf { privateAccess }?.let { frame ->
                if (it.auxiliaryCamera == null) frame else frame.copy(auxiliary = true, sourceLabel = it.auxiliaryCamera)
            },
            status = it.status,
            message = it.message,
            raDeg = it.raDeg,
            decDeg = it.decDeg,
            raHms = it.raHms,
            decDms = it.decDms,
            fovWidthDeg = it.fovWidthDeg,
            fovHeightDeg = it.fovHeightDeg,
            rotationDeg = it.rotationDeg,
            arcsecPerPixel = it.arcsecPerPixel,
            elapsedMs = it.elapsedMs,
            matchedStars = it.matchedStars,
            rmsResidualDeg = it.rmsResidualDeg,
            confidence = it.confidence,
            measuredFocalLengthMm = it.measuredFocalLengthMm,
            imageWidth = it.imageWidth,
            imageHeight = it.imageHeight,
            // These hints prefill the main camera, polar alignment and the live field overlay.
            // Even legacy payloads placing finder metadata in "hints" must not cross optical paths.
            hints = if (it.auxiliaryCamera != null) ObservatorySolveHintsUi() else it.hints.let { hints ->
                ObservatorySolveHintsUi(
                    width = hints.width,
                    height = hints.height,
                    pixelSizeUm = hints.pixelSizeUm,
                    focalLengthMm = hints.focalLengthMm,
                    binning = hints.binning,
                    fovHeightDeg = hints.fovHeightDeg,
                    instrumentName = hints.instrumentName
                )
            },
            sequence = it.sequence,
            log = it.log
        )
    } ?: ObservatoryPlateSolveUi()
    val polarSolve = snap?.polarSolve?.let {
        ObservatoryPolarSolveUi(
            workflow = privateAccess && it.workflow,
            point = if (privateAccess) it.point else 0,
            axis = it.axis.takeIf { privateAccess },
            sequence = it.sequence,
            status = it.status,
            message = it.message,
            raDeg = it.raDeg,
            decDeg = it.decDeg,
            fovWidthDeg = it.fovWidthDeg,
            fovHeightDeg = it.fovHeightDeg,
            rotationDeg = it.rotationDeg,
            arcsecPerPixel = it.arcsecPerPixel,
            elapsedMs = it.elapsedMs,
            matchedStars = it.matchedStars,
            rmsResidualDeg = it.rmsResidualDeg,
            confidence = it.confidence,
            capturedAtMs = it.capturedAtMs,
            imageWidth = it.imageWidth,
            imageHeight = it.imageHeight
        )
    } ?: ObservatoryPolarSolveUi()
    val solar = snap?.solarScan?.takeIf { privateAccess }?.let {
        ObservatorySolarScanUi(
            hardwareActive = it.hardwareActive,
            manualTrialPreparing = it.manualTrialPreparing,
            manualTrialRecording = it.manualTrialRecording,
            trialMoving = it.trialMoving,
            mountTesting = it.mountTesting,
            busy = it.busy,
            phase = it.phase,
            progress = it.progress,
            currentLeg = it.currentLeg,
            totalLegs = it.totalLegs,
            completedLegs = it.completedLegs,
            currentDirection = it.currentDirection,
            slitMode = it.slitMode,
            message = it.message,
            weakFrames = it.weakFrames,
            hasRuns = it.hasRuns,
            manualDirection = solarManualDirection,
            supportsReconstruct = snap.supports("solar.reconstruct"),
            supportsHistory = snap.supports("solar.history"),
            lastManualTrialFileId = it.lastManualTrialFileId,
            lastManualTrialName = it.lastManualTrialName,
            lastProducts = it.lastProducts,
            historyUpdating = it.historyUpdating,
            historyRevision = it.historyRevision,
            historyMessage = it.historyMessage,
            details = it.details
        )
    } ?: ObservatorySolarScanUi()

    val equipment = snap?.let { mapEquipment(it, this) } ?: ObservatoryEquipmentUi()
    val media = if (privateAccess) mapMedia(snap, this) else ObservatoryMediaUi()
    val defaultTargets = defaultObservatoryTargets()
    val savedName = snap?.capture?.targetName
    val selectedTarget = savedName?.takeIf(String::isNotBlank)?.let { name ->
        resolveObservatoryTarget(name, defaultTargets)
    }
    val targets = ObservatoryTargetSelectionUi(
        selected = selectedTarget,
        catalog = defaultTargets
    )

    return ObservatorySessionUi(
        phase = phase,
        message = message,
        baseUrl = baseUrl,
        role = role,
        control = control,
        capabilities = capabilities,
        feedback = feedback,
        camera = camera,
        mount = mount,
        guide = guide,
        sequence = sequence,
        stack = stack,
        plateSolve = plateSolve,
        polarSolve = polarSolve,
        solarScan = solar,
        equipment = equipment,
        media = media,
        mediaPreview = mediaPreview?.takeIf { privateAccess }?.toMediaPreviewUi(),
        targets = targets,
        preview = if (includePreviews) preview?.bitmap else null,
        guidePreview = if (includePreviews) guidePreview?.bitmap else null,
        hostClients = snap?.host?.clients,
        hostAddresses = snap?.host?.addresses.orEmpty(),
        hostHotspotSsid = snap?.host?.hotspotSsid,
        batteryPercent = snap?.power?.batteryPercent,
        externalPower = snap?.power?.externalPower == true,
        thermalStatus = snap?.power?.thermalStatus ?: 0
    )
}

private fun RemoteAutofocusInfo.toObservatoryAutofocusUi(): ObservatoryAutofocusProgressUi? {
    val phase = phase.takeIf(String::isNotBlank) ?: return null
    fun RemoteAutofocusMeasurementInfo.toUi() = ObservatoryAutofocusMeasurementUi(
        hfr = hfr,
        uncertainty = uncertainty,
        stars = stars
    )
    return ObservatoryAutofocusProgressUi(
        phase = phase,
        samples = samples.map { sample ->
            ObservatoryAutofocusSampleUi(
                position = sample.position,
                hfr = sample.hfr,
                uncertainty = sample.uncertainty,
                stars = sample.stars
            )
        },
        baseline = baseline?.toUi(),
        fit = fit?.let { value ->
            ObservatoryAutofocusFitUi(
                center = value.center,
                scale = value.scale,
                a = value.a,
                b = value.b,
                c = value.c,
                model = value.model,
                rSquared = value.rSquared,
                rejectedPositions = value.rejectedPositions
            )
        },
        target = target,
        validation = validation?.toUi(),
        sampledPositions = sampledPositions.coerceAtLeast(0),
        plannedPositions = plannedPositions.coerceAtLeast(0),
        positionRestored = positionRestored,
        issue = issue,
        detail = detail
    )
}

private fun mapCamera(snapshot: RemoteSnapshot, state: RemoteUiState): ObservatoryCameraUi {
    val camera = snapshot.camera
    val gain = camera.gainCapability?.let { info ->
        val step = info.step.toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
        GainCapability(
            label = info.label,
            unit = info.unit,
            min = info.min.toFloat(),
            max = info.max.toFloat(),
            step = step,
            defaultValue = info.defaultValue.toFloat(),
            decimalPlaces = info.decimalPlaces ?: GainValueNormalizer.decimalPlacesForStep(step),
            kind = GainControlKind.entries.firstOrNull { it.name == info.kind } ?: GainControlKind.NATIVE_GAIN,
            helperKind = GainHelperKind.entries.firstOrNull { it.name == info.helper } ?: GainHelperKind.NONE,
            allowedValues = info.allowedValues,
            presets = info.presets,
            continuous = info.continuous,
            writable = info.writable
        )
    }
    val calibration = cameraSelectionCalibration(snapshot.capture.calibration)
    val recording = snapshot.recording
    val limit = when (recording.limitType.uppercase()) {
        "FRAMES" -> RecordLimit(RecordLimitType.FRAMES, recording.limitValue)
        "TIME" -> RecordLimit(RecordLimitType.TIME, recording.limitValue)
        else -> RecordLimit(RecordLimitType.NONE, 0)
    }
    return ObservatoryCameraUi(
        connected = camera.connected,
        planet = snapshot.planet.takeIf { state.canControl && snapshot.control.isController },
        connecting = !camera.connected &&
            camera.state.contains("connect", ignoreCase = true) &&
            !camera.state.contains("disconnect", ignoreCase = true),
        state = camera.state,
        name = camera.name,
        serialNumber = camera.serialNumber,
        sensorName = camera.sensorName,
        simulated = camera.simulated,
        exposureUs = camera.exposureUs.toFloat(),
        exposureMinUs = (camera.exposureUiMinUs ?: camera.exposureMinUs ?: 100.0).toFloat(),
        exposureMaxUs = (camera.exposureUiMaxUs ?: camera.exposureMaxUs ?: 1_000_000.0).toFloat(),
        gain = camera.gain.toFloat(),
        gainCapability = gain,
        gainBusy = camera.gainBusy,
        offsetStep = camera.offsetStep,
        offset = camera.offset?.toFloat(),
        offsetLabel = camera.offsetLabel.ifBlank { "Offset" },
        offsetMin = camera.offsetMin?.toFloat(),
        offsetMax = camera.offsetMax?.toFloat(),
        binning = camera.binning,
        supportsBinning = snapshot.supports("camera.binning"),
        sensorWidth = camera.sensorWidth,
        sensorHeight = camera.sensorHeight,
        detectedBitDepth = camera.detectedBitDepth,
        bayer = camera.bayer,
        canSetTarget = camera.canSetTarget,
        binningUsesHardware = camera.binningUsesHardware,
        binningUsesSdk = camera.binningUsesSdk,
        binningUsesSoftware = camera.binningUsesSoftware,
        roiApplying = camera.roiApplying,
        longExposureProgress = camera.longExposureProgress,
        pixelFormat = camera.pixelFormat,
        supportedPixelFormats = camera.supportedPixelFormats,
        readoutMode = camera.readoutMode,
        supportedReadoutModes = camera.supportedReadoutModes,
        usbBandwidth = camera.usbBandwidth,
        usbBandwidthRange = if (camera.usbBandwidthMin != null && camera.usbBandwidthMax != null) {
            camera.usbBandwidthMin..camera.usbBandwidthMax
        } else null,
        imagingWidth = camera.imagingWidth,
        imagingHeight = camera.imagingHeight,
        roi = ObservatoryRoiUi(
            x = camera.roi.x,
            y = camera.roi.y,
            width = camera.roi.width,
            height = camera.roi.height,
            minWidth = camera.roiMinWidth,
            minHeight = camera.roiMinHeight,
            widthStep = camera.roiWidthStep,
            heightStep = camera.roiHeightStep,
            offsetXStep = camera.roiOffsetXStep,
            offsetYStep = camera.roiOffsetYStep
        ),
        supportsRoi = camera.supportsRoi && snapshot.supports("camera.roi"),
        previewPaused = camera.previewPaused,
        fps = camera.fps.toFloat(),
        autoStretch = camera.autoStretch,
        lp750Enabled = camera.lp750Enabled,
        longExposureEnabled = camera.longExposureEnabled,
        autoExposureMode = camera.autoExposureMode,
        awbMode = camera.awbMode,
        cfa = camera.cfa,
        coolingSupported = camera.coolingSupported,
        coolerOn = camera.coolerOn,
        targetTempTenths = camera.targetTempTenths,
        targetTempMinTenths = camera.targetTempMinTenths,
        targetTempMaxTenths = camera.targetTempMaxTenths,
        sensorTempC = camera.sensorTemperatureC,
        coolingPowerPct = camera.coolingPowerPct,
        rampStatus = camera.rampStatus,
        captureSelection = CaptureSelection(
            targetName = snapshot.capture.targetName,
            calibration = calibration
        ),
        captureFormat = snapshot.capture.captureFormat,
        recordFormat = snapshot.capture.recordFormat,
        recording = ObservatoryRecordingUi(
            active = recording.active,
            finalizing = recording.finalizing,
            format = recording.format,
            limit = limit,
            frameCount = recording.frameCount,
            durationMs = recording.durationMs,
            bytes = recording.bytes
        ),
        environment = if (snapshot.supports("camera.environment")) {
            val env = snapshot.accessories.environment
            ObservatoryCameraEnvironmentUi(
                heaterSupported = env.heaterSupported,
                heaterLevel = env.heaterLevel,
                heaterMaxLevel = env.heaterMaxLevel,
                fanSupported = env.fanSupported,
                fanLevel = env.fanLevel,
                fanMaxLevel = env.fanMaxLevel
            )
        } else ObservatoryCameraEnvironmentUi()
    )
}

private fun cameraSelectionCalibration(value: String?): CalibrationType? =
    value?.takeIf(String::isNotBlank)?.let { code ->
        CalibrationType.entries.firstOrNull { it.name.equals(code, ignoreCase = true) }
    }

internal fun mapMount(snapshot: RemoteSnapshot, state: RemoteUiState): ObservatoryMountUi {
    val mount = snapshot.mount
    val authorized = state.phase == RemoteConnectionPhase.CONNECTED && state.canControl &&
        snapshot.role == RemoteWorkspaceRole.CONTROL && snapshot.control.isController
    val details = if (authorized) mount.details else RemoteMountDetails()
    val canConfigure = authorized && snapshot.supports("mount.connect")
    val connecting = mount.state.equals("connecting", ignoreCase = true)
    val readOnly = when (details.accessMode) {
        "READ_ONLY" -> true
        "READ_WRITE" -> false
        else -> null
    }
    val writable = authorized && readOnly == false
    val setup = if (canConfigure && mount.transport != null && mount.protocol != null) {
        ObservatoryMountSetupUi(
            transport = mount.transport,
            protocol = mount.protocol,
            host = mount.host,
            port = mount.port,
            synScanHost = details.synScanHost,
            synScanPort = details.synScanPort,
            skyWatcherMode = details.skyWatcherMode,
            usbDeviceId = details.usbDeviceId,
            usbDevices = details.usbDevices.map { ObservatoryMountUsbDevice(it.deviceId, it.label) },
            baudRate = details.baudRate,
            bluetoothAddress = details.bluetoothAddress,
            bluetoothDevices = details.bluetoothDevices.map { ObservatoryMountBluetoothDevice(it.address, it.label) },
            showSetupPanel = !mount.connected,
            canScan = true,
            stageEndpointEdits = true
        )
    } else null
    return ObservatoryMountUi(
        connected = mount.connected,
        connecting = connecting,
        error = if (mount.state.equals("error", ignoreCase = true)) {
            if (authorized) details.connectionMessage else ""
        } else null,
        authorized = authorized,
        controlRestriction = when {
            state.phase == RemoteConnectionPhase.RECONNECTING -> MountControlRestriction.RECONNECTING
            state.role != RemoteWorkspaceRole.CONTROL || snapshot.role != RemoteWorkspaceRole.CONTROL -> MountControlRestriction.VIEW
            snapshot.control.held && !snapshot.control.isController -> MountControlRestriction.OCCUPIED
            else -> MountControlRestriction.WAITING
        },
        sessionId = state.connectedAtMs,
        controlEpoch = snapshot.control.epoch,
        setup = setup,
        readOnly = readOnly,
        canConnect = canConfigure,
        connectionMessage = if (authorized) details.connectionMessage else "",
        detectedInfo = if (authorized) details.detectedInfo else "",
        moveStatus = if (authorized) details.moveStatus.ifBlank { mount.motionLabel } else "",
        showMotionStop = details.showMotionStop,
        state = mount.state,
        moving = mount.motion.isNotBlank() && !mount.motion.equals("idle", ignoreCase = true),
        motion = mount.motion,
        motionLabel = mount.motionLabel,
        trackingEnabled = mount.trackingEnabled,
        trackingRate = mount.trackingRate,
        slewRate = mount.slewRate,
        busy = mount.busy || state.busyCommand?.startsWith("mount.") == true,
        raHours = mount.raHours,
        decDegrees = mount.decDegrees,
        siteLatitudeDeg = mount.siteLatitudeDeg.takeIf { authorized },
        siteLongitudeDeg = mount.siteLongitudeDeg.takeIf { authorized },
        timeEpochMillis = mount.timeEpochMillis.takeIf { authorized },
        canGoto = writable && details.goto && snapshot.supports("mount.goto"),
        canSync = writable && details.sync,
        canManualMove = writable && details.manualMove && snapshot.supports("mount.manualLease"),
        canSetSlewRate = writable && details.manualMove && snapshot.supports("mount.rate"),
        canTrack = writable && details.tracking && snapshot.supports("mount.tracking"),
        canHome = writable && details.home && snapshot.supports("mount.home"),
        canSetHome = writable && details.setHome && snapshot.supports("mount.home"),
        canStop = authorized && mount.canStop && snapshot.supports("mount.stop"),
        manualDirection = (state.manualDirection ?: details.manualDirection).takeIf { authorized },
        canReadCoordinates = details.readCoordinates,
        canReadSite = details.readSite,
        canWriteSite = writable && details.writeSite,
        siteUsesLocalConfiguration = details.siteUsesLocalConfiguration,
        canReadTime = details.readTime,
        canWriteTime = writable && details.writeTime,
        canSetMainCenterSettings = authorized && snapshot.supports(MAIN_CENTER_SETTINGS),
        auxiliary = mount.auxiliary.takeIf { authorized && state.pointingForeground && snapshot.supports(AUXILIARY_POINTING) },
        auxiliaryProgress = mount.auxiliaryProgress.takeIf { authorized && snapshot.supports(AUXILIARY_POINTING) },
        precisionGotoPhase = mount.precisionGotoPhase.takeIf { authorized },
        precisionGotoMessage = mount.precisionGotoMessage.takeIf { authorized },
        precisionGotoActive = authorized && when (mount.precisionGotoPhase?.uppercase()) {
            null, "", "IDLE", "SUCCEEDED", "COMPLETED", "FAILED", "CANCELLED" -> false
            else -> true
        }
    )
}

private fun mapGuide(snapshot: RemoteSnapshot, privateAccess: Boolean): ObservatoryGuideUi {
    val guide = snapshot.guide
    return ObservatoryGuideUi(
        details = if (privateAccess) guide.details else com.indigo.mobileobservatory.guide.GuideDetails(),
        connected = guide.connected,
        running = guide.running,
        calibrating = guide.calibrating,
        locked = guide.locked,
        exposing = guide.exposing,
        exposureRequested = guide.exposureRequested,
        autoStarting = guide.autoStarting,
        gainBusy = guide.gainBusy,
        status = guide.status,
        exposureUs = guide.exposureUs.toFloat(),
        gain = guide.gain.toFloat(),
        gainCapability = guide.gainCapability?.let { info ->
            val step = info.step.toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
            GainCapability(
                label = info.label,
                unit = info.unit,
                min = info.min.toFloat(),
                max = info.max.toFloat(),
                step = step,
                defaultValue = info.defaultValue.toFloat(),
                decimalPlaces = GainValueNormalizer.decimalPlacesForStep(step),
                writable = info.writable
            )
        },
        pixelFormat = guide.pixelFormat,
        supportedPixelFormats = guide.supportedPixelFormats,
        readoutMode = guide.readoutMode,
        supportedReadoutModes = guide.supportedReadoutModes,
        multiStarEnabled = guide.multiStarEnabled,
        hasPrimaryStar = guide.hasPrimaryStar,
        starCount = guide.starCount,
        raRmsPx = guide.raRmsPx,
        decRmsPx = guide.decRmsPx,
        totalRmsPx = guide.totalRmsPx,
        algorithm = guide.algorithm,
        decAlgorithm = guide.decAlgorithm,
        calibrationState = guide.calibrationState,
        calibrationSteps = guide.calibrationSteps,
        calibrationDistancePx = guide.calibrationDistancePx,
        calibrationPulseMs = guide.calibrationPulseMs,
        raAggressiveness = guide.raAggressiveness,
        decAggressiveness = guide.decAggressiveness,
        minMovePx = guide.minMovePx,
        decMinMovePx = guide.decMinMovePx,
        reverseRa = guide.reverseRa,
        reverseDec = guide.reverseDec
    )
}

private fun mapEquipment(snapshot: RemoteSnapshot, state: RemoteUiState): ObservatoryEquipmentUi {
    val canControl = state.canControl
    val mainCandidates = snapshot.devices.mainCameras.map { device ->
        ObservatoryDeviceCandidate(
            key = device.serialNumber.ifBlank { "camera-${device.index}" },
            label = device.name.ifBlank { "#${device.index + 1}" },
            serialNumber = device.serialNumber.ifBlank { null },
            destination = "CAMERA"
        )
    }
    val guideCandidates = snapshot.devices.guideCameras.map { device ->
        ObservatoryDeviceCandidate(
            key = device.serialNumber.ifBlank { "guide-${device.index}" },
            label = device.name.ifBlank { "#${device.index + 1}" },
            serialNumber = device.serialNumber.ifBlank { null },
            destination = "GUIDE"
        )
    }
    val accessories = snapshot.devices.accessories
    fun accessoryCandidates(type: String): List<ObservatoryDeviceCandidate> = accessories
        .filter { accessory ->
            accessory.type.equals(type, ignoreCase = true) ||
                (type == "FILTER" && accessory.type.contains("FILTER", ignoreCase = true)) ||
                (type == "COVER" && accessory.type.contains("COVER", ignoreCase = true)) ||
                (type == "POWER" && accessory.type.contains("POWER", ignoreCase = true))
        }
        .map { accessory ->
            ObservatoryDeviceCandidate(
                key = accessory.usbDeviceId.toString(),
                label = accessory.name.ifBlank { accessory.type },
                usbDeviceId = accessory.usbDeviceId,
                destination = type
            )
        }
    val camera = snapshot.camera
    val mount = snapshot.mount
    val guide = snapshot.guide
    val accessoriesInfo = snapshot.accessories
    val devices = listOf(
        ObservatoryEquipmentDevice(
            key = "main_camera",
            label = "",
            connected = camera.connected,
            detail = camera.name ?: camera.state,
            candidates = if (canControl) mainCandidates else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "guide_camera",
            label = "",
            connected = guide.connected,
            detail = guide.status,
            candidates = if (canControl) guideCandidates else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "mount",
            label = "",
            connected = mount.connected,
            detail = mount.motionLabel.ifBlank { mount.state }
        ),
        ObservatoryEquipmentDevice(
            key = "filter_wheel",
            label = "",
            connected = accessoriesInfo.filterWheel.connected,
            detail = accessoriesInfo.filterWheel.name,
            candidates = if (canControl) accessoryCandidates("FILTER") else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "focuser",
            label = "",
            connected = snapshot.focuser.connected,
            detail = snapshot.focuser.connected.then(snapshot.focuser.position.toString(), null),
            candidates = if (canControl) accessoryCandidates("FOCUSER") else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "cover",
            label = "",
            connected = accessoriesInfo.cover.connected,
            detail = accessoriesInfo.cover.deviceInfo,
            candidates = if (canControl) accessoryCandidates("COVER") else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "rotator",
            label = "",
            connected = accessoriesInfo.rotator.connected,
            detail = accessoriesInfo.rotator.deviceInfo,
            candidates = if (canControl) accessoryCandidates("ROTATOR") else emptyList()
        ),
        ObservatoryEquipmentDevice(
            key = "power_box",
            label = "",
            connected = accessoriesInfo.powerBox.connected,
            detail = null,
            candidates = if (canControl) accessoryCandidates("POWER") else emptyList()
        )
    )
    return ObservatoryEquipmentUi(
        scanning = state.busyCommand == "accessory.scan",
        devices = devices,
        focuser = snapshot.focuser.let {
            ObservatoryFocuserUi(
                connected = it.connected,
                position = it.position,
                moving = it.moving,
                temperatureC = it.temperatureC,
                minPosition = it.minPosition,
                maxPosition = it.maxPosition
            )
        },
        filterWheel = accessoriesInfo.filterWheel.let {
            ObservatoryFilterWheelUi(
                connected = it.connected,
                name = it.name,
                slotCount = it.slotCount,
                position = it.position,
                slotNames = it.slotNames,
                moving = it.moving,
                bidirectional = it.bidirectional
            )
        },
        cover = accessoriesInfo.cover.let {
            ObservatoryCoverUi(
                connected = it.connected,
                deviceInfo = it.deviceInfo,
                coverState = it.coverState,
                calibratorState = it.calibratorState,
                brightness = it.brightness,
                maxBrightness = it.maxBrightness
            )
        },
        rotator = accessoriesInfo.rotator.let {
            ObservatoryRotatorUi(
                connected = it.connected,
                deviceInfo = it.deviceInfo,
                angleDegrees = it.angleDegrees,
                moving = it.moving,
                reversed = it.reversed,
                hold = it.hold,
                supportsHold = it.supportsHold
            )
        },
        powerBox = accessoriesInfo.powerBox.let { power ->
            ObservatoryPowerBoxUi(
                connected = power.connected,
                ambientTemperatureC = power.ambientTemperatureC,
                deviceTemperatureC = power.deviceTemperatureC,
                humidityPercent = power.humidityPercent,
                inputVoltageV = power.inputVoltageV,
                outputPowerW = power.outputPowerW,
                dcOutputs = power.dcOutputs,
                usbOutputs = power.usbOutputs,
                usbMasterEnabled = power.usbMasterEnabled,
                usbMasterSupported = power.usbMasterSupported,
                dewHeaters = power.dewHeaters.map { heater ->
                    ObservatoryDewHeaterUi(
                        index = heater.index,
                        enabled = heater.enabled,
                        mode = heater.mode,
                        outputValue = heater.outputValue,
                        supportedModes = heater.supportedModes,
                        supportsEnabledSwitch = heater.supportsEnabledSwitch,
                        manualOutputMaximum = heater.manualOutputMaximum
                    )
                }
            )
        }
    )
}

private fun mapMedia(snapshot: RemoteSnapshot?, state: RemoteUiState): ObservatoryMediaUi {
    val files = state.files
    val category = when (files.scope) {
        "captures" -> ObservatoryMediaCategory.PHOTOS
        "recordings" -> ObservatoryMediaCategory.VIDEOS
        "stack" -> ObservatoryMediaCategory.STACK_RESULTS
        "trash" -> ObservatoryMediaCategory.TRASH
        else -> ObservatoryMediaCategory.RECENT
    }
    val items = files.files.mapNotNull { entry ->
        val group = entry.sequenceGroup()
        if (entry.isVirtualSequence() && (group == null || !state.canControl ||
            snapshot?.supports("sequence.history") != true || !snapshot.supports("files.browse") ||
            category == ObservatoryMediaCategory.TRASH)
        ) return@mapNotNull null
        ObservatoryMediaItem(
            id = entry.id,
            name = entry.name,
            kind = entry.kind,
            sizeBytes = entry.size,
            modifiedMs = entry.modifiedMs,
            expiresAtMs = entry.expiresAtMs,
            contentRevision = entry.contentRevision,
            scope = entry.scope,
            sequenceCount = group?.count ?: 0,
            sequenceRevision = group?.revision ?: 0L
        )
    }
    val canControl = state.canControl
    return ObservatoryMediaUi(
        loading = files.loading,
        loaded = files.loaded,
        category = category,
        query = files.query,
        total = files.total,
        thumbnailRefresh = files.refreshGeneration,
        foreground = state.pointingForeground,
        items = if (category == ObservatoryMediaCategory.TRASH) emptyList() else items,
        trashItems = if (category == ObservatoryMediaCategory.TRASH) items else emptyList(),
        error = files.error,
        canImport = canControl && remoteMediaPicker != null && snapshot?.supports("files.import") == true,
        importBusy = files.importBusy,
        importError = files.importError,
        canShare = false,
        canPreviewFrames = canControl && snapshot?.supports("files.preview") == true,
        canEdit = false,
        canPostStack = false,
        canPlateSolve = canControl && snapshot?.supports("plate.solve") == true,
        canDownload = canControl && snapshot?.supports("files.browse") == true,
        connectionId = state.connectedAtMs,
        controlEpoch = snapshot?.control?.epoch ?: 0L
    )
}

private fun Boolean.then(a: String, b: String?): String = if (this) a else b.orEmpty()

private fun normalizeTargetLabel(value: String): String =
    value.lowercase().filter { it.isLetterOrDigit() }

private fun resolveObservatoryTarget(
    savedName: String,
    catalog: List<ObservatoryTargetUi>
): ObservatoryTargetUi {
    val needle = normalizeTargetLabel(savedName)
    val matched = needle.takeIf(String::isNotEmpty)?.let {
        catalog.firstOrNull { target ->
            listOf(target.id, target.name, "${target.id} · ${target.name}").any { label ->
                normalizeTargetLabel(label) == needle
            } || target.aliases.any { alias -> normalizeTargetLabel(alias) == needle }
        }
    }
    return matched ?: ObservatoryTargetUi(
        id = savedName,
        name = savedName,
        type = "Saved target",
        hasPosition = false
    )
}
