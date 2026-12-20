package com.indigo.mobileobservatory.astro

import com.indigo.mobileobservatory.domain.callObservatoryDomain
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StarMapRustOpticsTest {
    @Test
    fun starMapTrainComputesFieldGeometryThroughHostRust() {
        val eyepiece = OpticsTrainConfig(
            id = OpticsTrainId.PRIMARY,
            mode = FovInstrumentMode.EYEPIECE,
            telescopeId = "scope_80_500",
            eyepieceId = "ep_25_50"
        ).compute(sensors = emptyList())
        assertEquals(FovInstrumentMode.EYEPIECE, eyepiece?.mode)
        assertEquals(2.5, eyepiece?.circleDeg ?: 0.0, 1e-9)
        assertEquals(20.0, eyepiece?.magnification ?: 0.0, 1e-9)

        val sensor = OpticsTrainConfig(
            id = OpticsTrainId.PRIMARY,
            mode = FovInstrumentMode.SENSOR,
            telescopeId = "scope_80_500",
            sensorId = "ccd_imx585"
        ).compute(sensors = OpticsEquipment.defaultSensors)
        assertEquals(FovInstrumentMode.SENSOR, sensor?.mode)
        val scale = 206.265 * 2.9 / 500.0
        assertEquals(scale * 3840.0 / 3600.0, sensor?.rectWidthDeg ?: 0.0, 1e-9)
        assertEquals(scale * 2160.0 / 3600.0, sensor?.rectHeightDeg ?: 0.0, 1e-9)
    }

    @Test
    fun rustDomainRejectsInvalidFieldGeometry() {
        val invalid = JSONObject()
            .put("mode", "SENSOR")
            .put("focalLengthMm", 500.0)
            .put("sensor", JSONObject()
                .put("pixelSizeUm", 0.0)
                .put("widthPx", 1920)
                .put("heightPx", 1080))
        assertThrows(IllegalArgumentException::class.java) {
            callObservatoryDomain("optics.computeFov", invalid)
        }
    }
}
