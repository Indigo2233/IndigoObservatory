package com.indigo.mobileobservatory.solar

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolarReconstructionSettingsCodecTest {
    @Test
    fun reconstructionSettingsRoundTripThroughWireFormat() {
        val settings = SolarReconstructionSettings(
            lineShiftPixels = -1.25,
            flipHorizontal = true,
            flipVertical = false,
            rotationDegrees = 90,
            frameStride = 3,
            correctDisk = false,
            invertProminences = true,
            prominenceStrength = 70,
            wavelengthAngstrom = 6562.8,
            dispersionAngstromPerPixel = 0.18,
            wingOffsetPixels = 4.5,
            cropFactor = 1.25,
            claheStrength = 35,
            displayTone = SolarDisplayTone.BRIGHTER,
            scanCorrection = SolarScanCorrectionSettings(
                bandingAxis = SolarBandingAxis.HORIZONTAL,
                bandingWidthPixels = 21,
                alignScanRows = true,
                correctPeriodicOscillation = true
            ),
            flat = SolarFlatSettings(
                synthetic = false,
                syntheticStrength = 60,
                physicalSourcePath = "/host/flat.ser"
            ),
            products = setOf(
                SolarOutputProduct.DISPLAY_PNG,
                SolarOutputProduct.LINEAR_FITS,
                SolarOutputProduct.DOPPLER_PNG
            )
        )

        val encoded = SolarReconstructionSettingsCodec.encode(settings)
        val decoded = SolarReconstructionSettingsCodec.decode(JSONObject(encoded.toString()))

        assertEquals(settings, decoded)
    }

    @Test
    fun reconstructionSettingsRejectInvalidOrUnknownValues() {
        val valid = SolarReconstructionSettingsCodec.encode(SolarReconstructionSettings())

        assertTrue(runCatching {
            SolarReconstructionSettingsCodec.decode(
                JSONObject(valid.toString()).apply { put("products", org.json.JSONArray().put("UNKNOWN")) }
            )
        }.isFailure)
        assertTrue(runCatching {
            SolarReconstructionSettingsCodec.decode(
                JSONObject(valid.toString()).apply { put("rotationDegrees", 45) }
            )
        }.isFailure)
        assertTrue(runCatching {
            SolarReconstructionSettingsCodec.decode(
                JSONObject(valid.toString()).apply { put("products", org.json.JSONArray()) }
            )
        }.isFailure)
        assertTrue(runCatching {
            SolarReconstructionSettingsCodec.decode(
                JSONObject(valid.toString()).apply { put("cropFactor", 3.0) }
            )
        }.isFailure)
    }
}
