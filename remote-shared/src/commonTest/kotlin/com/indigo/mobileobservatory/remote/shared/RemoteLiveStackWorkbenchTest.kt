package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.stacking.*
import com.indigo.mobileobservatory.camera.Roi
import kotlin.test.*

class RemoteLiveStackWorkbenchTest {
    private val recipe = StackProcessingParameters(
        background = BackgroundParameters(
            mode = BackgroundMode.MANUAL,
            targetMasks = listOf(TargetMask(.3, .4, .7, .8)),
            samplePoints = List(12) { BackgroundSamplePoint(it / 12.0, .2) }
        ), autoWhiteBalance = true, redBalance = 1.26, blueBalance = .74, saturationEnabled = false
    )
    private val edit = LiveStackEdit(StackOperation.RECIPE, 7, StackTarget.DEEP_SKY, recipe = recipe)
    private fun roundTrip(value: LiveStackEdit) = parseLiveStackEdit(value.toCommandJson().toString())

    @Test fun recipePreservesMasksParametersAndGeneration() {
        assertEquals(edit, roundTrip(edit))
        ProcessingPreset.entries.forEach {
            val preset = edit.copy(recipe = StackProcessingParameters.preset(it))
            assertEquals(preset, roundTrip(preset))
        }
    }

    @Test fun rejectsMalformedOrIncompleteRecipes() {
        val bg = recipe.background
        listOf(
            bg.copy(targetMasks = listOf(TargetMask(.5, .4, .3, .9))),
            bg.copy(targetMasks = listOf(TargetMask(.1, .0, .5, 1.01))),
            bg.copy(samplePoints = bg.samplePoints.dropLast(1)),
            bg.copy(samplePoints = List(129) { BackgroundSamplePoint(.2, .3) }),
            bg.copy(samplePoints = bg.samplePoints + BackgroundSamplePoint(-.01, .4)),
            bg.copy(sampleRadius = .5)
        ).forEach { assertFails { roundTrip(edit.copy(recipe = recipe.copy(background = it))) } }
        val command = edit.toCommandJson().toString()
        listOf("generation", "whiteBalanceEnabled", "schema", "mode").forEach {
            assertFails { parseLiveStackEdit(command.replace("\"$it\"", "\"unknown\"")) }
        }
        assertFails { roundTrip(edit.copy(recipe = recipe.copy(blackPoint = .7, whitePoint = .4))) }
        assertFails { roundTrip(edit.copy(recipe = recipe.copy(saturation = Double.NaN))) }
        assertFails { roundTrip(edit.copy(generation = -1)) }
    }

    @Test fun recommendationButtonsEchoExactlyTheHostProposal() {
        val roi = LiveStackEdit(StackOperation.USE_ROI, 4, StackTarget.DEEP_SKY, recommendedRoi = Roi(28, 45, 768, 512))
        val bin = LiveStackEdit(StackOperation.USE_BIN, 4, StackTarget.DEEP_SKY, recommendedBin = 2)
        assertEquals(roi, roundTrip(roi))
        assertEquals(bin, roundTrip(bin))
        assertFails { roundTrip(roi.copy(recommendedRoi = null)) }
        assertFails { roundTrip(roi.copy(recommendedRoi = Roi(0, 0, 0, 768))) }
        assertFails { roundTrip(bin.copy(recommendedBin = 0)) }
    }

    @Test fun cropPlanningRequiresLayoutAndExactBoundsBeforeApply() {
        val panel = StackRoiPanelUi(3, 1280, 960, Roi(0, 0, 1280, 960), 1, 1, null, StackRoiApplyState())
        val plan = StackRoiPlan(null, Roi(20, 330, 400, 400), 512L, 256L, 4096L, 8192L, 128L)
        assertEquals(panel, panel.panelJson().roiPanel())
        assertEquals(plan, plan.planJson().roiPlan())
        assertFails { panel.copy(sensorWidth = 960).panelJson().roiPanel() }
        assertFails { plan.copy(maximumWorkingBytes = null).planJson().roiPlan() }
        val choice = StackRoiChoice(StackRoiAspect.SQUARE, 220.0, 530.0)
        val preview = LiveStackEdit(StackOperation.ROI_PLAN, 7, StackTarget.DEEP_SKY,
            layoutRevision = 3, choice = choice)
        val apply = preview.copy(operation = StackOperation.ROI_APPLY, recommendedRoi = plan.maximum)
        val bin = preview.copy(operation = StackOperation.ROI_BIN, recommendedBin = 2, choice = null)
        listOf(preview, apply, bin).forEach {
            assertEquals(it, roundTrip(it))
            assertFails { roundTrip(it.copy(layoutRevision = null)) }
        }
        assertFails { roundTrip(apply.copy(recommendedRoi = null)) }
        assertFails { roundTrip(preview.copy(choice = choice.copy(centerX = -1.0))) }
        assertFails { roundTrip(bin.copy(recommendedBin = 999)) }
    }

