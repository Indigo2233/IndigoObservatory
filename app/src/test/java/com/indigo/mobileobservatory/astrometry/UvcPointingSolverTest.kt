package com.indigo.mobileobservatory.astrometry

import com.indigo.mobileobservatory.camera.CameraCfaLayout
import com.indigo.mobileobservatory.camera.CameraScienceLayouts
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.mount.MountCoordinates
import com.indigo.mobileobservatory.pointing.ReferencePixelMapper
import com.indigo.mobileobservatory.polar.PolarSamplePhase
import com.indigo.mobileobservatory.polar.PolarSampleSession
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercise the ordinary FITS sample and retry path with both kinds of UVC exposure. */
class UvcPointingSolverTest {
    @get:Rule val temp = TemporaryFolder()
    private val session = PolarSampleSession()
    private val hint = MountCoordinates(3.0, 0.0)
    private val started = Instant.parse("2026-12-24T03:04:05Z")
    private var captures = 0
    private val attempts = mutableListOf<File>()
    private var answer: suspend (File) -> PlateSolveResult = { PlateSolveResult(true, "Solved", 45.0, 0.0) }

    private val solver = object : ImagePlateSolver {
        override val ready = true
        override suspend fun solve(inputFile: File, fovDeg: Double, mountCoordinates: MountCoordinates?,
                                   searchRadiusDeg: Double?): PlateSolveResult {
            attempts += inputFile
            assertEquals(1.595116, fovDeg, 0.00001)
            assertEquals(if (mountCoordinates == null) 180.0 else 30.0, requireNotNull(searchRadiusDeg), 0.0)
            assertEquals(session.samples.value[0].file, inputFile)
            return answer(inputFile)
        }
    }

    private fun capture(seconds: Float, truncated: Boolean): File {
        val generation = (++captures).toLong()
        val data = ByteArray(640 * 480 * 2 - if (truncated) 1 else 0)
        val frame = FrameData(data, 640, 480, PixelFormat.MONO16, 19, 1000, captureGeneration = generation)
        val snapshot = CameraCfaLayout.ownedSnapshot(frame, CameraScienceLayouts.fullContainer(frame.pixelFormat))
        return File(temp.root, "exposure-$generation.fits").also {
            FITSWriter().write(it, snapshot.frame, exposureSeconds = seconds, gain = 0f,
                cameraName = "UVC", exposureStartedAt = started.plusSeconds(5L * generation))
        }
    }

    private suspend fun solve(seconds: Float = .5f, pixelSizeUm: Double? = 2.9, truncated: Boolean = false) =
        retrySolveCapture(maxAttempts = 3) {
            session.execute(0, capture = { capture(seconds, truncated) }, fieldOfView = { file ->
                PlateSolveOptics.astapFovDeg(FitsSolveHintReader.read(requireNotNull(file)), 50.0, pixelSizeUm)
            }, solve = { file, fov -> solver.solveWithFallback(file, fov, hint, 30.0, blindFallback = true) })
        }

    @Test fun blindFallbackReusesTheSumButRetryCapturesANewGeneration() = runTest {
        answer = {
            if (attempts.size < 3) PlateSolveResult(false, "No solution")
            else PlateSolveResult(true, "Solved", 45.0, 0.0)
        }
        assertTrue(solve(seconds = 2f).success)
        assertEquals(2, captures)
        assertEquals(3, attempts.size)
        assertEquals(attempts[0], attempts[1])
        assertNotEquals(attempts[0], attempts[2])
        assertEquals(listOf(5L, 5L, 10L).map { started.plusSeconds(it) },
            attempts.map { FitsSolveHintReader.read(it).exposureStartedAt })
        val sample = session.samples.value[0]
        assertEquals(PolarSamplePhase.COMPLETE, sample.phase)
        assertEquals(attempts.last(), sample.file)
        val file = requireNotNull(sample.file)
        val header = FitsHeaderParser.read(file)
        assertEquals(16, header.intValue("BITPIX"))
        assertEquals(2.0, header.doubleValue("EXPOSURE")!!, 0.0)
        assertEquals(started.plusSeconds(11), FitsHeaderReader.midExposureTime(file))
    }

