package com.indigo.mobileobservatory.pointing

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import com.indigo.mobileobservatory.mount.MountCoordinates
import org.json.JSONObject

enum class AuxiliaryCenteringDecision { SUCCESS, CORRECT, INSUFFICIENT, UNSAFE, DIVERGED }

data class AuxiliaryCenteringAssessment(
    val decision: AuxiliaryCenteringDecision,
    val residualArcmin: Double,
    val uncertaintyArcmin: Double,
    /** Residual plus the full uncertainty budget for this measurement. */
    val upperBoundArcmin: Double,
    /** Absolute GOTO destination from the mount readback. Never a SYNC coordinate. */
    val command: MountCoordinates?
)

object AuxiliaryCentering {
    /**
     * All directions are JNOW. [projectedAxis] and [target] share the exposure midpoint.
     * For a moving target only the next offset uses the current [slewTarget].
     * Supply exactly one goal, either a tolerance or the full eyepiece field diameter.
     * [estimateErrorDeg] already includes calibration, remount and this frame's plate solution.
     */
    fun assess(
        target: MountCoordinates,
        projectedAxis: MountCoordinates,
        mount: MountCoordinates,
        estimateErrorDeg: Double,
        stabilityErrorDeg: Double,
        ephemerisErrorDeg: Double,
        clockUncertaintyMs: Long,
        untrackedAgeMs: Long,
        toleranceArcmin: Double? = null,
        eyepieceFovDeg: Double? = null,
        previousResidualArcmin: Double? = null,
        slewTarget: MountCoordinates = target,
        previousUncertaintyArcmin: Double? = null
    ): AuxiliaryCenteringAssessment {
        val result = callObservatoryDomain(
            "pointing.assessAuxiliaryCentering",
            JSONObject()
                .put("target", target.asJson())
                .put("projectedAxis", projectedAxis.asJson())
                .put("mount", mount.asJson())
                .put("slewTarget", slewTarget.asJson())
                .put("estimateErrorDeg", estimateErrorDeg)
                .put("stabilityErrorDeg", stabilityErrorDeg)
                .put("ephemerisErrorDeg", ephemerisErrorDeg)
                .put("clockUncertaintyMs", clockUncertaintyMs)
                .put("untrackedAgeMs", untrackedAgeMs)
                .put("toleranceArcmin", toleranceArcmin)
                .put("eyepieceFovDeg", eyepieceFovDeg)
                .put("previousResidualArcmin", previousResidualArcmin)
                .put("previousUncertaintyArcmin", previousUncertaintyArcmin)
        ) as JSONObject
        val decision = AuxiliaryCenteringDecision.valueOf(result.getString("decision"))
        val command = result.optJSONObject("command")?.let {
            MountCoordinates(it.getDouble("raHours"), it.getDouble("decDeg"))
        }
        check((decision == AuxiliaryCenteringDecision.CORRECT) == (command != null))
        return AuxiliaryCenteringAssessment(
            decision = decision,
            residualArcmin = result.getDouble("residualArcmin"),
            uncertaintyArcmin = result.getDouble("uncertaintyArcmin"),
            upperBoundArcmin = result.getDouble("upperBoundArcmin"),
            command = command
        )
    }

    private fun MountCoordinates.asJson() =
        JSONObject().put("raHours", raHours).put("decDeg", decDeg)
}
