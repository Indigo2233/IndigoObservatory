package com.indigo.mobileobservatory.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SolveParityContractTest {
    @Test fun previousPushNeverAppearsAsANewSolveAndNewPrimaryAppearsImmediately() {
        val push = com.indigo.mobileobservatory.ui.model.ObservatoryPlateSolveUi(
            sequence = 41, status = "READY", auxiliaryCamera = "finder",
            pushSample = com.indigo.mobileobservatory.ui.model.AuxiliaryPushSampleUi(3, 1.0, 2.0, 2.5, 0.1))
        assertFalse(push.matchesPlateSource(null, true, "finder"))
        assertFalse(push.matchesPlateSource(null, false, "finder"))
        val guide = push.copy(sequence = 42, pushSample = null)
        assertTrue(guide.matchesPlateSource(41, true, "finder"))
        assertFalse(guide.matchesPlateSource(41, false, "finder"))
        assertFalse(guide.matchesPlateSource(41, true, "other"))
        val primary = guide.copy(sequence = 43, auxiliaryCamera = null)
        assertTrue(primary.matchesPlateSource(42, false, "finder"))
        assertFalse(primary.matchesPlateSource(43, false, null))
        assertFalse(primary.matchesPlateSource(42, true, null))
    }

    @Test fun mainCenterSettingsRejectMissingOrNonFiniteInput() {
        val settings = MainCenterSettings(5_000_000f, 30f, null, 600f, true)
        assertTrue(settings.valid)
        assertFalse(settings.copy(focal = null).valid)
        assertFalse(settings.copy(exposureUs = Float.POSITIVE_INFINITY).valid)
        assertFalse(settings.copy(gain = Float.NaN).valid)
        assertFalse(settings.copy(searchRadius = 181f).valid)
    }

    @Test
    fun plateSolveRunGateKeepsControlSourceAndParameterChecks() {
        assertFalse(plateSolveRunEnabled(canControl = false, hasSource = true))
        assertFalse(plateSolveRunEnabled(canControl = true, hasSource = false))
        assertFalse(plateSolveRunEnabled(canControl = true, hasSource = true, paramsValid = false))
        assertTrue(plateSolveRunEnabled(canControl = true, hasSource = true))
        assertTrue(plateSolveRunEnabled(canControl = true, hasSource = true, paramsValid = true))
    }

    @Test
    fun initialPlateSolveSourceModePrefersRequestedSourceAndFallsBackCleanly() {
        assertEquals(
            PlateSolveSourceMode.CURRENT_FRAME,
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = true,
                hasInitialFile = true,
                canCaptureCurrentFrame = false
            )
        )
        assertEquals(
            PlateSolveSourceMode.LIBRARY_IMAGE,
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = false,
                hasInitialFile = true,
                canCaptureCurrentFrame = true
            )
        )
        assertEquals(
            PlateSolveSourceMode.CURRENT_FRAME,
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = false,
                hasInitialFile = false,
                canCaptureCurrentFrame = true
            )
        )
        assertEquals(
            PlateSolveSourceMode.LIBRARY_IMAGE,
            resolveInitialPlateSolveSourceMode(
                requestCurrentFrame = false,
                hasInitialFile = false,
                canCaptureCurrentFrame = false
            )
        )
    }

    @Test
    fun searchRadiusParserValidatesAllowedRange() {
        assertEquals(30.0, parsePlateSolveSearchRadiusDeg(" 30.0 "))
        assertEquals(1.0, parsePlateSolveSearchRadiusDeg("1"))
        assertEquals(180.0, parsePlateSolveSearchRadiusDeg("180"))
        assertEquals(null, parsePlateSolveSearchRadiusDeg("0.5"))
        assertEquals(null, parsePlateSolveSearchRadiusDeg("181"))
        assertEquals(null, parsePlateSolveSearchRadiusDeg("abc"))
    }

    @Test
    fun remoteCurrentFrameGeometryDividesSensorByAppBinningWithoutDoubleScaling() {
        val softwareBin = resolveRemoteCurrentFrameGeometry(
            sensorWidth = 3840,
            sensorHeight = 2160,
            appBinning = 2,
            fallbackWidth = 0,
            fallbackHeight = 0,
            fallbackBinning = 1
        )
        assertEquals(PlateSolveFrameGeometry(1920, 1080, 2), softwareBin)
        assertEquals(2160, softwareBin.heightPx * softwareBin.binning)

        val fallback = resolveRemoteCurrentFrameGeometry(
            sensorWidth = 0,
            sensorHeight = 0,
            appBinning = 2,
            fallbackWidth = 1200,
            fallbackHeight = 800,
            fallbackBinning = 2
        )
        assertEquals(PlateSolveFrameGeometry(1200, 800, 2), fallback)
    }

    @Test
    fun sharedResultBuilderUnifiesMetricsFieldsLogAndFramingAction() {
        val success = buildPlateSolveResultUi(
            success = true,
            status = "READY",
            message = "Solved",
            elapsedMs = 1850L,
            matchedStars = 42,
            confidence = 0.94,
            raDeg = 120.0,
            decDeg = 20.0,
            fovWidthDeg = 1.25,
            fovHeightDeg = 0.75,
            rotationDeg = 17.5,
            arcsecPerPixel = 2.4,
            rmsResidualDeg = 0.0005,
            measuredFocalLengthMm = 400.2,
            wcsHeaderPath = "/tmp/out.wcs",
            log = "ASTAP OK",
            framingAvailable = true
        )
        assertTrue(success.success)
        assertTrue(success.showMetrics)
        assertEquals(42, success.matchedStars)
        assertEquals("94%", success.confidenceText)
        assertEquals("ASTAP OK", success.log)
        assertTrue(success.framingAvailable)
        assertEquals(
            listOf(
                SolveResultField.RA,
                SolveResultField.DEC,
                SolveResultField.FIELD,
                SolveResultField.SCALE,
                SolveResultField.SOLVED_FOCAL,
                SolveResultField.ROTATION,
                SolveResultField.RESIDUAL,
                SolveResultField.WCS
            ),
            success.lines.map { it.field }
        )

        val failed = buildPlateSolveResultUi(
            success = false,
            status = "FAILED",
            message = "No solution",
            log = "Not enough stars",
            framingAvailable = true
        )
        assertFalse(failed.success)
        assertFalse(failed.framingAvailable)
        assertTrue(failed.lines.isEmpty())
        assertEquals("Not enough stars", failed.log)
    }

    @Test
    fun polarPrimaryActionFollowsNativeWorkflowStates() {
        assertEquals(
            PolarActionLabel.RUNNING,
            polarWorkflowActionLabel(true, true, false, false, false, true)
        )
        assertEquals(
            PolarActionLabel.REFRESH_ONCE,
            polarWorkflowActionLabel(false, true, false, true, true, true)
        )
        assertEquals(
            PolarActionLabel.START_ADJUSTMENT,
            polarWorkflowActionLabel(false, true, true, true, true, true)
        )
        assertEquals(
            PolarActionLabel.RESTART,
            polarWorkflowActionLabel(false, false, true, true, true, true)
        )
        assertEquals(
            PolarActionLabel.RESTART,
            polarWorkflowActionLabel(false, false, true, false, false, true)
        )
        assertEquals(
            PolarActionLabel.CONTINUE,
            polarWorkflowActionLabel(false, false, true, false, true, true)
        )
        assertEquals(
            PolarActionLabel.RUN_TPPA,
            polarWorkflowActionLabel(false, false, true, false, true, false)
        )
    }

    @Test
    fun blindRetryStaysHiddenForOpticsAndDatabaseFailures() {
        assertTrue(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.STARS
            )
        )
        assertTrue(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.TIMEOUT
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.OPTICS
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.DATABASE
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.CANCELLED,
                PolarSamplePhaseUi.SOLVING,
                PolarSampleAdviceUi.SOLVE
            )
        )
        assertFalse(
            polarSampleBlindRetryAvailable(
                PolarSamplePhaseUi.FAILED,
                PolarSamplePhaseUi.CAPTURING,
                PolarSampleAdviceUi.CAPTURE
            )
        )
    }
}
