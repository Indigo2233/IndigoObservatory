package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.guide.GuideHistoryPoint
import com.indigo.mobileobservatory.guide.GuideStar
import com.indigo.mobileobservatory.guide.GuideVisuals
import com.indigo.mobileobservatory.camera.GainPreset
import com.indigo.mobileobservatory.camera.TempHistoryPoint
import com.indigo.mobileobservatory.sequence.AutofocusRun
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
    val requiresNewSession: Boolean = false,
    val errorCode: String? = null
) : Exception(message) {
    // Older hosts only supplied a message. Unknown conflicts must not cause
    // a retry with a potentially revoked credential.
    internal val inspectionBusy get() = statusCode == 409 &&
        (errorCode == "busy" || errorCode == null && (message == "review busy" || message == "inspection busy"))
}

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
    val activeController = role == RemoteWorkspaceRole.CONTROL && control?.bool("isController") == true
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
    val autofocusObject = root.obj("autofocus")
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
        horizonRevision = if (activeController) root.nonEmptyString("horizonRevision") else null,
        host = RemoteHostInfo(
            phase = hostObject?.nonEmptyString("phase"),
            clients = hostObject?.integer("clients") ?: 0,
            useHotspot = hostObject?.bool("useHotspot") ?: false,
            hotspotSsid = hostObject?.nonEmptyString("hotspotSsid"),
            addresses = hostObject?.stringList("addresses").orEmpty(),
            message = hostObject?.nonEmptyString("message"),
            virtualObservation = hostObject?.bool("virtualObservation") ?: false,
            virtualObservationBusy = activeController &&
                (hostObject?.bool("virtualObservationBusy") ?: false),
            virtualObservationMessage = if (activeController) {
                hostObject?.nonEmptyString("virtualObservationMessage")
            } else null,
            virtualPoleEastDeg = if (activeController) hostObject?.dbl("virtualPoleEastDeg") else null,
            virtualPoleUpDeg = if (activeController) hostObject?.dbl("virtualPoleUpDeg") else null,
            virtualStarsVisible = if (activeController) {
                hostObject?.bool("virtualStarsVisible") ?: true
            } else true,
            virtualFailedSolvesRemaining = if (activeController) {
                hostObject?.integer("virtualFailedSolvesRemaining") ?: 0
            } else 0,
            virtualDecBacklashMs = if (activeController) {
                hostObject?.integer("virtualDecBacklashMs") ?: 1800
            } else 1800
        ),
        power = RemotePowerInfo(
            batteryPercent = powerObject?.integer("batteryPercent"),
            externalPower = powerObject?.bool("externalPower") ?: false,
            batteryOptimized = powerObject?.bool("batteryOptimized") ?: false,
            thermalStatus = powerObject?.integer("thermalStatus") ?: 0,
            imageFps = powerObject?.dbl("imageFps") ?: 0.0,
            backgroundRestricted = powerObject?.bool("backgroundRestricted"),
            storageLow = powerObject?.bool("storageLow")
        ),
        camera = parseCamera(cameraObject, captureObject, activeController),
        planet = if (activeController)
            parsePlanetPanel(root.obj("planetTracking")) else null,
        mount = parseMount(mountObject, activeController && AUXILIARY_POINTING in capabilities),
        focuser = parseFocuser(focuserObject),
        guide = if (activeController)
            parseGuide(guideObject) else RemoteGuideInfo(),
        sequence = parseSequence(sequenceObject, activeController),
        stack = parseStack(stackObject),
        capture = RemoteCaptureInfo(
            targetName = captureObject?.nonEmptyString("targetName"),
            calibration = captureObject?.nonEmptyString("calibration"),
            captureFormat = captureObject?.str("captureFormat") ?: "JPG",
            recordFormat = captureObject?.str("recordFormat") ?: "MP4"
        ),
        recording = parseRecording(recordingObject),
        autofocus = if (activeController) parseAutofocus(autofocusObject) else null,
        frames = RemoteFramesInfo(
            main = framesObject?.long("main") ?: 0L,
            stack = framesObject?.long("stack") ?: 0L,
            guide = framesObject?.long("guide") ?: 0L,
            preferred = framesObject?.str("preferred") ?: "main",
            histogram = parseCameraHistogram(framesObject?.obj("histogram")),
            coolingHistory = framesObject?.arr("coolingHistory")?.objects().orEmpty().takeLast(120).mapNotNull { sample ->
                val timestamp = sample.long("ts") ?: return@mapNotNull null
                val sensor = sample.integer("sensor") ?: return@mapNotNull null
                val power = sample.dbl("power")?.toFloat()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                TempHistoryPoint(timestamp, sensor, power)
            }
        ),
        solveCapture = RemoteSolveCaptureInfo(
            sequence = solveCaptureObject?.long("sequence") ?: 0L,
            status = solveCaptureObject?.str("status") ?: "IDLE",
            message = solveCaptureObject?.nonEmptyString("message")
        ),
        polarSolve = parsePolarSolve(polarSolveObject),
        plateSolve = parsePlateSolve(plateSolveObject?.takeIf {
            activeController && (AUXILIARY_POINTING in capabilities ||
                (!it.hasValue("auxiliaryCamera") && !it.hasValue("primaryEstimate") && !it.hasValue("pushSample")))
        }),
        solarScan = parseSolarScan(solarScanObject, mountObject?.bool("canSolarSweep") == true),
        accessories = parseAccessories(accessoriesObject),
        devices = parseDevices(root.obj("devices")),
        equipmentSettings = if (activeController) parseRemoteEquipmentSettingsProjection(root) else null,
        iris = parseRemoteIrisAvailability(root.obj("iris")),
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
            expiresAtMs = item.long("expiresAtMs"),
            contentRevision = item.nonEmptyString("contentRevision")?.takeIf { it.length <= 128 },
            archive = item.obj("archive")?.let {
                val run = it.nonEmptyString("run")?.takeIf { id -> id == item.str("id") && id.startsWith("sg-") }
                    ?: return@let null
                val count = it.integer("count")?.takeIf { n -> n > 0 } ?: return@let null
                SequenceArchiveInfo(run, count, it.long("revision") ?: return@let null)
            }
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

