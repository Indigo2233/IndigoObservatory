package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.solar.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class RemoteSolarReconstructionTest {
    @Test
    fun sourceAndFlatAreHostIdsAndDopplerRequiresDispersion() {
        val settings = SolarReconstructionSettings(
            flat = SolarFlatSettings(physicalSourcePath = "/private/path/not-for-host.ser"),
            frameStride = 4, displayTone = SolarDisplayTone.BRIGHTER,
            products = setOf(SolarOutputProduct.DOPPLER_PNG),
            scanCorrection = SolarScanCorrectionSettings(SolarBandingAxis.HORIZONTAL, 15, true, true)
        )
        assertFailsWith<IllegalArgumentException> { RemoteCommands.solarReconstruct("ser", settings, null) }
        val usable = settings.copy(dispersionAngstromPerPixel = -0.05)
        val command = RemoteCommands.solarReconstruct("ser", usable, "flat")
        assertEquals("solar.reconstruct", command.str("type"))
        assertEquals("ser", command.str("fileId"))
        assertEquals("flat", command.str("flatFileId"))
        val encoded = command.obj("settings")!!
        assertNull(encoded.obj("flat")!!["physicalSourcePath"])
        assertEquals("BRIGHTER", encoded.str("displayTone"))
        assertEquals(-0.05, encoded.dbl("dispersionAngstromPerPixel"))
        assertEquals(4, encoded.integer("frameStride"))
        assertEquals(15, encoded.obj("scanCorrection")?.integer("bandingWidthPixels"))
        assertEquals(listOf("DOPPLER_PNG"), encoded.arr("products").strings())
        val synthetic = usable.copy(flat = SolarFlatSettings(synthetic = true))
        assertFailsWith<IllegalArgumentException> { RemoteCommands.solarReconstruct("ser", synthetic, "flat") }
        assertFailsWith<IllegalArgumentException> { RemoteCommands.solarReconstruct("ser", usable, "ser") }
        assertNull(RemoteCommands.solarReconstruct("ser", synthetic, null)["flatFileId"])
    }

    @Test
    fun productIdsAndHistoryMetadataAreClearedOnLossOfControl() {
        val snapshot = parseStateResponse("""
            {"role":"control","control":{"isController":true,"held":true},
             "protocol":{"capabilities":["solar.scan","solar.reconstruct","solar.history"]},
             "host":{"solarScan":{"lastManualTrialFileId":"host-ser","historyRevision":41,
              "historyMessage":"updated","lastReconstruction":{"files":[
               {"name":"private.png","fileId":"result","product":"DISPLAY_PNG","size":123},
               {"name":"broken.png"}]}}}}
        """.trimIndent())
        val state = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED,
            role = RemoteWorkspaceRole.CONTROL, isController = true, snapshot = snapshot)
        val solar = state.toObservatorySessionUi().solarScan
        assertTrue(solar.supportsReconstruct && solar.supportsHistory)
        assertEquals(41L, solar.historyRevision)
        assertEquals("host-ser", solar.lastManualTrialFileId)
        assertEquals("result", solar.lastProducts!!.single().fileId)
        for (inactive in listOf(state.copy(isController = false), state.copy(role = RemoteWorkspaceRole.VIEW),
            state.copy(snapshot = snapshot.copy(control = snapshot.control.copy(isController = false))))) {
            val hidden = inactive.toObservatorySessionUi().solarScan
            assertFalse(hidden.supportsReconstruct || hidden.supportsHistory)
            assertNull(hidden.historyMessage)
            assertNull(hidden.lastManualTrialFileId)
            assertNull(hidden.lastProducts)
        }
    }

    @Test
    fun selectedHistoryPreservesBatchLegAndSlitDiagnostics() {
        val detail = Json.parseToJsonElement("""
            {"runs":[{"id":"run","batchId":"batch","date":"now","title":"Sun","legs":[
              {"number":3,"recordingFrames":27,"slitTracking":{"requested":"MONITOR"},
               "slitHistory":[{"leg":3,"direction":"A_TO_B","status":"UNSTABLE"}],
               "files":[{"name":"out.fits","product":"LINEAR_FITS","fileId":"xyz"}]}
            ]}]}
        """).jsonObject.solarRuns("runs").single()
        assertEquals("batch", detail.batchId)
        val leg = detail.legs.single()
        assertEquals(3, leg.number)
        assertEquals(27, leg.recordingFrames)
        assertEquals(SolarSlitMode.MONITOR, leg.slitTracking.requested)
        assertEquals(SolarSlitStatus.UNSTABLE, leg.slitReports.single().status)
        assertEquals("xyz", leg.files.single().fileId)
    }
}
