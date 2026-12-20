package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.guide.GuideCalibrationAdvisory
import kotlin.test.*

class RemoteGuideDetailsTest {
    private val filter = """{"hysteresis":0.12,"slopeWeight":3.1,"fastSwitch":true,"predictionGain":0.4,
        "periodSeconds":480.0,"estimatePeriod":false,"exposureFactor":1.75}"""
    private val payload = """{"role":"control","control":{"isController":true,"epoch":8},
        "guide":{"filterParameters":$filter,"decFilterParameters":${filter.replace("0.12","0.21")},
          "nativeReadoutModes":[{"id":"n1","displayName":"Low noise"}],"nativeReadoutModeId":"n1",
          "focalLengthMm":220.5,"effectivePixelUm":3.5,"arcsecPerPixel":3.27,"recommendedPulseMs":600,
          "rateSidereal":0.75,"backlashEnabled":true,
          "calibration":{"pulseMs":600,"eastSteps":6,"northSteps":7,"eastRatePxPerSec":1.1,
              "northRatePxPerSec":1.2,"raBacklashMs":31,"decBacklashMs":32,"fitResidualPx":0.12,
              "raReturnResidualPx":0.23,"decReturnResidualPx":0.34,"advisories":["NEW","FIT_RESIDUAL"]},
          "profile":{"width":2,"height":1,"pixels":[2,40],"peak":40,"background":2,"flux":38,
              "saturationLevel":255,"saturated":false,"x":[-1,0],"y":[0],"row":[2,40],"column":[40],"hfrPx":1.1},
          "measuredStar":{"x":5,"y":7,"snr":9},"rmsByWindow":{"50":[1,2,3],"100":[4,5,6]}}}"""
    private val state = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, snapshot = parseStateResponse(payload),
        role = RemoteWorkspaceRole.CONTROL, isController = true)

    @Test fun filtersRoundTripPerAxisAndKeepUnchangedCoefficients() {
        val details = state.toObservatorySessionUi().guide.details
        assertEquals(0.12, details.filterParameters?.hysteresis)
        val dec = assertNotNull(details.decFilterParameters)
        assertEquals(0.21, dec.hysteresis)
        val update = RemoteCommands.setGuideFilter(true, dec.copy(slopeWeight = 4.0))
        assertEquals("guide.filter.set", update.str("type"))
        assertEquals(true, update.bool("dec"))
        assertEquals(4.0, update.dbl("slopeWeight"))
        assertEquals(dec.periodSeconds, update.dbl("periodSeconds"))
        assertEquals(false, update.bool("estimatePeriod"))
        val incomplete = parseStateResponse(payload.replace("\"exposureFactor\":1.75", "\"missing\":0"))
        assertNull(incomplete.guide.details.filterParameters)
    }

    @Test fun usesHostLabelsOpticsAndMeasuredCalibration() {
        val details = state.toObservatorySessionUi().guide.details
        assertEquals("Low noise", details.nativeModes[details.nativeId])
        assertEquals(220.5f, details.focalLengthMm)
        assertEquals(3.5f, details.pixelSizeUm)
        assertEquals(3.27f, details.scale)
        assertEquals(600, details.recommendedPulseMs)
        assertEquals(.75f, details.rateSidereal)
        assertTrue(details.backlashEnabled)
        assertEquals(listOf(GuideCalibrationAdvisory.FIT_RESIDUAL), details.calibration?.advisories)
        assertEquals("n1", RemoteCommands.setGuideNativeReadoutMode("n1").str("id"))
        assertEquals("guide.rateSidereal.set", RemoteCommands.setGuideRateSidereal(.5f).str("type"))
        assertEquals(220.5, RemoteCommands.setGuideFocalLength(220.5f).dbl("value"))
        assertEquals(true, RemoteCommands.setGuideBacklash(true).bool("enabled"))
    }

    @Test fun profileAndWindowUpdatesStayOutOfWorkspaceAndMalformedProfilesFailClosed() {
        val data = assertNotNull(state.snapshot?.guide?.visuals)
        assertEquals(9f, data.measuredStar?.snr)
        assertEquals(1.1f, data.profile?.hfrPx)
        assertEquals(6f, data.rmsByWindow[100]?.totalPx)
        assertEquals(listOf(2f, 40f), data.profile?.horizontalIntensity)
        listOf("\"width\":2" to "\"width\":999", "\"x\":[-1,0]" to "\"x\":[]",
            "\"row\":[2,40]" to "\"row\":[2]").forEach { (valid, invalid) ->
            val other = state.copy(snapshot = parseStateResponse(payload.replace(valid, invalid)))
            assertNull(other.snapshot?.guide?.visuals?.profile)
            assertEquals(state.workspaceInput(), other.workspaceInput())
        }
    }
}
