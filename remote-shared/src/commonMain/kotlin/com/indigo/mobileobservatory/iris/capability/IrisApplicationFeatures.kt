package com.indigo.mobileobservatory.iris.capability

/** Stable identifiers used by the application shell and later domain bindings. */
object IrisApplicationFeatureIds {
    val STAR_MAP = IrisFeatureId("iris.feature.star-map")
    val TARGET_LIBRARY = IrisFeatureId("iris.feature.target-library")
    val PUSH_TO = IrisFeatureId("iris.feature.push-to")
    val EQUIPMENT = IrisFeatureId("iris.feature.equipment")
    val CAPTURE = IrisFeatureId("iris.feature.capture")
    val MEDIA = IrisFeatureId("iris.feature.media")
    val PLATE_SOLVE = IrisFeatureId("iris.feature.plate-solve")
    val POINTING_CALIBRATION = IrisFeatureId("iris.feature.pointing-calibration")
    val POLAR_ALIGNMENT = IrisFeatureId("iris.feature.polar-alignment")
    val GUIDE = IrisFeatureId("iris.feature.guide")
    val SEQUENCE = IrisFeatureId("iris.feature.sequence")
    val LIVE_STACK = IrisFeatureId("iris.feature.live-stack")
    val POST_STACK = IrisFeatureId("iris.feature.post-stack")
    val SOLAR_SCAN = IrisFeatureId("iris.feature.solar-scan")
    val HORIZON_PROFILE = IrisFeatureId("iris.feature.horizon-profile")
    val SETTINGS_GENERAL = IrisFeatureId("iris.feature.settings-general")
    val SETTINGS_REMOTE = IrisFeatureId("iris.feature.settings-remote")
    val LIVE_BROADCAST = IrisFeatureId("iris.feature.live-broadcast")
    val SETTINGS_SEQUENCE = IrisFeatureId("iris.feature.settings-sequence")
    val SETTINGS_DIAGNOSTICS = IrisFeatureId("iris.feature.settings-diagnostics")

    val all: Set<IrisFeatureId> = setOf(
        STAR_MAP, TARGET_LIBRARY, PUSH_TO, EQUIPMENT, CAPTURE, MEDIA, PLATE_SOLVE,
        POINTING_CALIBRATION, POLAR_ALIGNMENT, GUIDE, SEQUENCE, LIVE_STACK, POST_STACK, SOLAR_SCAN,
        HORIZON_PROFILE, SETTINGS_GENERAL, SETTINGS_REMOTE, LIVE_BROADCAST,
        SETTINGS_SEQUENCE, SETTINGS_DIAGNOSTICS,
    )
}

/**
 * Feature declarations owned by the application shell. Business modules add
 * resources, actions and computations with their own bindings. Entries remain
 * discoverable for explanation even when a surface cannot invoke them.
 */
object IrisApplicationFeatureModule {
    val moduleId = IrisModuleId("iris.application.shell")
    val version = IrisCapabilityVersion(1, 0)
    private val shared = setOf(IrisSurface.ANDROID_HOST, IrisSurface.ANDROID_REMOTE, IrisSurface.WEB_REMOTE)
    private val host = setOf(IrisSurface.ANDROID_HOST)

    val descriptors: List<IrisFeatureDescriptor> = listOf(
        feature(IrisApplicationFeatureIds.STAR_MAP, shared, "star-map"),
        feature(IrisApplicationFeatureIds.TARGET_LIBRARY, shared, "target-library"),
        feature(IrisApplicationFeatureIds.PUSH_TO, shared, "push-to"),
        feature(IrisApplicationFeatureIds.EQUIPMENT, shared, "equipment"),
        feature(IrisApplicationFeatureIds.CAPTURE, shared, "capture"),
        feature(IrisApplicationFeatureIds.MEDIA, shared, "media"),
        feature(IrisApplicationFeatureIds.PLATE_SOLVE, shared, "plate-solve"),
        feature(IrisApplicationFeatureIds.POINTING_CALIBRATION, shared, "pointing-calibration"),
        feature(IrisApplicationFeatureIds.POLAR_ALIGNMENT, shared, "polar-alignment"),
        feature(IrisApplicationFeatureIds.GUIDE, shared, "guide"),
        feature(IrisApplicationFeatureIds.SEQUENCE, shared, "sequence"),
        feature(IrisApplicationFeatureIds.LIVE_STACK, shared, "live-stack"),
        feature(IrisApplicationFeatureIds.POST_STACK, shared, "post-stack"),
        feature(IrisApplicationFeatureIds.SOLAR_SCAN, shared, "solar-scan"),
        feature(IrisApplicationFeatureIds.HORIZON_PROFILE, shared, "horizon-profile"),
        feature(IrisApplicationFeatureIds.SETTINGS_GENERAL, host, "settings-general"),
        feature(IrisApplicationFeatureIds.SETTINGS_REMOTE, host, "settings-remote"),
        feature(IrisApplicationFeatureIds.LIVE_BROADCAST, host, "live-broadcast"),
        feature(IrisApplicationFeatureIds.SETTINGS_SEQUENCE, host, "settings-sequence"),
        feature(IrisApplicationFeatureIds.SETTINGS_DIAGNOSTICS, host, "settings-diagnostics"),
    )

    fun featureRegistration(): IrisModuleRegistration = IrisModuleRegistration(
        moduleId = moduleId,
        features = descriptors,
    )

    private fun feature(
        id: IrisFeatureId,
        surfaces: Set<IrisSurface>,
        key: String,
    ) = IrisFeatureDescriptor(
        id = id,
        version = version,
        labelKey = "iris.feature.$key.label",
        descriptionKey = "iris.feature.$key.description",
        surfaces = surfaces,
        minimumAccess = IrisAccessLevel.PUBLIC,
    )
}
