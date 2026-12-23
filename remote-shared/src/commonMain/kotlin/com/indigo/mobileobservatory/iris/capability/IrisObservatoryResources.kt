package com.indigo.mobileobservatory.iris.capability

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object IrisObservatoryResourceIds {
    val CURRENT_DRAFT = IrisResourceId("iris.sequence.draft.current")
    val SKY_STATE = IrisResourceId("iris.sky.state")
    val CAPTURE_STATE = IrisResourceId("iris.capture.state")
    val EQUIPMENT_STATE = IrisResourceId("iris.equipment.state")
    val ENVIRONMENT_STATE = IrisResourceId("iris.environment.state")
    val REMOTE_STATE = IrisResourceId("iris.remote.state")
    val SEQUENCE_STATE = IrisResourceId("iris.sequence.runtime")
    val GUIDING_STATE = IrisResourceId("iris.guide.state")
    val STACKING_STATE = IrisResourceId("iris.stacking.state")
    val MOUNT_STATE = IrisResourceId("iris.mount.state")
    val SOLAR_SCAN_STATE = IrisResourceId("iris.solar.scan")
    val PLATE_SOLVE_STATE = IrisResourceId("iris.plateSolve.state")
}

/** Built-in read-only resources that `compute` can resolve without model-supplied handles. */
object IrisObservatoryResourceModule {
    const val CURRENT_DRAFT_BINDING = "current_draft"
    const val SKY_STATE_BINDING = "current_sky"
    const val CAPTURE_STATE_BINDING = "current_capture"
    const val EQUIPMENT_STATE_BINDING = "current_equipment"
    const val ENVIRONMENT_STATE_BINDING = "current_environment"
    const val REMOTE_STATE_BINDING = "current_remote"
    const val SEQUENCE_STATE_BINDING = "current_sequence"
    const val GUIDING_STATE_BINDING = "current_guiding"
    const val STACKING_STATE_BINDING = "current_stacking"
    const val MOUNT_STATE_BINDING = "current_mount"
    const val SOLAR_SCAN_STATE_BINDING = "current_solar_scan"
    const val PLATE_SOLVE_STATE_BINDING = "current_plate_solve"

    val bindingAliases: Map<String, IrisResourceId> = mapOf(
        CURRENT_DRAFT_BINDING to IrisObservatoryResourceIds.CURRENT_DRAFT,
        SKY_STATE_BINDING to IrisObservatoryResourceIds.SKY_STATE,
        CAPTURE_STATE_BINDING to IrisObservatoryResourceIds.CAPTURE_STATE,
        EQUIPMENT_STATE_BINDING to IrisObservatoryResourceIds.EQUIPMENT_STATE,
        ENVIRONMENT_STATE_BINDING to IrisObservatoryResourceIds.ENVIRONMENT_STATE,
        REMOTE_STATE_BINDING to IrisObservatoryResourceIds.REMOTE_STATE,
        SEQUENCE_STATE_BINDING to IrisObservatoryResourceIds.SEQUENCE_STATE,
        GUIDING_STATE_BINDING to IrisObservatoryResourceIds.GUIDING_STATE,
        STACKING_STATE_BINDING to IrisObservatoryResourceIds.STACKING_STATE,
        MOUNT_STATE_BINDING to IrisObservatoryResourceIds.MOUNT_STATE,
        SOLAR_SCAN_STATE_BINDING to IrisObservatoryResourceIds.SOLAR_SCAN_STATE,
        PLATE_SOLVE_STATE_BINDING to IrisObservatoryResourceIds.PLATE_SOLVE_STATE,
    )

    private val hostSurfaces = setOf(IrisSurface.ANDROID_HOST)
    private val sharedSurfaces = setOf(
        IrisSurface.ANDROID_HOST,
        IrisSurface.ANDROID_REMOTE,
        IrisSurface.WEB_REMOTE,
    )
    private val connectionStates = arrayOf("connected", "connecting", "disconnected", "enumerating", "error")
    private val mountConnectionStates = arrayOf("connected", "connecting", "disconnected", "error")
    private val trackingRates = arrayOf("OFF", "SIDEREAL", "SOLAR", "LUNAR")
    private val precisionGotoPhases = arrayOf(
        "IDLE", "SLEWING", "SETTLING", "CAPTURING", "SOLVING", "SYNCING", "CORRECTING",
        "SUCCEEDED", "CANCELLED", "FAILED",
    )
    private val solarPhases = arrayOf(
        "IDLE", "PREFLIGHT", "ANALYZING", "MOVING_TO_START", "RECORDING", "SETTLING",
        "RECONSTRUCTING", "COMMITTING", "COMPLETED", "STOPPING", "CANCELLED", "FAILED",
    )

