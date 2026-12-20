package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SensorAngleCalibrationTest {
    @Test
    fun rustDomainMapsSkyAndMechanicalAnglesInBothDirections() {
        val direct = callObservatoryDomain(
            "optics.computeSensorAngle",
            JSONObject()
                .put("action", "calibrate")
                .put("solvedSkyPositionAngleDeg", 87.0)
                .put("mechanicalAngleDeg", 12.0)
                .put("reversed", false)
        ) as JSONObject
        assertEquals(75.0, direct.getDouble("calibratedOffsetDeg"), 1e-9)

        val directMap = callObservatoryDomain(
            "optics.computeSensorAngle",
            JSONObject()
                .put("action", "evaluate")
                .put("skyPositionAngleDeg", 87.0)
                .put("offsetDeg", 75.0)
                .put("reversed", false)
                .put("mechanicalAngleDeg", 12.0)
        ) as JSONObject
        assertEquals(12.0, directMap.getDouble("targetMechanicalAngleDeg"), 1e-9)
        assertEquals(87.0, directMap.getDouble("skyPositionAngleDeg"), 1e-9)

        val reversed = callObservatoryDomain(
            "optics.computeSensorAngle",
            JSONObject()
                .put("action", "calibrate")
                .put("solvedSkyPositionAngleDeg", 7.0)
                .put("mechanicalAngleDeg", 12.0)
                .put("reversed", true)
        ) as JSONObject
        assertEquals(19.0, reversed.getDouble("calibratedOffsetDeg"), 1e-9)

        val reversedMap = callObservatoryDomain(
            "optics.computeSensorAngle",
            JSONObject()
                .put("action", "evaluate")
                .put("skyPositionAngleDeg", 7.0)
                .put("offsetDeg", 19.0)
                .put("reversed", true)
                .put("mechanicalAngleDeg", 12.0)
        ) as JSONObject
        assertEquals(12.0, reversedMap.getDouble("targetMechanicalAngleDeg"), 1e-9)
        assertEquals(7.0, reversedMap.getDouble("skyPositionAngleDeg"), 1e-9)
    }

    @Test
    fun angularErrorUsesShortestDistanceAcrossZero() {
        val result = callObservatoryDomain(
            "optics.computeSensorAngle",
            JSONObject()
                .put("action", "angularError")
                .put("firstDeg", 359.0)
                .put("secondDeg", 1.0)
        ) as JSONObject
        assertEquals(2.0, result.getDouble("angularErrorDeg"), 1e-9)
    }

    @Test
    fun rustDomainRejectsInvalidSensorAngleRequests() {
        assertThrows(IllegalArgumentException::class.java) {
            callObservatoryDomain(
                "optics.computeSensorAngle",
                JSONObject()
                    .put("action", "evaluate")
                    .put("skyPositionAngleDeg", 90.0)
                    .put("offsetDeg", 0.0)
                    .put("reversed", "false")
            )
        }
    }
}
