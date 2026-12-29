package com.indigo.mobileobservatory.camera.uvc

import com.indigo.mobileobservatory.BuildConfig
import com.indigo.mobileobservatory.astrometry.FitsSolveHintReader
import com.indigo.mobileobservatory.astrometry.PlateSolveOptics
import com.indigo.mobileobservatory.camera.FrameCallback
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.captureSingleExposureFrame
import com.indigo.mobileobservatory.recording.FITSWriter
import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Synthetic USB input through the real driver, standard single-exposure capture and FITS writer. */
class UvcFinderLoopInstrumentedTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun freshNativeImageForEachPass() = exercise(100_000L)
    @Test fun nativeRequestWritesTheVerifiedSetting() = exercise(99_999L, reportedUs = 100_000L)
    @Test fun interruptedNativeCaptureCanRestart() = exercise(100_000L, interrupt = true)
    @Test fun freshSumForEachPass() = exercise(2_000_000L, frames = 20)
    @Test fun fractionalStackWritesTheRequestAndSumsWholeFrames() = exercise(1_950_000L, frames = 20)
    @Test fun interruptedSumCanRestart() = exercise(2_000_000L, frames = 20, interrupt = true)
    @Test fun mismatchedReadbackCannotReplaceVerifiedExposure() = exercise(100_000L, mismatch = true)

    private fun exercise(
        requestedUs: Long, reportedUs: Long = requestedUs, frames: Int = 1,
        interrupt: Boolean = false, mismatch: Boolean = false
    ) {
        assumeFalse(BuildConfig.EMULATOR_TEST)
        runBlocking(Dispatchers.IO) {
            withTimeout(20_000) {
                val time = AtomicLong(100L)
                val mode = "1/2/3/MONO8/640x480/2000000"
                val stall = AtomicBoolean()
                val stalled = CompletableDeferred<Unit>()
                val incorrect = AtomicBoolean()
                val stream = UvcStream { request, generation, reader ->
                    reader.mode(mode, "Finder")
                    val exposure = if (incorrect.get()) 79_900L else request.exposureUs ?: 50_000L
                    reader.configured(mode, 1,
                        longArrayOf(exposure, 100, 100_000, 100, 100, 1),
                        longArrayOf(request.gain?.toLong() ?: 16L, 0, 128, 1, 0, 1), true, true)
                    val last = if (request.exposurePlan?.isStacked == true) 22L else 2L
                    for (sequence in 1L..last) {
                        if (reader.cancelled()) break
                        // Hold after the baseline to interrupt a reader before its first output.
                        if (sequence == 2L && stall.get()) {
                            stalled.complete(Unit)
                            break
                        }
                        val pixels = ByteArray(640 * 480)
                        pixels[0] = (generation % 11 + 1).toByte()
                        // Frame 13 repeats 3 after nine other images.
                        pixels[1] = if (sequence == 13L) 3 else sequence.toByte()
                        pixels[2] = 255.toByte()
                        pixels[3] = 10
                        reader.frame(pixels, "MONO8", 640, 480, sequence,
                            time.addAndGet(200_000_000), "transfer=6 matrix=1")
                    }
                    while (!reader.cancelled()) delay(2)
                    "Stopped"
                }
                val cam = UvcCamera("Finder", "mock", stream, {}, nowNs = time::get)
                try {
                    cam.open()
                    cam.setExposureTime(requestedUs.toFloat())
                    cam.setGain(64f)
                    assertEquals(reportedUs.toFloat(), cam.currentExposureUs, 0f)
                    assertEquals(frames * 100_000L, cam.readback.value?.exposurePlan?.appliedUs)
                    assertEquals(64f, cam.currentGain, 0f)
                    assertTrue(cam.recordsLiveViewAsScience)
                    if (mismatch) {
                        val previous = cam.readback.value
                        incorrect.set(true)
                        assertTrue(runCatching { cam.setExposureTime(80_000f) }.exceptionOrNull() is IllegalStateException)
                        incorrect.set(false)
                        assertEquals(previous, cam.readback.value)
                        assertTrue(cam.isCaptureStopped)
                    }

                    val preview = CompletableDeferred<FrameData>()
                    cam.startCapture(object : FrameCallback {
                        override fun onFrame(frame: FrameData) { preview.complete(frame) }
                    })
                    val live = preview.await()
                    cam.stopCapture()
                    assertTrue(cam.isCaptureStopped)
                    assertFalse(live.previewOnly)
                    assertEquals(PixelFormat.MONO16, live.pixelFormat)
                    val generations = mutableSetOf(requireNotNull(live.captureGeneration))
                    if (interrupt) {
                        stall.set(true)
                        val exposure = launch { captureSingleExposureFrame(cam, 5_000L) }
                        stalled.await()
                        exposure.cancelAndJoin()
                        assertTrue(exposure.isCancelled)
                        assertTrue(cam.isCaptureStopped)
                        stall.set(false)
                    }

                    repeat(3) { pass ->
                        val frame = checkNotNull(captureSingleExposureFrame(cam, 5_000L)).frame
                        assertTrue(cam.isCaptureStopped)
                        assertTrue(generations.add(requireNotNull(frame.captureGeneration)))
                        assertEquals(PixelFormat.MONO16, frame.pixelFormat)
                        assertFalse(frame.previewOnly)
                        assertArrayEquals(live.data.copyOfRange(4, 8), frame.data.copyOfRange(4, 8))
                        val file = File(files.root, "pass-$pass.fits")
                        FITSWriter().write(file, frame, cam.currentExposureUs / 1_000_000f, cam.currentGain,
                            cameraName = "Finder", focalLengthMm = 50f, pixelSizeUm = 2.9f)
                        checkImage(file, reportedUs, frames, frame)
                    }
                } finally {
                    cam.close()
                }
                while (!cam.isCaptureStopped) delay(2)
            }
        }
    }

    private fun checkImage(file: File, reportedUs: Long, count: Int, frame: FrameData) {
        val hints = FitsSolveHintReader.read(file)
        assertEquals(1.595116, requireNotNull(PlateSolveOptics.astapFovDeg(hints, null, null)), 0.00001)
        val fits = FitsHeaderParser.read(file)
        assertEquals(16, fits.intValue("BITPIX"))
        assertEquals(32768, fits.intValue("BZERO"))
        assertEquals(reportedUs / 1_000_000.0, requireNotNull(fits.doubleValue("EXPOSURE")), 0.000001)
        assertEquals(64.0, requireNotNull(fits.doubleValue("GAIN")), 0.0)
        // The native second frame and the 20 unique frames (2..22 except 13) use one scale.
        val expected = intArrayOf((requireNotNull(frame.captureGeneration) % 11 + 1).toInt() * count,
            if (count == 1) 2 else 239, 255, 10 * count)
        val samples = ByteBuffer.wrap(frame.data).order(ByteOrder.LITTLE_ENDIAN)
        RandomAccessFile(file, "r").use { input ->
            input.seek(fits.dataOffset)
            for (code in expected) {
                val actual = samples.short.toInt() and 0xffff
                assertEquals(code.coerceAtMost(255) * 257.0, actual.toDouble(), 1.0)
                assertEquals(actual, input.readShort() + 32768)
            }
        }
    }
}
