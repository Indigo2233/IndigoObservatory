package com.indigo.mobileobservatory.iris.capability

/** Stable action ids for the local capture slice exposed through Iris. */
object IrisObservatoryActionIds {
    val CAPTURE_SET_EXPOSURE = IrisActionId("capture.set_exposure")
    val CAPTURE_SET_GAIN = IrisActionId("capture.set_gain")
    val CAPTURE_SINGLE = IrisActionId("capture.capture_single")
    val SEQUENCE_APPLY_DRAFT = IrisActionId("sequence.apply_draft")
    val SEQUENCE_START = IrisActionId("sequence.start")
    val SEQUENCE_PAUSE = IrisActionId("sequence.pause")
    val SEQUENCE_RESUME = IrisActionId("sequence.resume")
    val SEQUENCE_STOP = IrisActionId("sequence.stop")
    val GUIDE_START = IrisActionId("guide.start")
    val GUIDE_STOP = IrisActionId("guide.stop")
    val STACK_START_LIVE = IrisActionId("stack.start_live")
    val STACK_PAUSE_LIVE = IrisActionId("stack.pause_live")
    val STACK_RESET_LIVE = IrisActionId("stack.reset_live")
}

/** Shared descriptors for local capture changes. Device bindings stay in the Android host. */
object IrisObservatoryActionModule {
    private val exposureInput = record(
        required("exposure_seconds", quantity("time", setOf("s"), "s")),
    )
    private val gainInput = record(
        required("gain", quantity("gain", setOf("gain"), "gain")),
    )
    private val exposureResult = record(
        required("exposureMicroseconds", quantity("time", setOf("us", "ms", "s"), "us")),
        required("cameraStatus", text(16)),
    )
    private val gainResult = record(
        required("gain", quantity("gain", setOf("gain"), "gain")),
        required("cameraStatus", text(16)),
    )
    private val singleInput = record(
        required("count", quantity("count", setOf("count"), "count")),
    )
    private val singleResult = record(
        required("format", text(8, "FITS", "JPG")),
        required("cameraStatus", text(16)),
    )
    private val sequenceDraftInput = record(
        required("target", text(128)),
        required("count", quantity("count", setOf("count"), "count")),
        required("exposure_seconds", quantity("time", setOf("s"), "s")),
        required("respect_site_horizon", IrisTypeSpec.Flag),
    )
    private val sequenceDraftResult = record(
        required("applied", IrisTypeSpec.Flag),
        required("target", text(128)),
        required("count", quantity("count", setOf("count"), "count")),
        required("exposure_seconds", quantity("time", setOf("s"), "s")),
        required("total_seconds", quantity("time", setOf("s"), "s")),
    )
    private val emptyInput = record(optional("confirm", IrisTypeSpec.Flag))
    private val sequenceStartInput = record(
        optional("confirm_restart", IrisTypeSpec.Flag),
    )
    private val sequenceRunResult = record(
        required("phase", text(24, "Idle", "Running", "Paused", "Completed", "Stopped", "Interrupted", "Failed")),
        required("framesDone", quantity("count", setOf("count"), "count")),
        optional("plannedFrames", quantity("count", setOf("count"), "count")),
        optional("stopRequested", IrisTypeSpec.Flag),
    )
    private val guideResult = record(
        required("running", IrisTypeSpec.Flag),
        required("starting", IrisTypeSpec.Flag),
        required("calibrating", IrisTypeSpec.Flag),
        required("calibrationState", text(16, "IDLE", "RUNNING", "COMPLETE", "FAILED")),
        optional("starCount", quantity("count", setOf("count"), "count")),
    )
    private val stackResult = record(
        required("phase", text(24, "EMPTY", "RUNNING", "PAUSING", "PAUSED", "RESET_REQUIRED", "FAILED", "CLOSED")),
        required("liveAccepted", quantity("count", setOf("count"), "count")),
        optional("liveStars", quantity("count", setOf("count"), "count")),
    )
    private val sharedActionSurfaces = setOf(
        IrisSurface.ANDROID_HOST,
        IrisSurface.ANDROID_REMOTE,
        IrisSurface.WEB_REMOTE,
    )

