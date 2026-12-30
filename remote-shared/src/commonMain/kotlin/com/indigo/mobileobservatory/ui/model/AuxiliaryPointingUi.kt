package com.indigo.mobileobservatory.ui.model

private val movingBodies = setOf("Moon", "Mercury", "Venus", "Mars", "Jupiter", "Saturn", "Uranus", "Neptune", "Pluto")

/** Custom map centres may be named "Moon". Only an engine designation identifies a moving body. */
internal fun pointingSolarBody(designations: List<String>): String? =
    designations.firstNotNullOfOrNull { it.removePrefix("NAME ").takeIf(movingBodies::contains) }

/** Repaints may refresh a moving body's coordinates without changing the selected object. */
fun centerTargetIdentity(target: Any, name: String, frame: String, solarBody: String?): Any =
    if (solarBody != null) Triple(name, frame, solarBody) else target

/** The Host computes moving positions at exposure time. Repainted coordinates are not a new selection. */
internal fun ObservatoryTargetUi.confirmationTarget(): Any =
    centerTargetIdentity(this, name, frame, solarBody)

/** A control-seat projection. No camera identifiers, raw calibration, observation IDs or mount writes. */
data class AuxiliaryPointingUi(
    val camera: String,
    val revision: String,
    val primary: AuxiliaryOfferUi?,
    val secondary: AuxiliaryOfferUi?,
    val pushIssue: CenteringIssue? = null
)

data class AuxiliaryOfferUi(
    val eyepiece: Boolean,
    val handoff: Boolean,
    val fieldDiameterDeg: Double?,
    val residualArcmin: Double?,
    val temporaryExposureUs: Float?,
    val issue: CenteringIssue?
)

data class AuxiliaryProgressUi(
    val id: String,
    val target: ObservatoryTargetUi,
    val solarBody: String?,
    val secondaryOnly: Boolean,
    val eyepiece: Boolean,
    val handoff: Boolean,
    val toleranceArcmin: Double?,
    val errorArcmin: Double?,
    val uncertaintyArcmin: Double?
)

/** A timestamped push instruction. Elapsed network time can never turn this into an arrival verdict. */
data class AuxiliaryPushSampleUi(
    val utcMs: Long, val deltaAltDeg: Double, val deltaAzDeg: Double?,
    val separationDeg: Double, val uncertaintyDeg: Double
)

/** A read-only annotation. This is never a control reference, even on Android. */
data class PrimaryEstimateUi(
    val raDeg: Double, val decDeg: Double, val uncertaintyDeg: Double, val utcMs: Long
)