    val descriptors: List<IrisResourceDescriptor> = listOf(
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.CURRENT_DRAFT,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.current-draft.label",
            descriptionKey = "iris.resource.current-draft.description",
            surfaces = hostSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.conversation.draft",
            type = record(
                required("count", quantity("count", setOf("count"), "count")),
                required("exposure_seconds", quantity("time", setOf("s"), "s")),
                required("total_seconds", quantity("time", setOf("s"), "s")),
            ),
            validityMillis = 0L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.SKY_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.sky-state.label",
            descriptionKey = "iris.resource.sky-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.sky.state",
            type = record(
                required("imageType", text(16, "LIGHT", "BIAS", "DARK", "FLAT")),
                optional("captureTarget", text(64)),
                required("cameraConnected", IrisTypeSpec.Flag),
                optional("mountTrackingEnabled", IrisTypeSpec.Flag),
                optional("mountTrackingRate", text(16, *trackingRates)),
                required("precisionGotoActive", IrisTypeSpec.Flag),
                optional("precisionGotoPhase", text(16, *precisionGotoPhases)),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.CAPTURE_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.capture-state.label",
            descriptionKey = "iris.resource.capture-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.camera.state",
            type = record(
                required("cameraStatus", text(16, "connected", "connecting", "disconnected", "enumerating", "error")),
                required("connected", IrisTypeSpec.Flag),
                required("recording", IrisTypeSpec.Flag),
                required("finalizingRecording", IrisTypeSpec.Flag),
                required("virtualObservation", IrisTypeSpec.Flag),
                optional("recordedFrames", quantity("count", setOf("count"), "count")),
                optional("previewPaused", IrisTypeSpec.Flag),
                optional("exposureMicroseconds", quantity("time", setOf("us", "ms", "s"), "us")),
                optional("gain", quantity("gain", setOf("gain"), "gain")),
                optional("binning", quantity("count", setOf("count"), "count")),
                optional("roiWidth", quantity("count", setOf("pixel"), "pixel")),
                optional("roiHeight", quantity("count", setOf("pixel"), "pixel")),
                optional("photoFormat", text(32)),
                optional("videoFormat", text(32)),
                optional("roiApplying", IrisTypeSpec.Flag),
                optional("focusAssist", IrisTypeSpec.Flag),
                optional("planetTrackingMode", text(32)),
                optional("planetTrackingPhase", text(32)),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.EQUIPMENT_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.equipment-state.label",
            descriptionKey = "iris.resource.equipment-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.equipment.state",
            type = record(
                required("cameraStatus", text(16, *connectionStates)),
                required("guideCameraStatus", text(16, *connectionStates)),
                required("mountStatus", text(16, *mountConnectionStates)),
                required("filterWheelConnected", IrisTypeSpec.Flag),
                required("filterWheelMoving", IrisTypeSpec.Flag),
                optional("filterWheelPosition", quantity("count", setOf("count"), "count")),
                required("focuserConnected", IrisTypeSpec.Flag),
                required("focuserMoving", IrisTypeSpec.Flag),
                optional("focuserPosition", quantity("count", setOf("count"), "count")),
                optional("focuserTemperatureC", quantity("temperature", setOf("degC"), "degC")),
                required("coverConnected", IrisTypeSpec.Flag),
                optional("coverState", text(16, "NOT_PRESENT", "CLOSED", "MOVING", "OPEN", "UNKNOWN", "ERROR")),
                optional("calibratorState", text(16, "NOT_PRESENT", "OFF", "NOT_READY", "READY", "UNKNOWN", "ERROR")),
                optional("calibratorBrightness", quantity("count", setOf("count"), "count")),
                required("rotatorConnected", IrisTypeSpec.Flag),
                required("rotatorMoving", IrisTypeSpec.Flag),
                optional("rotatorAngleDeg", quantity("angle", setOf("deg"), "deg")),
                optional("rotatorPositionSteps", quantity("count", setOf("count"), "count")),
                required("powerBoxConnected", IrisTypeSpec.Flag),
                optional("powerBoxDcOutputs", flagSequence(8)),
                optional("powerBoxUsbMaster", IrisTypeSpec.Flag),
                optional("powerBoxUsbOutputs", flagSequence(8)),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.ENVIRONMENT_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.environment-state.label",
            descriptionKey = "iris.resource.environment-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.environment.state",
            type = record(
                required("coolerOn", IrisTypeSpec.Flag),
                required("sensorTemperatureC", temperature()),
                required("targetTemperatureC", temperature()),
                required("coolingPowerPercent", percent()),
                optional("ambientTemperatureC", temperature()),
                optional("humidityPercent", percent()),
                optional("dewPointC", temperature()),
                required("heaterSupported", IrisTypeSpec.Flag),
                required("heaterLevel", count()),
                required("heaterMaxLevel", count()),
                required("fanSupported", IrisTypeSpec.Flag),
                required("fanLevel", count()),
                required("fanMaxLevel", count()),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.REMOTE_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.remote-state.label",
            descriptionKey = "iris.resource.remote-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.remote.state",
            type = record(
                required("remoteAuthority", text(16, "local", "host", "controller", "viewer")),
                required("hostService", text(16, "STOPPED", "STARTING", "RUNNING", "STOPPING", "ERROR")),
                required("useHotspot", IrisTypeSpec.Flag),
                required("controlLinkAvailable", IrisTypeSpec.Flag),
                required("viewingLinkAvailable", IrisTypeSpec.Flag),
                required("clients", quantity("count", setOf("count"), "count")),
                required("publicBroadcast", text(16, "STOPPED", "LIVE", "PAUSED")),
                required("broadcastPortReady", IrisTypeSpec.Flag),
                optional("broadcastViewers", quantity("count", setOf("count"), "count")),
                required("clientConnection", text(16, "STOPPED", "CONNECTING", "CONNECTED", "RECONNECTING", "ERROR")),
                optional("remoteQualification", text(32, "view_only", "active_controller", "control_not_held", "unknown")),
                optional("controlHeld", IrisTypeSpec.Flag),
                optional("isController", IrisTypeSpec.Flag),
                required("clientConnecting", IrisTypeSpec.Flag),
                required("clientReconnecting", IrisTypeSpec.Flag),
                required("hostError", IrisTypeSpec.Flag),
                required("clientError", IrisTypeSpec.Flag),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.SEQUENCE_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.sequence-state.label",
            descriptionKey = "iris.resource.sequence-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.sequence.runtime",
            type = record(
                required("enabled", IrisTypeSpec.Flag),
                required("phase", text(24, "Idle", "Running", "Paused", "Completed", "Stopped", "Interrupted", "Failed")),
                required("framesDone", quantity("count", setOf("count"), "count")),
                required("locked", IrisTypeSpec.Flag),
                required("unconfirmedExposure", IrisTypeSpec.Flag),
                optional("currentInstruction", text(64)),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.GUIDING_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.guiding-state.label",
            descriptionKey = "iris.resource.guiding-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.guide.state",
            type = record(
                required("guideCameraStatus", text(16, "connected", "connecting", "disconnected", "enumerating", "error")),
                required("mainCameraStatus", text(16, "connected", "connecting", "disconnected", "enumerating", "error")),
                required("running", IrisTypeSpec.Flag),
                required("starting", IrisTypeSpec.Flag),
                required("calibrating", IrisTypeSpec.Flag),
                required("calibrationState", text(16, "IDLE", "RUNNING", "COMPLETE", "FAILED")),
                required("calibrationAvailable", IrisTypeSpec.Flag),
                required("starSelected", IrisTypeSpec.Flag),
                required("starCount", quantity("count", setOf("count"), "count")),
                optional("exposureMicroseconds", quantity("time", setOf("us", "ms", "s"), "us")),
                optional("gain", quantity("gain", setOf("gain"), "gain")),
                optional("raRmsPixels", quantity("count", setOf("pixel"), "pixel")),
                optional("decRmsPixels", quantity("count", setOf("pixel"), "pixel")),
                optional("totalRmsPixels", quantity("count", setOf("pixel"), "pixel")),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.STACKING_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.stacking-state.label",
            descriptionKey = "iris.resource.stacking-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.stacking.state",
            type = record(
                required("livePhase", text(24, "EMPTY", "RUNNING", "PAUSING", "PAUSED", "RESET_REQUIRED", "FAILED", "CLOSED")),
                required("liveTarget", text(16, "DEEP_SKY", "PLANETARY")),
                required("showLiveStack", IrisTypeSpec.Flag),
                required("liveReceived", quantity("count", setOf("count"), "count")),
                required("liveAccepted", quantity("count", setOf("count"), "count")),
                required("liveRejected", quantity("count", setOf("count"), "count")),
                required("liveDropped", quantity("count", setOf("count"), "count")),
                optional("liveExposureSeconds", quantity("time", setOf("s"), "s")),
                optional("liveStars", quantity("count", setOf("count"), "count")),
                optional("liveRmsPixels", quantity("count", setOf("pixel"), "pixel")),
                required("offlinePhase", text(32,
                    "EMPTY", "READING", "READY", "REFERENCE_SELECTION", "ANALYZING", "ANALYZED",
                    "REGISTERING", "STACKING", "PROCESSING", "EXPORTING", "COMPLETE", "CANCELLED", "FAILED")),
                required("offlineTarget", text(16, "DEEP_SKY", "PLANETARY")),
                required("sourceLoaded", IrisTypeSpec.Flag),
                required("offlineCompleted", quantity("count", setOf("count"), "count")),
                required("offlineTotal", quantity("count", setOf("count"), "count")),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.MOUNT_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.mount-state.label",
            descriptionKey = "iris.resource.mount-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.mount.state",
            type = record(
                required("connectionStatus", text(16, "connected", "connecting", "disconnected", "error")),
                optional("accessMode", text(16, "READ_WRITE", "READ_ONLY")),
                optional("supportsGoto", IrisTypeSpec.Flag),
                optional("supportsSync", IrisTypeSpec.Flag),
                optional("supportsTracking", IrisTypeSpec.Flag),
                optional("supportsManualMove", IrisTypeSpec.Flag),
                optional("trackingEnabled", IrisTypeSpec.Flag),
                optional("trackingRate", text(16, "OFF", "SIDEREAL", "SOLAR", "LUNAR")),
                required("motionType", text(24, "IDLE", "GOTO", "HOME", "RA_MOVE", "SOLAR_SWEEP", "MANUAL", "PLANET_TRACKING")),
                required("motionStopping", IrisTypeSpec.Flag),
                required("motionSlewing", IrisTypeSpec.Flag),
                required("precisionGotoPhase", text(16, "IDLE", "SLEWING", "SETTLING", "CAPTURING", "SOLVING", "SYNCING", "CORRECTING", "SUCCEEDED", "CANCELLED", "FAILED")),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.SOLAR_SCAN_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.solar-scan-state.label",
            descriptionKey = "iris.resource.solar-scan-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.solar.scan.state",
            type = record(
                required("phase", text(24, *solarPhases)),
                required("busy", IrisTypeSpec.Flag),
                required("hardwareActive", IrisTypeSpec.Flag),
                required("mountTesting", IrisTypeSpec.Flag),
                required("manualTrialPreparing", IrisTypeSpec.Flag),
                required("manualTrialRecording", IrisTypeSpec.Flag),
                required("trialMoving", IrisTypeSpec.Flag),
                required("completedLegs", count()),
                required("totalLegs", count()),
                required("currentLeg", count()),
                required("slitMode", text(16, "OFF", "MONITOR", "AUTO")),
                required("sourceSelected", IrisTypeSpec.Flag),
                required("analysisAvailable", IrisTypeSpec.Flag),
                required("historyAvailable", IrisTypeSpec.Flag),
                required("lastReconstructionAvailable", IrisTypeSpec.Flag),
                optional("progressPercent", percent()),
            ),
            validityMillis = 1_000L,
        ),
        IrisResourceDescriptor(
            id = IrisObservatoryResourceIds.PLATE_SOLVE_STATE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.resource.plate-solve-state.label",
            descriptionKey = "iris.resource.plate-solve-state.description",
            surfaces = sharedSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            sourceKey = "iris.plateSolve.state",
            type = record(
                required("available", IrisTypeSpec.Flag),
                required("success", IrisTypeSpec.Flag),
                optional("raDeg", quantity("angle", setOf("deg"), "deg")),
                optional("decDeg", quantity("angle", setOf("deg"), "deg")),
                optional("rotationDeg", quantity("angle", setOf("deg"), "deg")),
                optional("fovWidthDeg", quantity("angle", setOf("deg"), "deg")),
                optional("fovHeightDeg", quantity("angle", setOf("deg"), "deg")),
                optional("pixelScaleArcsec", quantity("angle", setOf("arcsec"), "arcsec")),
                optional("matchedStars", count()),
                optional("rmsResidualDeg", quantity("angle", setOf("deg"), "deg")),
                optional("confidence", quantity("ratio", setOf("ratio"), "ratio")),
            ),
            validityMillis = 30_000L,
        ),
    )

    fun descriptor(id: IrisResourceId): IrisResourceDescriptor? = descriptors.firstOrNull { it.id == id }

    fun definitionsJson(): String = buildJsonArray {
        descriptors.forEach { add(it.toJson()) }
    }.toString()

    private fun required(name: String, type: IrisTypeSpec) =
        IrisFieldSpec(name, type, required = true, disclosure = IrisAccessLevel.CONTROL)

    private fun optional(name: String, type: IrisTypeSpec) =
        IrisFieldSpec(name, type, required = false, disclosure = IrisAccessLevel.CONTROL)

    private fun record(vararg fields: IrisFieldSpec) = IrisTypeSpec.Record(fields.toList())

    private fun quantity(dimension: String, units: Set<String>, preferred: String) =
        IrisTypeSpec.Quantity(dimension, units, preferred)

    private fun count() = quantity("count", setOf("count"), "count")

    private fun percent() = quantity("ratio", setOf("%"), "%")

    private fun temperature() = quantity("temperature", setOf("degC"), "degC")

    private fun flagSequence(maxItems: Int) = IrisTypeSpec.SequenceOf(IrisTypeSpec.Flag, maxItems)

    private fun text(maxLength: Int, vararg choices: String) =
        IrisTypeSpec.Text(maxLength, choices.toSet())
}

fun IrisResourceDescriptor.toJson(): JsonObject = buildJsonObject {
    put("id", id.value)
    put("version", version.toString())
    put("labelKey", labelKey)
    put("descriptionKey", descriptionKey)
    put("surfaces", surfaces.sortedBy { it.name }.joinToString(",") { it.name })
    put("minimumAccess", minimumAccess.name)
    put("sourceKey", sourceKey)
    validityMillis?.let { put("validityMillis", it) }
    put("type", type.toJson())
}

fun IrisTypeSpec.toJson(): JsonObject = when (this) {
    IrisTypeSpec.Any -> buildJsonObject { put("kind", "any") }
    IrisTypeSpec.AnyQuantity -> buildJsonObject { put("kind", "anyQuantity") }
    is IrisTypeSpec.Quantity -> buildJsonObject {
        put("kind", "quantity")
        put("dimension", dimension)
        put("allowedUnits", JsonArray(allowedUnits.sorted().map { kotlinx.serialization.json.JsonPrimitive(it) }))
        put("preferredUnit", preferredUnit)
    }
    is IrisTypeSpec.Instant -> buildJsonObject {
        put("kind", "instant")
        put("timeScale", timeScale)
    }
    IrisTypeSpec.Duration -> buildJsonObject { put("kind", "duration") }
    IrisTypeSpec.Flag -> buildJsonObject { put("kind", "flag") }
    is IrisTypeSpec.Text -> buildJsonObject {
        put("kind", "text")
        put("maxLength", maxLength)
        put("allowedValues", JsonArray(allowedValues.sorted().map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }
    is IrisTypeSpec.Record -> buildJsonObject {
        put("kind", "record")
        put("fields", buildJsonArray {
            fields.forEach { field ->
                add(buildJsonObject {
                    put("name", field.name)
                    put("required", field.required)
                    put("disclosure", field.disclosure.name)
                    put("type", field.type.toJson())
                })
            }
        })
    }
    is IrisTypeSpec.SequenceOf -> buildJsonObject {
        put("kind", "sequence")
        put("maxItems", maxItems)
        put("element", element.toJson())
    }
}
