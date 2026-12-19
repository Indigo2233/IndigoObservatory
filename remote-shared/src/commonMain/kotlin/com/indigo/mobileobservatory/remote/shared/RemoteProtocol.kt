package com.indigo.mobileobservatory.remote.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal val remoteJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
}

class RemoteProtocolException(message: String) : Exception(message)

class RemoteApiException(
    val statusCode: Int,
    message: String,
    val requiresNewSession: Boolean = false
) : Exception(message)

data class RemoteCommandResult(
    val ok: Boolean,
    val message: String,
    val commandId: String? = null,
    val result: JsonObject? = null,
    val replayed: Boolean = false
)

data class RemoteFilePage(
    val total: Int,
    val offset: Int,
    val limit: Int,
    val files: List<RemoteFileEntry>
)

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.element(key: String): JsonElement? = this[key]
internal fun JsonObject.hasValue(key: String): Boolean {
    val value = this[key]
    return value != null && value !is JsonNull
}
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.dbl(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.integer(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.stringList(key: String): List<String> =
    arr(key)?.mapNotNull { element ->
        (element as? JsonPrimitive)?.contentOrNull
    }.orEmpty()

internal fun JsonObject.nonEmptyString(key: String): String? =
    str(key)?.trim()?.takeIf(String::isNotEmpty)

internal fun JsonArray?.objects(): List<JsonObject> =
    this?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonArray?.strings(): List<String> =
    this?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

internal fun parseStateResponse(body: String): RemoteSnapshot {
    val root = try {
        remoteJson.parseToJsonElement(body).jsonObject
    } catch (_: Throwable) {
        throw RemoteProtocolException("主机返回了无效的状态数据")
    }
    if (root.bool("ok") == false) {
        throw RemoteProtocolException(root.str("message")?.takeIf(String::isNotBlank) ?: "主机返回错误")
    }
    val protocol = root.obj("protocol")
    val capabilities = protocol?.arr("capabilities").strings().toSet()
    val client = root.obj("client")
    val role = when (root.str("role")?.lowercase()) {
        "control" -> RemoteWorkspaceRole.CONTROL
        "view" -> RemoteWorkspaceRole.VIEW
        else -> RemoteWorkspaceRole.UNKNOWN
    }
    val control = root.obj("control")
    val hostObject = root.obj("host")
    val powerObject = root.obj("power")
    val cameraObject = root.obj("camera")
    val mountObject = root.obj("mount")
    val focuserObject = root.obj("focuser")
    val guideObject = root.obj("guide")
    val sequenceObject = root.obj("sequence")
    val stackObject = root.obj("stack")
    val captureObject = root.obj("capture")
    val recordingObject = root.obj("recording")
    val framesObject = root.obj("frames")
    val solveCaptureObject = root.obj("solveCapture")
    val polarSolveObject = hostObject?.obj("polarSolve")
    val plateSolveObject = hostObject?.obj("plateSolve")
    val solarScanObject = hostObject?.obj("solarScan")
    val accessoriesObject = root.obj("accessories")

    return RemoteSnapshot(
        role = role,
        protocolVersion = protocol?.integer("version") ?: 1,
        minimumClientVersion = protocol?.integer("minimumClientVersion") ?: 1,
        capabilities = capabilities,
        clientKind = client?.str("kind") ?: "web",
        serverTime = root.str("serverTime"),
        statusMessage = root.nonEmptyString("statusMessage"),
        control = parseControlObject(control),
        host = RemoteHostInfo(
            phase = hostObject?.nonEmptyString("phase"),
            clients = hostObject?.integer("clients") ?: 0,
            useHotspot = hostObject?.bool("useHotspot") ?: false,
            hotspotSsid = hostObject?.nonEmptyString("hotspotSsid"),
            addresses = hostObject?.stringList("addresses").orEmpty(),
            message = hostObject?.nonEmptyString("message"),
            virtualObservation = hostObject?.bool("virtualObservation") ?: false
        ),
        power = RemotePowerInfo(
            batteryPercent = powerObject?.integer("batteryPercent"),
            externalPower = powerObject?.bool("externalPower") ?: false,
            batteryOptimized = powerObject?.bool("batteryOptimized") ?: false,
            thermalStatus = powerObject?.integer("thermalStatus") ?: 0,
            imageFps = powerObject?.dbl("imageFps") ?: 0.0
        ),
        camera = parseCamera(cameraObject, captureObject),
        mount = parseMount(mountObject),
        focuser = parseFocuser(focuserObject),
        guide = parseGuide(guideObject),
        sequence = parseSequence(sequenceObject),
        stack = parseStack(stackObject),
        capture = RemoteCaptureInfo(
            targetName = captureObject?.nonEmptyString("targetName"),
            calibration = captureObject?.nonEmptyString("calibration"),
            captureFormat = captureObject?.str("captureFormat") ?: "JPG",
            recordFormat = captureObject?.str("recordFormat") ?: "MP4"
        ),
        recording = parseRecording(recordingObject),
        frames = RemoteFramesInfo(
            main = framesObject?.long("main") ?: 0L,
            stack = framesObject?.long("stack") ?: 0L,
            guide = framesObject?.long("guide") ?: 0L,
            preferred = framesObject?.str("preferred") ?: "main"
        ),
        solveCapture = RemoteSolveCaptureInfo(
            sequence = solveCaptureObject?.long("sequence") ?: 0L,
            status = solveCaptureObject?.str("status") ?: "IDLE",
            message = solveCaptureObject?.nonEmptyString("message")
        ),
        polarSolve = parsePolarSolve(polarSolveObject),
        plateSolve = parsePlateSolve(plateSolveObject),
        solarScan = parseSolarScan(solarScanObject),
        accessories = parseAccessories(accessoriesObject),
        devices = parseDevices(root.obj("devices"))
    )
}

internal fun parseControlObject(control: JsonObject?): RemoteControlInfo =
    RemoteControlInfo(
        held = control?.bool("held") ?: false,
        isController = control?.bool("isController") ?: false,
        expiresAt = control?.nonEmptyString("expiresAt"),
        epoch = control?.long("epoch") ?: 0L
    )

internal fun parseCommandResponse(body: String, replayed: Boolean = false): RemoteCommandResult {
    val root = try {
        remoteJson.parseToJsonElement(body).jsonObject
    } catch (_: Throwable) {
        throw RemoteProtocolException("主机返回了无效的命令结果")
    }
    return RemoteCommandResult(
        ok = root.bool("ok") ?: false,
        message = root.nonEmptyString("message") ?: if (root.bool("ok") == true) "命令已执行" else "命令失败",
        commandId = root.nonEmptyString("commandId"),
        result = root.obj("result"),
        replayed = replayed
    )
}

internal fun parseFilePage(body: String): RemoteFilePage {
    val root = try {
        remoteJson.parseToJsonElement(body).jsonObject
    } catch (_: Throwable) {
        throw RemoteProtocolException("主机返回了无效的文件列表")
    }
    if (root.bool("ok") == false) {
        throw RemoteProtocolException(root.nonEmptyString("message") ?: "主机返回错误")
    }
    val files = root.arr("files")?.objects().orEmpty().map { item ->
        RemoteFileEntry(
            id = item.str("id").orEmpty(),
            name = item.str("name").orEmpty(),
            relativePath = item.str("relativePath").orEmpty(),
            scope = item.str("scope").orEmpty(),
            kind = item.str("kind").orEmpty(),
            size = item.long("size") ?: 0L,
            modifiedMs = item.long("modifiedMs") ?: 0L,
            expiresAtMs = item.long("expiresAtMs")
        )
    }.filter { it.id.isNotEmpty() }
    return RemoteFilePage(
        total = root.integer("total") ?: files.size,
        offset = root.integer("offset") ?: 0,
        limit = root.integer("limit") ?: files.size,
        files = files
    )
}

internal fun parseErrorMessage(body: String): String? {
    val root = runCatching { remoteJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    return root.nonEmptyString("message")
}

private fun parseCamera(camera: JsonObject?, capture: JsonObject?): RemoteCameraInfo {
    val gainCapabilityObject = camera?.obj("gainCapability")
    val gainCapability = parseGainCapability(gainCapabilityObject)
    val coolingInfo = camera?.obj("coolingInfo")
    val roiObject = camera?.obj("roi")
    val sensorTenths = camera?.integer("sensorTempTenths")
    val sensorTemperature = camera?.dbl("sensorTemperatureC")
        ?: sensorTenths?.let { it / 10.0 }
    return RemoteCameraInfo(
        state = camera?.str("state") ?: "Disconnected",
        name = camera?.nonEmptyString("name"),
        serialNumber = camera?.nonEmptyString("serialNumber"),
        sensorName = camera?.nonEmptyString("sensorName"),
        exposureUs = camera?.dbl("exposureUs") ?: 0.0,
        exposureMinUs = camera?.dbl("exposureMinUs"),
        exposureMaxUs = camera?.dbl("exposureMaxUs"),
        exposureUiMinUs = camera?.dbl("exposureUiMinUs"),
        exposureUiMaxUs = camera?.dbl("exposureUiMaxUs"),
        gain = camera?.dbl("gain") ?: 0.0,
        gainLabel = camera?.str("gainLabel") ?: gainCapability?.label ?: "Gain",
        gainUnit = camera?.nonEmptyString("gainUnit") ?: gainCapability?.unit,
        offset = camera?.dbl("offset"),
        offsetMin = camera?.dbl("offsetMin"),
        offsetMax = camera?.dbl("offsetMax"),
        offsetLabel = camera?.str("offsetLabel") ?: "Offset",
        binning = camera?.integer("binning") ?: 1,
        pixelFormat = camera?.str("pixelFormat") ?: "MONO8",
        supportedPixelFormats = camera?.stringList("supportedPixelFormats").orEmpty(),
        readoutMode = camera?.str("readoutMode") ?: "NORMAL",
        supportedReadoutModes = camera?.stringList("supportedReadoutModes").orEmpty(),
        usbBandwidth = camera?.integer("usbBandwidth"),
        usbBandwidthMin = camera?.integer("usbBandwidthMin"),
        usbBandwidthMax = camera?.integer("usbBandwidthMax"),
        imagingWidth = camera?.integer("imagingWidth") ?: 0,
        imagingHeight = camera?.integer("imagingHeight") ?: 0,
        roi = RemoteRoiInfo(
            x = roiObject?.integer("x") ?: 0,
            y = roiObject?.integer("y") ?: 0,
            width = roiObject?.integer("width") ?: 0,
            height = roiObject?.integer("height") ?: 0
        ),
        supportsRoi = camera?.bool("supportsHostRoi") ?: false,
        roiMinWidth = camera?.integer("roiMinWidth") ?: 8,
        roiMinHeight = camera?.integer("roiMinHeight") ?: 8,
        roiWidthStep = camera?.integer("roiWidthStep") ?: 8,
        roiHeightStep = camera?.integer("roiHeightStep") ?: 8,
        roiOffsetXStep = camera?.integer("roiOffsetXStep") ?: 1,
        roiOffsetYStep = camera?.integer("roiOffsetYStep") ?: 1,
        previewPaused = camera?.bool("previewPaused") ?: false,
        fps = camera?.dbl("fps") ?: 0.0,
        autoStretch = camera?.bool("autoStretch") ?: true,
        lp750Enabled = camera?.bool("lp750Enabled") ?: false,
        longExposureEnabled = camera?.bool("longExposureEnabled") ?: false,
        coolerOn = camera?.bool("coolerOn") ?: false,
        targetTempTenths = camera?.integer("targetTempTenths") ?: 0,
        sensorTemperatureC = sensorTemperature,
        coolingPowerPct = camera?.dbl("coolingPowerPct") ?: 0.0,
        rampStatus = camera?.str("rampStatus") ?: "",
        coolingSupported = coolingInfo?.bool("hasTec") ?: false,
        targetTempMinTenths = coolingInfo?.integer("targetMinTenths"),
        targetTempMaxTenths = coolingInfo?.integer("targetMaxTenths"),
        gainCapability = gainCapability,
        simulated = camera?.bool("simulated") ?: false,
        captureFormat = capture?.str("captureFormat") ?: "JPG",
        autoExposureMode = camera?.str("autoExposureMode") ?: "OFF",
        awbMode = camera?.str("awbMode") ?: "OFF",
        cfa = camera?.str("cfa") ?: "AUTO"
    )
}

private fun parseMount(mount: JsonObject?): RemoteMountInfo {
    val caps = mount?.obj("capabilities")
    val site = mount?.obj("site")
    val precisionGoto = mount?.obj("precisionGoto")
    return RemoteMountInfo(
        state = mount?.str("state") ?: "Disconnected",
        motion = mount?.str("motion") ?: "idle",
        motionLabel = mount?.str("motionLabel") ?: "",
        trackingEnabled = mount?.bool("trackingEnabled"),
        trackingRate = mount?.nonEmptyString("trackingRate"),
        slewRate = mount?.str("slewRate") ?: "RATE_MAX",
        busy = mount?.bool("busy") ?: false,
        protocol = mount?.nonEmptyString("protocol"),
        transport = mount?.nonEmptyString("transport"),
        host = mount?.str("host") ?: "",
        port = mount?.str("port") ?: "",
        raHours = mount?.dbl("raHours"),
        decDegrees = mount?.dbl("decDegrees"),
        siteLatitudeDeg = site?.dbl("latitudeDeg"),
        siteLongitudeDeg = site?.dbl("longitudeDeg"),
        canGoto = caps?.bool("goto") ?: true,
        canSync = caps?.bool("sync") ?: true,
        canManualMove = caps?.bool("manualMove") ?: true,
        canStop = true,
        canHome = caps?.bool("home") ?: true,
        precisionGotoPhase = precisionGoto?.nonEmptyString("phase"),
        precisionGotoMessage = precisionGoto?.nonEmptyString("message"),
        focusPosition = mount?.integer("focusPosition") ?: 0,
        focusMoving = mount?.bool("focusMoving") ?: false,
        timeEpochMillis = mount?.long("timeEpochMillis")
    )
}

private fun parseFocuser(focuser: JsonObject?): RemoteFocuserInfo {
    val info = focuser?.obj("info")
    return RemoteFocuserInfo(
        connected = focuser?.bool("connected") ?: false,
        position = focuser?.integer("position") ?: 0,
        moving = focuser?.bool("moving") ?: false,
        temperatureC = focuser?.dbl("temperatureC"),
        minPosition = info?.integer("minPosition") ?: 0,
        maxPosition = info?.integer("maxPosition") ?: 100_000
    )
}

private fun parseGuide(guide: JsonObject?): RemoteGuideInfo {
    val stars = guide?.arr("stars")
    return RemoteGuideInfo(
        connected = guide?.bool("connected") ?: false,
        running = guide?.bool("running") ?: false,
        calibrating = guide?.bool("calibrating") ?: false,
        locked = guide?.bool("locked") ?: false,
        exposing = guide?.bool("exposing") ?: false,
        status = guide?.str("status") ?: "",
        exposureUs = guide?.dbl("exposureUs") ?: 0.0,
        gain = guide?.dbl("gain") ?: 0.0,
        gainCapability = parseGainCapability(guide?.obj("gainCapability")),
        pixelFormat = guide?.str("pixelFormat") ?: "MONO8",
        supportedPixelFormats = guide?.stringList("supportedPixelFormats").orEmpty(),
        readoutMode = guide?.str("readoutMode") ?: "NORMAL",
        supportedReadoutModes = guide?.stringList("supportedReadoutModes").orEmpty(),
        algorithm = guide?.str("algorithm") ?: "HYSTERESIS",
        calibrationState = guide?.str("calibrationState") ?: "NONE",
        raRmsPx = guide?.dbl("raRmsPx") ?: 0.0,
        decRmsPx = guide?.dbl("decRmsPx") ?: 0.0,
        totalRmsPx = guide?.dbl("totalRmsPx") ?: 0.0,
        multiStarEnabled = guide?.bool("multiStarEnabled") ?: false,
        hasPrimaryStar = guide?.obj("primaryStar") != null,
        starCount = stars?.size ?: 0,
        decAlgorithm = guide?.str("decAlgorithm") ?: "HYSTERESIS",
        calibrationSteps = guide?.integer("calibrationSteps") ?: 10,
        calibrationDistancePx = guide?.dbl("calibrationDistancePx") ?: 25.0,
        calibrationPulseMs = guide?.integer("calibrationPulseMs") ?: 1000,
        raAggressiveness = guide?.dbl("raAggressiveness") ?: 0.8,
        decAggressiveness = guide?.dbl("decAggressiveness") ?: 0.8,
        minMovePx = guide?.dbl("minMovePx") ?: 0.2,
        decMinMovePx = guide?.dbl("decMinMovePx") ?: 0.2,
        reverseRa = guide?.bool("reverseRa") ?: false,
        reverseDec = guide?.bool("reverseDec") ?: false
    )
}

private fun parseGainCapability(cap: JsonObject?): RemoteGainCapabilityInfo? = cap?.let {
    RemoteGainCapabilityInfo(
        label = it.str("label") ?: "Gain",
        unit = it.nonEmptyString("unit"),
        min = it.dbl("min") ?: 0.0,
        max = it.dbl("max") ?: 100.0,
        step = it.dbl("step") ?: 1.0,
        defaultValue = it.dbl("defaultValue") ?: 0.0,
        writable = it.bool("writable") ?: true
    )
}

private fun parseSequence(sequence: JsonObject?): RemoteSequenceInfo {
    val rows = sequence?.arr("rows")
    val targets = sequence?.arr("targets")
    val firstRow = rows?.firstOrNull() as? JsonObject
    return RemoteSequenceInfo(
        phase = sequence?.str("phase") ?: "idle",
        message = sequence?.nonEmptyString("message"),
        framesDone = sequence?.integer("framesDone") ?: 0,
        plannedFrames = sequence?.integer("plannedFrames"),
        locked = sequence?.bool("locked") ?: false,
        requiresSkip = sequence?.bool("requiresSkip") ?: false,
        title = sequence?.str("title") ?: "",
        raHours = sequence?.dbl("raHours") ?: 0.0,
        decDegrees = sequence?.dbl("decDegrees") ?: 0.0,
        positionAngleDeg = sequence?.dbl("positionAngleDeg") ?: 0.0,
        exposureSeconds = sequence?.dbl("exposureSeconds")
            ?: firstRow?.dbl("exposureSeconds") ?: 0.0,
        gain = sequence?.integer("gain") ?: firstRow?.integer("gain") ?: 0,
        count = sequence?.integer("count") ?: firstRow?.integer("count") ?: 0,
        rowCount = rows?.size ?: 0,
        targetCount = targets?.size ?: 0,
        mode = sequence?.str("mode") ?: "simple",
        slewBefore = sequence?.bool("slewBefore") ?: false,
        centerBefore = sequence?.bool("centerBefore") ?: false,
        guideBefore = sequence?.bool("guideBefore") ?: false,
        autofocusBefore = sequence?.bool("autofocusBefore") ?: false,
        templates = sequence?.stringList("templates").orEmpty(),
        setTemplates = sequence?.stringList("setTemplates").orEmpty(),
        savedTargets = sequence?.stringList("savedTargets").orEmpty()
    )
}

private fun parseStack(stack: JsonObject?): RemoteStackInfo = RemoteStackInfo(
    phase = stack?.str("phase") ?: "idle",
    target = stack?.str("target") ?: "",
    received = stack?.integer("received") ?: 0,
    accepted = stack?.integer("accepted") ?: 0,
    rejected = stack?.integer("rejected") ?: 0,
    dropped = stack?.integer("dropped") ?: 0,
    exposureSeconds = stack?.dbl("exposureSeconds") ?: 0.0,
    stars = stack?.integer("stars") ?: 0,
    rmsPixels = stack?.dbl("rmsPixels") ?: 0.0,
    rotationDegrees = stack?.dbl("rotationDegrees") ?: 0.0,
    reason = stack?.nonEmptyString("reason")
)

private fun parseRecording(recording: JsonObject?): RemoteRecordingInfo = RemoteRecordingInfo(
    active = recording?.bool("active") ?: false,
    finalizing = recording?.bool("finalizing") ?: false,
    format = recording?.str("format") ?: "MP4",
    limitType = recording?.str("limitType")?.uppercase() ?: "NONE",
    limitValue = recording?.integer("limitValue") ?: 0,
    frameCount = recording?.integer("frameCount") ?: 0,
    durationMs = recording?.long("durationMs") ?: 0L,
    bytes = recording?.long("bytes") ?: 0L
)

private fun parseDevices(devices: JsonObject?): RemoteDevicesInfo {
    if (devices == null) return RemoteDevicesInfo()
    fun cameras(key: String): List<RemoteCameraDeviceInfo> =
        devices.arr(key)?.objects().orEmpty().map { item ->
            RemoteCameraDeviceInfo(
                index = item.integer("index") ?: 0,
                name = item.str("name").orEmpty(),
                serialNumber = item.str("serialNumber").orEmpty(),
                brand = item.str("brand").orEmpty()
            )
        }
    val accessories = devices.arr("accessories")?.objects().orEmpty().map { item ->
        RemoteAccessoryDeviceInfo(
            name = item.str("name").orEmpty(),
            type = item.str("type").orEmpty(),
            usbDeviceId = item.integer("usbDeviceId") ?: 0,
            serialRoles = item.stringList("serialRoles"),
            probing = item.bool("probing") ?: false
        )
    }
    return RemoteDevicesInfo(
        mainCameras = cameras("mainCameras"),
        guideCameras = cameras("guideCameras"),
        accessories = accessories
    )
}

private fun parsePolarSolve(solve: JsonObject?): RemotePolarSolveInfo = RemotePolarSolveInfo(
    sequence = solve?.long("sequence") ?: 0L,
    status = solve?.str("status") ?: "IDLE",
    message = solve?.nonEmptyString("message"),
    raDeg = solve?.dbl("raDeg"),
    decDeg = solve?.dbl("decDeg"),
    fovWidthDeg = solve?.dbl("fovWidthDeg"),
    fovHeightDeg = solve?.dbl("fovHeightDeg"),
    rotationDeg = solve?.dbl("rotationDeg"),
    arcsecPerPixel = solve?.dbl("arcsecPerPixel"),
    elapsedMs = solve?.long("elapsedMs") ?: 0L,
    matchedStars = solve?.integer("matchedStars") ?: 0,
    rmsResidualDeg = solve?.dbl("rmsResidualDeg"),
    confidence = solve?.dbl("confidence"),
    capturedAtMs = solve?.long("capturedAtUtcMs"),
    imageWidth = solve?.integer("imageWidth") ?: 0,
    imageHeight = solve?.integer("imageHeight") ?: 0,
    previewFileId = solve?.nonEmptyString("previewFileId"),
    previewName = solve?.nonEmptyString("previewName")
)

private fun parsePlateSolve(solve: JsonObject?): RemotePlateSolveInfo {
    val hints = solve?.obj("hints")
    return RemotePlateSolveInfo(
        sequence = solve?.long("sequence") ?: 0L,
        status = solve?.str("status") ?: "IDLE",
        message = solve?.nonEmptyString("message"),
        raDeg = solve?.dbl("raDeg"),
        decDeg = solve?.dbl("decDeg"),
        raHms = solve?.nonEmptyString("raHms"),
        decDms = solve?.nonEmptyString("decDms"),
        fovWidthDeg = solve?.dbl("fovWidthDeg"),
        fovHeightDeg = solve?.dbl("fovHeightDeg"),
        rotationDeg = solve?.dbl("rotationDeg"),
        arcsecPerPixel = solve?.dbl("arcsecPerPixel"),
        elapsedMs = solve?.long("elapsedMs") ?: 0L,
        matchedStars = solve?.integer("matchedStars") ?: 0,
        rmsResidualDeg = solve?.dbl("rmsResidualDeg"),
        confidence = solve?.dbl("confidence"),
        measuredFocalLengthMm = solve?.dbl("measuredFocalLengthMm"),
        imageWidth = solve?.integer("imageWidth") ?: 0,
        imageHeight = solve?.integer("imageHeight") ?: 0,
        hints = RemoteSolveHintsInfo(
            width = hints?.integer("width") ?: 0,
            height = hints?.integer("height") ?: 0,
            pixelSizeUm = hints?.dbl("pixelSizeUm"),
            focalLengthMm = hints?.dbl("focalLengthMm"),
            binning = hints?.integer("binning") ?: 1,
            fovHeightDeg = hints?.dbl("fovHeightDeg"),
            instrumentName = hints?.nonEmptyString("instrumentName")
        )
    )
}

private fun parseSolarScan(solar: JsonObject?): RemoteSolarScanInfo {
    if (solar == null) return RemoteSolarScanInfo()
    return RemoteSolarScanInfo(
        hardwareActive = solar.bool("hardwareActive") ?: false,
        manualTrialPreparing = solar.bool("manualTrialPreparing") ?: false,
        manualTrialRecording = solar.bool("manualTrialRecording") ?: false,
        trialMoving = solar.bool("trialMoving") ?: false,
        mountTesting = solar.bool("mountTesting") ?: false,
        busy = solar.bool("busy") ?: false,
        phase = solar.str("phase") ?: "IDLE",
        progress = solar.dbl("progress") ?: 0.0,
        currentLeg = solar.integer("currentLeg") ?: 0,
        totalLegs = solar.integer("totalLegs") ?: 0,
        completedLegs = solar.integer("completedLegs") ?: 0,
        currentDirection = solar.nonEmptyString("currentDirection"),
        slitMode = solar.str("slitMode") ?: "AUTO",
        message = solar.nonEmptyString("message"),
        lastManualTrialFileId = solar.nonEmptyString("lastManualTrialFileId"),
        lastManualTrialName = solar.nonEmptyString("lastManualTrialName"),
        weakFrames = solar.integer("weakFrames") ?: 0,
        hasRuns = solar.bool("hasRuns") ?: false
    )
}

private fun parseAccessories(accessories: JsonObject?): RemoteAccessoriesInfo {
    val filterWheel = accessories?.obj("filterWheel")
    val cover = accessories?.obj("cover")
    val rotator = accessories?.obj("rotator")
    val powerBox = accessories?.obj("powerBox")
    val powerCapabilities = powerBox?.obj("capabilities")
    val powerTelemetry = powerBox?.obj("telemetry")
    val dcCapabilityCount = powerCapabilities?.arr("dcOutputs")?.size ?: 0
    val usbCapabilityCount = powerCapabilities?.arr("usbOutputs")?.size ?: 0
    val dcOutputs = powerTelemetry?.arr("dcOutputs")?.mapNotNull { element ->
        (element as? JsonPrimitive)?.booleanOrNull
    }.orEmpty().let { values ->
        if (values.isNotEmpty()) values
        else List(dcCapabilityCount) { false }
    }
    val usbOutputs = powerTelemetry?.arr("usbOutputs")?.mapNotNull { element ->
        (element as? JsonPrimitive)?.booleanOrNull
    }.orEmpty().let { values ->
        if (values.isNotEmpty()) values
        else List(usbCapabilityCount) { false }
    }
    val dewCapabilityList = powerCapabilities?.arr("dewHeaters")?.objects().orEmpty()
    val dewCapabilities = dewCapabilityList.associateBy { it.integer("index") ?: 0 }
    val dewCapabilityIndices = dewCapabilityList.map { it.integer("index") ?: 0 }
    val dewTelemetry = powerTelemetry?.arr("dewHeaters")?.objects().orEmpty()
    val dewHeaters = dewTelemetry.mapIndexed { position, item ->
        val index = item.integer("index") ?: dewCapabilityIndices.getOrNull(position) ?: position
        val capability = dewCapabilities[index]
        RemoteDewHeaterInfo(
            index = index,
            enabled = item.bool("enabled") ?: false,
            mode = item.nonEmptyString("mode"),
            outputValue = item.dbl("outputValue") ?: 0.0,
            supportedModes = capability?.stringList("supportedModes").orEmpty(),
            supportsEnabledSwitch = capability?.bool("supportsEnabledSwitch") ?: true,
            manualOutputMaximum = capability?.integer("manualOutputMaximum") ?: 100
        )
    }.ifEmpty {
        dewCapabilityList.map { capability ->
            val index = capability.integer("index") ?: 0
            RemoteDewHeaterInfo(
                index = index,
                supportedModes = capability.stringList("supportedModes"),
                supportsEnabledSwitch = capability.bool("supportsEnabledSwitch") ?: true,
                manualOutputMaximum = capability.integer("manualOutputMaximum") ?: 100
            )
        }.sortedBy { it.index }
    }
    return RemoteAccessoriesInfo(
        filterWheel = RemoteFilterWheelInfo(
            connected = filterWheel?.bool("connected") ?: false,
            name = filterWheel?.nonEmptyString("name"),
            slotCount = filterWheel?.integer("slotCount") ?: 0,
            position = filterWheel?.integer("position") ?: 0,
            slotNames = filterWheel?.stringList("slotNames").orEmpty(),
            moving = filterWheel?.bool("moving") ?: false,
            bidirectional = filterWheel?.bool("bidirectional") ?: false
        ),
        cover = RemoteCoverInfo(
            connected = cover?.bool("connected") ?: false,
            deviceInfo = cover?.nonEmptyString("deviceInfo"),
            coverState = cover?.str("coverState") ?: "UNKNOWN",
            calibratorState = cover?.str("calibratorState") ?: "UNKNOWN",
            brightness = cover?.integer("brightness") ?: 0,
            maxBrightness = cover?.integer("maxBrightness") ?: 0
        ),
        rotator = RemoteRotatorInfo(
            connected = rotator?.bool("connected") ?: false,
            deviceInfo = rotator?.nonEmptyString("deviceInfo"),
            angleDegrees = rotator?.dbl("angleDegrees") ?: 0.0,
            moving = rotator?.bool("moving") ?: false,
            reversed = rotator?.bool("reversed") ?: false,
            hold = rotator?.bool("hold") ?: false,
            supportsHold = rotator?.bool("supportsHold") ?: false
        ),
        powerBox = RemotePowerBoxInfo(
            connected = powerBox?.bool("connected") ?: false,
            ambientTemperatureC = powerTelemetry?.dbl("ambientTemperatureC"),
            deviceTemperatureC = powerTelemetry?.dbl("deviceTemperatureC"),
            humidityPercent = powerTelemetry?.dbl("humidityPercent"),
            inputVoltageV = powerTelemetry?.dbl("inputVoltageV"),
            outputPowerW = powerTelemetry?.dbl("outputPowerW"),
            dcOutputs = dcOutputs,
            usbOutputs = usbOutputs,
            usbMasterEnabled = powerTelemetry?.bool("usbMasterEnabled"),
            usbMasterSupported = powerCapabilities?.obj("usbMasterOutput") != null,
            dewHeaters = dewHeaters
        )
    )
}
