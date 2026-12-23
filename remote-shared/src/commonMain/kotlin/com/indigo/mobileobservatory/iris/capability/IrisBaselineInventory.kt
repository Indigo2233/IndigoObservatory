package com.indigo.mobileobservatory.iris.capability

/**
 * Product surfaces that the capability registry must eventually cover. This
 * manifest records the audit baseline; it does not register handlers or make
 * a capability available to the assistant.
 */
object IrisBaselineInventory {
    private val shared = setOf(IrisSurface.ANDROID_HOST, IrisSurface.ANDROID_REMOTE, IrisSurface.WEB_REMOTE)
    private val host = setOf(IrisSurface.ANDROID_HOST)

    val coverage: List<IrisCoverageExpectation> = listOf(
        entry("star-map", shared),
        entry("target-library", shared),
        entry("push-to", shared),
        entry("equipment", shared),
        entry("capture", shared),
        entry("plate-solve", shared),
        entry("pointing-calibration", shared),
        entry("polar-alignment", shared),
        entry("guide", shared),
        entry("sequence", shared),
        entry("live-stack", shared),
        entry("post-stack", shared),
        entry("solar-scan", shared),
        entry("horizon-profile", shared),
        entry("media", shared),
        entry("settings-general", host),
        entry("settings-remote", host),
        entry("live-broadcast", host),
        entry("settings-sequence", host),
        entry("settings-diagnostics", host),
    )

    private fun entry(name: String, surfaces: Set<IrisSurface>) =
        IrisCoverageExpectation(IrisFeatureId("iris.feature.$name"), surfaces, "iris.inventory.$name")
}
