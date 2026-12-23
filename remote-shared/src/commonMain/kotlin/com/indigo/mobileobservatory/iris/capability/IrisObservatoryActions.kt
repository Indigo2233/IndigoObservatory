package com.indigo.mobileobservatory.iris.capability

/** Stable action ids for the local capture slice exposed through Iris. */
object IrisObservatoryActionIds {
    val CAPTURE_SET_EXPOSURE = IrisActionId("capture.set_exposure")
    val CAPTURE_SET_GAIN = IrisActionId("capture.set_gain")
    val CAPTURE_SINGLE = IrisActionId("capture.capture_single")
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
    )

    fun descriptor(id: IrisActionId): IrisActionDescriptor? = descriptors.firstOrNull { it.id == id }

    private fun required(name: String, type: IrisTypeSpec) =
        IrisFieldSpec(name, type, required = true, disclosure = IrisAccessLevel.CONTROL)

    private fun record(vararg fields: IrisFieldSpec) = IrisTypeSpec.Record(fields.toList())

    private fun quantity(dimension: String, units: Set<String>, preferred: String) =
        IrisTypeSpec.Quantity(dimension, units, preferred)

    private fun text(maxLength: Int, vararg allowedValues: String) =
        IrisTypeSpec.Text(maxLength, allowedValues.toSet())
}
