package com.indigo.mobileobservatory.remote.shared

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteExposureFrameTest {
    private fun frame(epoch: String = "J2000", width: Double = 3.0) = buildJsonObject {
        put("frame", epoch)
        put("raHours", 0.0)
        put("decDegrees", 0.0)
        put("widthDeg", width)
        put("heightDeg", 1.0)
        put("positionAngleDeg", -23.0)
    }

    @Test fun originIsValidButUnknownEpochAndEmptyFootprintsAreNot() {
        assertEquals(-23.0, frame().exposureFrame()?.positionAngleDeg)
        assertNull(frame("JNOW").exposureFrame())
        assertNull(frame(width = 0.0).exposureFrame())
    }
}