private fun parseCameraHistogram(source: JsonObject?): RemoteCameraHistogram? {
    val raw = source?.arr("bins")?.takeIf { it.size in 1..1024 } ?: return null
    val bins = raw.map { element ->
        (element as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: return null
    }
    return RemoteCameraHistogram(
        bins, source.integer("maxCount") ?: return null,
        source.integer("blackPoint") ?: return null,
        source.integer("whitePoint") ?: return null
    )
}

private fun parseCamera(camera: JsonObject?, capture: JsonObject?, activeController: Boolean = false): RemoteCameraInfo {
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
        sensorWidth = camera?.integer("width") ?: 0,
        sensorHeight = camera?.integer("height") ?: 0,
        detectedBitDepth = camera?.integer("detectedBitDepth") ?: camera?.integer("maxBitDepth") ?: 0,
        bayer = camera?.bool("bayer") ?: false,
        gainBusy = camera?.bool("gainBusy") ?: false,
        offsetStep = camera?.dbl("offsetStep")?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: 1f,
        canSetTarget = coolingInfo?.bool("canSetTarget") ?: false,
        longExposureProgress = camera?.str("longExposureProgress").orEmpty(),
        binningUsesHardware = camera?.bool("binningUsesHardware") ?: false,
        binningUsesSdk = camera?.bool("binningUsesSdk") ?: false,
        binningUsesSoftware = camera?.bool("binningUsesSoftware") ?: false,
        roiApplying = camera?.bool("roiApplying") ?: false,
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
        solarRoiAvailable = activeController && (camera?.bool("solarRoiAvailable") ?: false),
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

private fun parseMount(mount: JsonObject?, auxiliaryAccess: Boolean): RemoteMountInfo {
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
        timeEpochMillis = mount?.long("timeEpochMillis"),
        auxiliary = if (auxiliaryAccess) mount?.obj("auxiliary")?.pointingProjection() else null,
        auxiliaryProgress = if (auxiliaryAccess) precisionGoto?.obj("auxiliary")?.auxiliaryProgress() else null,
        details = parseRemoteMountDetails(mount)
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

private fun parseGuideVisuals(guide: JsonObject): GuideVisuals {
    fun star(data: JsonObject): GuideStar? {
        val x = data.dbl("x")?.toFloat()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        val y = data.dbl("y")?.toFloat()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        return GuideStar(x, y, data.dbl("snr")?.toFloat() ?: 0f, saturated = data.bool("saturated") == true)
    }
    fun markers(key: String) = guide.arr(key).orEmpty().take(300).mapNotNull { (it as? JsonObject)?.let(::star) }
    val history = guide.arr("history").orEmpty().takeLast(240).mapNotNull { item ->
        val row = item as? JsonArray ?: return@mapNotNull null
        fun number(index: Int) = row.getOrNull(index) as? JsonPrimitive
        fun pixels(index: Int) = number(index)?.doubleOrNull?.toFloat()?.takeIf { it.isFinite() }
        GuideHistoryPoint(
            number(0)?.longOrNull ?: return@mapNotNull null,
            pixels(1) ?: return@mapNotNull null, pixels(2) ?: return@mapNotNull null,
            number(3)?.intOrNull ?: 0, number(4)?.intOrNull ?: 0, pixels(5) ?: 0f, pixels(6) ?: 0f
        )
    }
    val windows = guide.obj("rmsByWindow")
    val rms = listOf(50, 100, 200).mapNotNull { size ->
        val values = windows?.arr(size.toString()) ?: return@mapNotNull null
        val finite = values.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.toFloat()?.takeIf(Float::isFinite) }
        if (finite.size != 3 || values.size != 3) return@mapNotNull null
        size to com.indigo.mobileobservatory.guide.GuideRms(finite[0], finite[1], finite[2])
    }.toMap()
    return GuideVisuals(
        guide.integer("frameWidth") ?: 0, guide.integer("frameHeight") ?: 0,
        markers("stars"), markers("referenceStars"), guide.obj("primaryStar")?.let(::star), history,
        guide.obj("profile")?.guideProfile(), guide.obj("measuredStar")?.let(::star), rms
    )
}

private fun parseGuide(guide: JsonObject?): RemoteGuideInfo {
    val stars = guide?.arr("stars")
    return RemoteGuideInfo(
        visuals = guide?.let(::parseGuideVisuals),
        details = guide?.guideDetails() ?: com.indigo.mobileobservatory.guide.GuideDetails(),
        connected = guide?.bool("connected") ?: false,
        running = guide?.bool("running") ?: false,
        calibrating = guide?.bool("calibrating") ?: false,
        locked = guide?.bool("locked") ?: false,
        exposing = guide?.bool("exposing") ?: false,
        exposureRequested = guide?.bool("exposureRequested") ?: false,
        autoStarting = guide?.bool("autoStarting") ?: false,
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
        hasPrimaryStar = guide?.bool("selectedReference") ?: (guide?.obj("primaryStar") != null),
        gainBusy = guide?.bool("gainBusy") ?: false,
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
        writable = it.bool("writable") ?: true,
        kind = it.str("kind") ?: "NATIVE_GAIN",
        helper = it.str("helper") ?: "NONE",
        allowedValues = it.arr("allowedValues").orEmpty().mapNotNull { value ->
            (value as? JsonPrimitive)?.doubleOrNull?.toFloat()?.takeIf { candidate -> candidate.isFinite() }
        },
        presets = it.arr("presets")?.objects().orEmpty().mapNotNull { preset ->
            val value = preset.dbl("value")?.toFloat()?.takeIf { number -> number.isFinite() } ?: return@mapNotNull null
            val label = preset.nonEmptyString("label") ?: return@mapNotNull null
            GainPreset(value, label)
        },
        decimalPlaces = it.integer("decimalPlaces")?.takeIf { places -> places in 0..6 },
        continuous = it.bool("continuous") ?: false
    )
}

private fun parseSequence(sequence: JsonObject?, activeController: Boolean): RemoteSequenceInfo {
    val rows = sequence?.arr("rows")
    val targets = sequence?.arr("targets")
    val firstRow = rows?.firstOrNull() as? JsonObject
    val unknownPolicy = sequence != null && "centerPolicy" in sequence &&
        sequence.str("centerPolicy")?.let(com.indigo.mobileobservatory.sequence.SequenceCenterPolicy::parse) == null
    return RemoteSequenceInfo(
        archive = if (activeController) sequence?.obj("history")?.let {
            val id = it.nonEmptyString("run")?.takeIf { value -> value.length <= 80 } ?: return@let null
            val count = it.integer("count")?.takeIf { n -> n > 0 } ?: return@let null
            SequenceArchiveInfo(id, count, it.long("revision") ?: return@let null)
        } else null,
        treeEditor = sequence?.bool("treeEditor") == true,
        runNodeId = sequence?.str("runNodeId"),
        nodeStatus = sequence?.obj("nodeStatus")?.mapValues { (_, value) ->
            (value as? JsonPrimitive)?.contentOrNull.orEmpty()
        }.orEmpty(),
        revision = sequence?.integer("revision")?.takeUnless { unknownPolicy },
        planTitle = sequence?.str("planTitle").orEmpty(),
        overviewZh = sequence?.str("overviewZh").orEmpty(),
        overviewEn = sequence?.str("overviewEn").orEmpty(),
        overviewComplete = !unknownPolicy && sequence?.bool("overviewComplete") == true,
        phase = sequence?.str("phase") ?: "idle",
        message = sequence?.nonEmptyString("message"),
        framesDone = sequence?.integer("framesDone") ?: 0,
        plannedFrames = sequence?.integer("plannedFrames"),
        locked = unknownPolicy || sequence?.bool("locked") == true,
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
        savedTargets = sequence?.stringList("savedTargets").orEmpty(),
        draft = sequence?.let(::parseSimpleDraft),
        autofocus = if (activeController) parseAutofocusRuns(sequence?.arr("autofocus")) else emptyList(),
        altitudeCurve = if (activeController) parseAltitudeCurve(sequence?.arr("altitudeCurve")) else emptyList()
    )
}

internal fun parseAltitudeCurve(values: JsonArray?): List<Double> =
    values?.mapNotNull { element ->
        val value = (element as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        value.takeIf { it.isFinite() && it in -90.0..90.0 }
    }.orEmpty()

private fun parseAutofocusMeasurement(obj: JsonObject?): RemoteAutofocusMeasurementInfo? {
    if (obj == null) return null
    val hfr = obj.dbl("hfr")?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val uncertainty = obj.dbl("uncertainty")?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val stars = obj.integer("stars")?.takeIf { it >= 0 } ?: return null
    return RemoteAutofocusMeasurementInfo(hfr, uncertainty, stars)
}

private fun parseAutofocusFit(obj: JsonObject?): RemoteAutofocusFitInfo? {
    if (obj == null) return null
    val center = obj.dbl("center")?.takeIf(Double::isFinite) ?: return null
    val scale = obj.dbl("scale")?.takeIf(Double::isFinite) ?: return null
    val a = obj.dbl("a")?.takeIf(Double::isFinite) ?: return null
    val b = obj.dbl("b")?.takeIf(Double::isFinite) ?: return null
    val c = obj.dbl("c")?.takeIf(Double::isFinite) ?: return null
    val model = obj.nonEmptyString("model")?.lowercase() ?: "hyperbolic"
    val rSquared = obj.dbl("rSquared")?.takeIf(Double::isFinite)
    val rejected = obj.arr("rejectedPositions")?.mapNotNull { elem ->
        (elem as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
    }.orEmpty()
    return RemoteAutofocusFitInfo(center, scale, a, b, c, model, rSquared, rejected)
}

private fun parseAutofocus(obj: JsonObject?): RemoteAutofocusInfo? {
    if (obj == null) return null
    val phase = obj.nonEmptyString("phase")?.uppercase() ?: return null
    val samples = obj.arr("samples")?.mapNotNull { element ->
        val sample = element as? JsonObject ?: return@mapNotNull null
        val position = sample.integer("position") ?: return@mapNotNull null
        val hfr = sample.dbl("hfr")?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
        val uncertainty = sample.dbl("uncertainty")?.takeIf { it.isFinite() && it >= 0.0 }
            ?: return@mapNotNull null
        val stars = sample.integer("stars")?.takeIf { it >= 0 } ?: return@mapNotNull null
        RemoteAutofocusSampleInfo(position, hfr, uncertainty, stars)
    }.orEmpty()
    return RemoteAutofocusInfo(
        phase = phase,
        samples = samples,
        baseline = parseAutofocusMeasurement(obj.obj("baseline")),
        fit = parseAutofocusFit(obj.obj("fit")),
        target = obj.integer("target"),
        validation = parseAutofocusMeasurement(obj.obj("validation")),
        sampledPositions = obj.integer("sampledPositions")?.coerceAtLeast(0) ?: samples.size,
        plannedPositions = obj.integer("plannedPositions")?.coerceAtLeast(0) ?: 0,
        positionRestored = obj.bool("positionRestored") == true,
        fieldRevision = obj.long("fieldRevision") ?: 0L,
        issue = obj.nonEmptyString("issue")?.uppercase(),
        detail = obj.nonEmptyString("detail")
    )
}

private fun parseAutofocusRuns(values: JsonArray?): List<AutofocusRun> =
    values?.mapNotNull { element ->
        val run = element as? JsonObject ?: return@mapNotNull null
        val atMillis = run.long("atMillis") ?: return@mapNotNull null
        val position = run.integer("position") ?: return@mapNotNull null
        val hfr = run.dbl("hfr")?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
        val temperatureC = run.dbl("temperatureC")?.takeIf(Double::isFinite)
        val filter = run.nonEmptyString("filter")
        val curve = parseAutofocusCurve(run.arr("curve"))
        AutofocusRun(
            atMillis = atMillis,
            temperatureC = temperatureC,
            filter = filter,
            position = position,
            hfr = hfr,
            curve = curve
        )
    }.orEmpty()

private fun parseAutofocusCurve(values: JsonArray?): List<Pair<Int, Double>> =
    values?.mapNotNull { pointElement ->
        val point = pointElement as? JsonObject ?: return@mapNotNull null
        val position = point.integer("position") ?: return@mapNotNull null
        val hfr = point.dbl("hfr")?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
        position to hfr
    }.orEmpty()

private fun parseStack(stack: JsonObject?): RemoteStackInfo = RemoteStackInfo(
    workbench = stack?.obj("workbench")?.readStackWorkbench(),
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
    generation = stack?.long("generation") ?: 0L,
    targetLocked = stack?.bool("targetLocked") ?: false,
    hasResult = stack?.bool("hasResult") ?: false,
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

internal fun JsonObject.polarReading(): com.indigo.mobileobservatory.ui.model.PolarAxisReading? {
    fun angle(key: String) = dbl(key)?.takeIf(Double::isFinite)
    return com.indigo.mobileobservatory.ui.model.PolarAxisReading(
        angle("axisAzimuthDeg") ?: return null, angle("axisAltitudeDeg") ?: return null,
        angle("azimuthErrorDeg") ?: return null, angle("altitudeErrorDeg") ?: return null,
        angle("totalErrorDeg") ?: return null, bool("spreadLarge") == true,
        bool("errorLarge") == true, long("reference") ?: 0
    )
}

private fun parsePolarSolve(solve: JsonObject?): RemotePolarSolveInfo = RemotePolarSolveInfo(
    workflow = solve?.bool("workflow") == true,
    point = solve?.integer("point") ?: 0,
    axis = solve?.obj("axis")?.polarReading(),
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

internal fun JsonObject.exposureFrame(): com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame? {
    if (str("frame") != "J2000") return null
    return com.indigo.mobileobservatory.ui.model.ObservatoryExposureFrame(
        dbl("raHours")?.takeIf { it in 0.0..24.0 } ?: return null,
        dbl("decDegrees")?.takeIf { it in -90.0..90.0 } ?: return null,
        dbl("widthDeg")?.takeIf { it.isFinite() && it > 0.0 } ?: return null,
        dbl("heightDeg")?.takeIf { it.isFinite() && it > 0.0 } ?: return null,
        dbl("positionAngleDeg")?.takeIf(Double::isFinite) ?: return null
    )
}

private fun parsePlateSolve(solve: JsonObject?): RemotePlateSolveInfo {
    val hints = solve?.obj("hints")
    return RemotePlateSolveInfo(
        auxiliaryCamera = solve?.nonEmptyString("auxiliaryCamera"),
        pushSample = solve?.obj("pushSample")?.pushSample(),
        primaryEstimate = solve?.obj("primaryEstimate")?.primaryEstimate(),
        framing = solve?.obj("framing")?.exposureFrame()?.takeIf { solve.str("status") == "READY" },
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
        ),
        log = solve?.nonEmptyString("log").orEmpty()
    )
}

private fun parseSolarScan(solar: JsonObject?, canSolarSweep: Boolean): RemoteSolarScanInfo {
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
        slitMode = solar.str("slitMode") ?: "OFF",
        message = solar.nonEmptyString("message"),
        lastManualTrialFileId = solar.nonEmptyString("lastManualTrialFileId"),
        lastManualTrialName = solar.nonEmptyString("lastManualTrialName"),
        weakFrames = solar.integer("weakFrames") ?: 0,
        hasRuns = solar.bool("hasRuns") ?: false,
        details = solar.solarTrialDetails(canSolarSweep),
        historyUpdating = solar.bool("historyUpdating") == true,
        historyRevision = solar.long("historyRevision") ?: 0L,
        historyMessage = solar.nonEmptyString("historyMessage"),
        lastProducts = solar.obj("lastReconstruction")?.solarProducts()
    )
}

private fun parseAccessories(accessories: JsonObject?): RemoteAccessoriesInfo {
    val filterWheel = accessories?.obj("filterWheel")
    val cover = accessories?.obj("cover")
    val rotator = accessories?.obj("rotator")
    val powerBox = accessories?.obj("powerBox")
    val environment = accessories?.obj("environment")
    val powerCapabilities = powerBox?.obj("capabilities")
    val powerTelemetry = powerBox?.obj("telemetry")
    val heaterMaxLevel = (environment?.integer("heaterMaxLevel") ?: 0).coerceAtLeast(0)
    val fanMaxLevel = (environment?.integer("fanMaxLevel") ?: 0).coerceAtLeast(0)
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
        ),
        environment = RemoteCameraEnvironmentInfo(
            heaterSupported = environment?.bool("heaterSupported") ?: false,
            heaterLevel = (environment?.integer("heaterLevel") ?: 0).coerceIn(0, heaterMaxLevel),
            heaterMaxLevel = heaterMaxLevel,
            fanSupported = environment?.bool("fanSupported") ?: false,
            fanLevel = (environment?.integer("fanLevel") ?: 0).coerceIn(0, fanMaxLevel),
            fanMaxLevel = fanMaxLevel
        )
    )
}
