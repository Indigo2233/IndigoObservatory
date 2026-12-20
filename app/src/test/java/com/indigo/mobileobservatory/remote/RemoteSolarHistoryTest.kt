package com.indigo.mobileobservatory.remote

import com.indigo.mobileobservatory.remote.shared.RemoteCommands
import com.indigo.mobileobservatory.solar.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import com.indigo.mobileobservatory.ui.viewmodel.SolarScanUiState

class RemoteSolarHistoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun historyListsOnlySummariesAndResolvesProductsInsideHostRootsOnDemand() {
        val captures = temporary.newFolder("caps")
        val recordings = temporary.newFolder("recordings")
        val storage = RemoteFileRepository(captures, recordings)
        val output = captures.resolve("SOLAR/run-one").apply { mkdirs() }
        val fits = output.resolve("disk.fits").apply { writeText("result") }
        val outside = temporary.newFile("outside.png")
        val configuration = SolarScanConfiguration(
            SolarScanEndpoint(0.0, 0.0), SolarScanEndpoint(1.0, 0.0), roi = SolarRoi(width = 160, height = 48)
        )
        val result = SolarReconstructionSummary(
            "/private/recording.ser", outside.path, null, fits.path, 160, 48, 1, 42, emptyList()
        )
        val leg = SolarScanLegRecord(
            1, SolarScanDirection.A_TO_B, null, 42, 0, result, SolarSourceDispositionState.KEPT
        )
        val run = SolarScanTaskRecord(
            "run-one", "2026-12-19T12:00:00Z", null, "Trial", configuration, null,
            SolarReconstructionSettings(), listOf(leg), SolarSourcePolicy.KEEP, emptyList(), output
        )
        val state = SolarScanUiState(
            configuration = configuration, runs = listOf(run), trashedRuns = listOf(run.copy(id = "trashed"))
        )
        val summaries = remoteSolarHistory(state, emptyList(), storage)
        assertFalse(summaries.toString().contains("fileId"))
        assertEquals(1, summaries.getJSONArray("trash").length())
        val details = remoteSolarHistory(state, listOf(run.id), storage)
        val files = details.getJSONArray("runs").getJSONObject(0)
            .getJSONArray("legs").getJSONObject(0).getJSONArray("files")
        assertEquals(1, files.length())
        assertEquals(fits.canonicalFile, storage.find(files.getJSONObject(0).getString("fileId"))?.file)
        assertFalse(details.toString().contains("recording.ser"))
        assertFalse(details.toString().contains("outside.png"))
        assertFalse(details.has("trash"))
        assertThrows(IllegalArgumentException::class.java) {
            remoteSolarHistory(state, listOf("trashed"), storage)
        }
    }

    @Test
    fun hostAcceptsSharedReconstructionWithoutClientPaths() {
        val settings = SolarReconstructionSettings(
            rotationDegrees = 270, flipVertical = true, cropFactor = 1.5, lineShiftPixels = -1.25,
            wavelengthAngstrom = 6562.81, displayTone = SolarDisplayTone.DARKER,
            products = setOf(SolarOutputProduct.NEGATIVE_PNG, SolarOutputProduct.HYDROGEN_CLAHE_PNG),
            scanCorrection = SolarScanCorrectionSettings(SolarBandingAxis.VERTICAL, 17, true, true),
            flat = SolarFlatSettings(physicalSourcePath = "/private/camera.ser")
        )
        val command = RemoteCommands.solarReconstruct("f-abcdef012345", settings, "f-abcdef012346")
        val decoded = RemoteCommandCodec.parse(command.toString()) as RemoteCommand.SolarReconstruct
        assertEquals("f-abcdef012346", decoded.flatFileId)
        assertEquals(settings.copy(flat = SolarFlatSettings()),
            SolarReconstructionSettingsCodec.decode(JSONObject(decoded.settingsJson)))
    }

    @Test
    fun historyCommandsAreExplicitAndUseOnlyTaskIds() {
        for (operation in listOf("LIST", "DETAIL", "TRASH", "RESTORE", "DELETE")) {
            val ids = if (operation == "LIST") emptyList() else listOf("solar-20260103T153000-3fb4a5d9")
            val decoded = RemoteCommandCodec.parse(RemoteCommands.solarHistory(operation, ids).toString())
            assertEquals(RemoteCommand.SolarHistory(operation, ids), decoded)
            assertEquals(decoded, RemoteCommandCodec.parse(RemoteCommandCodec.encode(decoded).toString()))
        }
        for (bad in listOf(
            RemoteCommands.solarHistory("LIST", listOf("extra")),
            RemoteCommands.solarHistory("DELETE"),
            RemoteCommands.solarHistory("RESTORE", listOf("../path")),
            RemoteCommands.solarHistory("DELETE", listOf("duplicate", "duplicate")),
            RemoteCommands.solarHistory("INVALID", listOf("unknown"))
        )) assertThrows(RemoteCommandException::class.java) { RemoteCommandCodec.parse(bad.toString()) }
    }
}