    val descriptors: List<IrisActionDescriptor> = listOf(
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.CAPTURE_SET_EXPOSURE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.capture-set-exposure.label",
            descriptionKey = "iris.action.capture-set-exposure.description",
            surfaces = setOf(IrisSurface.ANDROID_HOST),
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.CAPTURE_STATE,
            inputType = exposureInput,
            resultType = exposureResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("capture.exposure"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.CAPTURE_SET_GAIN,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.capture-set-gain.label",
            descriptionKey = "iris.action.capture-set-gain.description",
            surfaces = setOf(IrisSurface.ANDROID_HOST),
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.CAPTURE_STATE,
            inputType = gainInput,
            resultType = gainResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("capture.gain"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.CAPTURE_SINGLE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.capture-single.label",
            descriptionKey = "iris.action.capture-single.description",
            surfaces = setOf(IrisSurface.ANDROID_HOST),
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.CAPTURE_STATE,
            inputType = singleInput,
            resultType = singleResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("capture.frame"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.SEQUENCE_APPLY_DRAFT,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.sequence-apply-draft.label",
            descriptionKey = "iris.action.sequence-apply-draft.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.SEQUENCE_STATE,
            inputType = sequenceDraftInput,
            resultType = sequenceDraftResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("sequence.draft"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.SEQUENCE_START,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.sequence-start.label",
            descriptionKey = "iris.action.sequence-start.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.SEQUENCE_STATE,
            inputType = sequenceStartInput,
            resultType = sequenceRunResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("sequence.run"),
            canRunAsynchronously = true,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.SEQUENCE_PAUSE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.sequence-pause.label",
            descriptionKey = "iris.action.sequence-pause.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.SEQUENCE_STATE,
            inputType = emptyInput,
            resultType = sequenceRunResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("sequence.run"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.SEQUENCE_RESUME,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.sequence-resume.label",
            descriptionKey = "iris.action.sequence-resume.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.SEQUENCE_STATE,
            inputType = emptyInput,
            resultType = sequenceRunResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("sequence.run"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.SEQUENCE_STOP,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.sequence-stop.label",
            descriptionKey = "iris.action.sequence-stop.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.SEQUENCE_STATE,
            inputType = emptyInput,
            resultType = sequenceRunResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("sequence.run"),
            canRunAsynchronously = true,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.GUIDE_START,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.guide-start.label",
            descriptionKey = "iris.action.guide-start.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.GUIDING_STATE,
            inputType = emptyInput,
            resultType = guideResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("guide.run"),
            canRunAsynchronously = true,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.GUIDE_STOP,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.guide-stop.label",
            descriptionKey = "iris.action.guide-stop.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.GUIDING_STATE,
            inputType = emptyInput,
            resultType = guideResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("guide.run"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.STACK_START_LIVE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.stack-start-live.label",
            descriptionKey = "iris.action.stack-start-live.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.STACKING_STATE,
            inputType = emptyInput,
            resultType = stackResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DEVICE_MOTION,
            impactKeys = listOf("stack.live"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.STACK_PAUSE_LIVE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.stack-pause-live.label",
            descriptionKey = "iris.action.stack-pause-live.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.STACKING_STATE,
            inputType = emptyInput,
            resultType = stackResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.REVERSIBLE,
            impactKeys = listOf("stack.live"),
            canRunAsynchronously = false,
        ),
        IrisActionDescriptor(
            id = IrisObservatoryActionIds.STACK_RESET_LIVE,
            version = IrisCapabilityVersion(1, 0),
            labelKey = "iris.action.stack-reset-live.label",
            descriptionKey = "iris.action.stack-reset-live.description",
            surfaces = sharedActionSurfaces,
            minimumAccess = IrisAccessLevel.CONTROL,
            targetResourceId = IrisObservatoryResourceIds.STACKING_STATE,
            inputType = emptyInput,
            resultType = stackResult,
            confirmation = IrisConfirmationRequirement.USER_CONFIRMATION,
            risk = IrisActionRisk.DESTRUCTIVE,
            impactKeys = listOf("stack.live"),
            canRunAsynchronously = false,
        ),
    )

    fun descriptor(id: IrisActionId): IrisActionDescriptor? = descriptors.firstOrNull { it.id == id }

    private fun required(name: String, type: IrisTypeSpec) =
        IrisFieldSpec(name, type, required = true, disclosure = IrisAccessLevel.CONTROL)

    private fun optional(name: String, type: IrisTypeSpec) =
        IrisFieldSpec(name, type, required = false, disclosure = IrisAccessLevel.CONTROL)

    private fun record(vararg fields: IrisFieldSpec) = IrisTypeSpec.Record(fields.toList())

    private fun quantity(dimension: String, units: Set<String>, preferred: String) =
        IrisTypeSpec.Quantity(dimension, units, preferred)

    private fun text(maxLength: Int, vararg allowedValues: String) =
        IrisTypeSpec.Text(maxLength, allowedValues.toSet())
}
