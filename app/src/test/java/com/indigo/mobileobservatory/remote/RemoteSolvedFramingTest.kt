package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.astrometry.PlateSolveResult
import com.indigo.mobileobservatory.astrometry.RemotePlateSolveOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteSolvedFramingTest {
    @Test fun onlySuccessfulCompleteSolutionsDescribeAnExposure() {
        val plate = PlateSolveResult(success = true, message = "", raDeg = 45.0, decDeg = -12.5,
            fovWidthDeg = 3.0, fovHeightDeg = 2.0, rotationDeg = -33.0)
        val frame = requireNotNull(RemotePlateSolveOutcome(plate).solvedFramingJson())
        assertEquals("J2000", frame.getString("frame"))
        assertEquals(3.0, frame.getDouble("raHours"), 0.0)
        assertEquals(-12.5, frame.getDouble("decDegrees"), 0.0)
        assertEquals(-33.0, frame.getDouble("positionAngleDeg"), 0.0)
        assertNull(RemotePlateSolveOutcome(plate.copy(success = false)).solvedFramingJson())
        assertNull(RemotePlateSolveOutcome(plate.copy(fovWidthDeg = null)).solvedFramingJson())
    }
}