    @Test fun nativeExposureUsesTheFullFrameOpticalAxisForThePointingReference() = runTest {
        val sidecar = temp.newFile("astap.wcs").apply {
            writeText("""
                PLTSOLVD=T
                CRPIX1=300.5
                CRPIX2=240.5
                CRVAL1=45
                CRVAL2=0
                CD1_1=-0.0033
                CD1_2=0
                CD2_1=0
                CD2_2=-0.0033
            """.trimIndent())
        }
        answer = { input ->
            val hints = FitsSolveHintReader.read(input)
            assertEquals(16, FitsHeaderParser.read(input).intValue("BITPIX"))
            assertEquals(started.plusMillis(5250), FitsHeaderReader.midExposureTime(input))
            PlateSolveResult(true, "Solved", 45.0, 0.0, wcsHeaderPath = sidecar.path,
                imageWcs = SolvedImageWcs.parse(FitsHeaderReader.read(sidecar), hints.width, hints.height))
        }
        val result = solve()
        val wcs = requireNotNull(result.imageWcs)
        val (x, y) = ReferencePixelMapper.sensorCenter(640, 480, Roi(0, 0, 640, 480), 1, wcs.width, wcs.height)
        val header = FitsHeaderReader.read(File(requireNotNull(result.wcsHeaderPath)))
        val axis = OpticalWcs.parse(header).pose(x, y).forward.direction()
        assertEquals(44.934, axis.raDeg, 0.00001)
        assertEquals(0.0, axis.decDeg, 0.00001)
        assertEquals(wcs.centeredFootprint().center.raDeg, axis.raDeg, 1e-9)
        assertEquals(1, captures)
    }

    @Test fun truncatedMono16ExposureNeverReachesTheSolver() = runTest {
        val error = runCatching { solve(seconds = 2f, truncated = true) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(PolarSamplePhase.CAPTURING, session.samples.value[0].failedPhase)
        assertNull(session.samples.value[0].file)
        assertEquals(1, captures)
        assertTrue(attempts.isEmpty())
        assertTrue(temp.root.listFiles()!!.isEmpty())
    }

    @Test fun missingOpticsKeepsTheCapturedImageWithoutStartingAstap() = runTest {
        assertTrue(runCatching { solve(pixelSizeUm = null) }.isFailure)
        assertTrue(attempts.isEmpty())
        val sample = session.samples.value[0]
        assertEquals(PolarSamplePhase.SOLVING, sample.failedPhase)
        assertEquals(640, FitsSolveHintReader.read(requireNotNull(sample.file)).width)
    }

    @Test fun permanentFailureKeepsTheDiagnosticAndDoesNotRetake() = runTest {
        answer = { PlateSolveResult(false, "Cannot read image", log = "solver output") }
        assertFalse(solve(seconds = 2f).success)
        assertEquals(1, captures)
        assertEquals(1, attempts.size)
        val sample = session.samples.value[0]
        assertEquals(PolarSamplePhase.FAILED, sample.phase)
        assertEquals("solver output", sample.result?.log)
        assertEquals(2.0, FitsHeaderParser.read(requireNotNull(sample.file)).doubleValue("EXPOSURE")!!, 0.0)
    }

    @Test fun stopDuringSolveDoesNotStartAFallbackOrAnotherCapture() = runTest {
        val started = CompletableDeferred<Unit>()
        answer = { started.complete(Unit); awaitCancellation() }
        val task = launch { solve(seconds = 2f) }
        started.await()
        task.cancelAndJoin()
        assertEquals(PolarSamplePhase.CANCELLED, session.samples.value[0].phase)
        assertEquals(1, captures)
        assertEquals(1, attempts.size)
    }
}
