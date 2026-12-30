package com.indigo.mobileobservatory.pointing

/** Resolve exactly the same installed main axis for hand-pushing and closed-loop moves. */
internal val primaryTelescopeAxis = OpticalIdentity("telescope", "axis", "primary")

internal fun PointingRepository.auxiliaryRelationship(cameraId: String?): OpticalCalibration? =
    relationships.value.filter { it.valid && it.source.deviceId == cameraId &&
        it.source.opticalPathId == "secondary" && it.target == primaryTelescopeAxis }
        .maxByOrNull { it.version }

/** Centering the finder is an explicit, separate goal. Never label its axis as primary. */
internal fun AuxiliaryStableReference.finderAxis(): PointingEstimate = with(observation) {
    check(kind == OpticalObservationKind.AUXILIARY_PLATE && identity.opticalPathId == "secondary")
    PointingEstimate(direction, "secondary", stamp.utcMidpointMs, stamp.utcMidpointMs, uncertaintyDeg,
        null, null, kind, setOf(id), false)
}

internal fun PointingRepository.projectAuxiliary(
    reference: AuxiliaryStableReference,
    expected: OpticalCalibration?
): PointingEstimate? {
    val observation = reference.observation
    if (expected == null || observation.kind != OpticalObservationKind.AUXILIARY_PLATE ||
        observation.acquisitionDeviceId != expected.source.deviceId ||
        relationshipFor(observation, primaryTelescopeAxis) != expected) return null
    return expected.estimate(observation, primaryTelescopeAxis)
}