    @Test fun calibrationPickerAlsoAcceptsPserWithoutChangingTheSolarChooser() {
        val ser = RemoteFileEntry("m-1", "dark.ser", "", "recordings", "SER", 101, 22)
        val pser = ser.copy(id = "m-2", name = "dark.pser", kind = "PSER")
        val entries = listOf(ser, pser, pser.copy(scope = "captures"), ser.copy(id = "t-transient"),
            ser.copy(kind = "MP4"), ser.copy(kind = "FITS"))
        assertEquals(listOf(ser), entries.filter { it.isSerRecording(includePser = false) })
        assertEquals(listOf(ser, pser), entries.filter { it.isSerRecording(includePser = true) })
    }

    @Test fun calibrationUsesOpaqueIdsAndDeletionNeedsConfirmation() {
        val create = LiveStackEdit(StackOperation.CALIBRATION_CREATE, 15, StackTarget.PLANETARY,
            calibration = CalibrationType.FLAT, id = "f-12345678", cfa = "RGGB")
        assertEquals(create, roundTrip(create))
        listOf("../private.ser", "/recordings/test.ser", "", "x".repeat(129)).forEach {
            assertFails { roundTrip(create.copy(id = it)) }
        }
        assertFails { roundTrip(create.copy(cfa = "UNKNOWN")) }
        val delete = LiveStackEdit(StackOperation.CALIBRATION_DELETE, 11, StackTarget.DEEP_SKY, id = "dark-1")
        assertFails { roundTrip(delete) }
        assertEquals(delete.copy(confirmed = true), roundTrip(delete.copy(confirmed = true)))
    }

    @Test fun onlyCurrentControllerGetsMasterSelectionAndProcessingControls() {
        val data = """{"role":"control","control":{"isController":true},"stack":{
            "target":"DEEP_SKY","generation":7,"workbench":{
                "calibration":{"initialized":true,"busy":false,"locked":true,"selectedIds":{"DARK":"d1"},
                    "masters":[{"id":"d1","name":"Dark 12s","type":"DARK","width":64,"height":48,
                        "frameCount":10,"layout":"MONO"}]},
                "busy":false,"rendering":false,"exporting":false,"exported":true,"offlineLocked":false,
                "recommendedBin":2,"recommendedRoi":{"x":28,"y":45,"width":768,"height":512},
                "isBayer":true,"algorithm":"DDFAPD","processing":${recipe.recipeJson()}}}}"""
        val state = RemoteUiState(phase = RemoteConnectionPhase.CONNECTED, snapshot = parseStateResponse(data),
            role = RemoteWorkspaceRole.CONTROL, isController = true)
        val workbench = assertNotNull(state.toObservatorySessionUi().stack.workbench)
        assertEquals("d1", workbench.calibration.selectedIds[CalibrationType.DARK])
        assertEquals("Dark 12s", workbench.calibration.masters.single().name)
        assertEquals(recipe, workbench.processing)
        assertTrue(workbench.exported)
        assertFalse(workbench.supportsPlanner)
        assertNull(workbench.planner)
        assertEquals(2, workbench.recommendedBin)
        assertEquals(Roi(28, 45, 768, 512), workbench.recommendedRoi)
        assertNull(state.copy(isController = false).toObservatorySessionUi().stack.workbench)
        assertNull(state.copy(role = RemoteWorkspaceRole.VIEW).toObservatorySessionUi().stack.workbench)
    }
}
