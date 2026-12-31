package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.quality.geometryStamp
import com.indigo.mobileobservatory.quality.hasSubframeOrigin
import com.indigo.mobileobservatory.stacking.PixelTraits
import com.indigo.mobileobservatory.stacking.SampleAlignment
import com.indigo.mobileobservatory.util.FitsHeaderParser
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewInspectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Source : Camera {
        override val isOpen = MutableStateFlow(true)
        override val isCapturing = MutableStateFlow(true)
        override val cameraInfo = CameraInfo("Preview", "1", 8, 8, 16)
        override val exposureRange = FloatRange(1f, 1_000_000f, 250_000f)
        override val gainRange = FloatRange(0f, 100f, 12f)
        override val currentExposureUs = exposureRange.current
        override val currentGain = gainRange.current
        override var currentPixelFormat = PixelFormat.MONO8
        override val supportedPixelFormats = listOf(currentPixelFormat)
        override var currentRoi = Roi(0, 0, 8, 8)
        override val cropInfo = CropInfo(0, 0, 8, 8)
        override val hwExposureMaxUs = exposureRange.max
        override var longExposureEnabled = false
        override var scienceCaptureGeneration: Long? = 9L
        override var recordsLiveViewAsScience = true
        override fun startCapture(callback: FrameCallback) = error("No additional exposure")
        override fun stopCapture() = error("No interruption")
        override fun recycleBuffer(buf: ByteArray) = error("Pool belongs to the pipeline")
        override fun close() = error("No disconnection")
        override fun setExposureTime(us: Float) = error("Read only")
        override fun setGain(value: Float) = error("Read only")
        override fun setPixelFormat(format: PixelFormat) = error("Read only")
        override fun setRoi(roi: Roi) = error("Read only")
        override fun resetRoi() = error("Read only")
    }

    private inner class Stream(
        jpeg: (File, FrameData, PixelTraits?) -> Unit = { _, _, _ -> error("Expected linear FITS") }
    ) : Closeable {
        val camera = Source()
        val paused = AtomicBoolean()
        val allowed = AtomicBoolean(true)
        val directory = File(temporary.root, "preview-inspection")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val holdRenderer = CountDownLatch(1)
        val pipeline = PreviewPipeline(scope, renderFrame = { error("No rendering required") },
            targetFps = 30, inspectionJpeg = jpeg)
        val traits = PixelTraits(alignment = SampleAlignment.RIGHT, validBits = 8)
        val returned = mutableListOf<ByteArray>()
        val run = start()
        fun start() = pipeline.start(
            paused = paused::get,
            beforeRender = { holdRenderer.await(10, TimeUnit.SECONDS) },
            recycleBuffer = { it.fill(0); returned.add(it) }
        )
        suspend fun acquire(timeout: Long = 5_000) =
            pipeline.acquireInspectionFrame(temporary.root, camera, timeout, allowed::get)
        fun frame(id: Long) = FrameData(ByteArray(64) { id.toByte() }, 8, 8,
            PixelFormat.MONO8, id, id, captureGeneration = 9)
        override fun close() {
            pipeline.close()
            scope.cancel()
            holdRenderer.countDown()
        }
    }

    @Test fun fullSizeSourceSurvivesImmediatePoolReuseAndPreservesSensorCodesAndRoiPhase() = runBlocking {
        Stream().use { stream ->
            with(stream) {
                camera.currentRoi = Roi(1, 1, 4, 4)
                assertFalse(pipeline.needsNativeSource)
                val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                assertTrue(pipeline.needsNativeSource)
                val data = ByteArray(32)
                for (index in 0..15) {
                    val value = (128 + index) shl 4
                    data[2 * index] = value.toByte()
                    data[2 * index + 1] = (value ushr 8).toByte()
                }
                val raw = FrameData(data, 4, 4, PixelFormat.BAYER_RG12, 17, 123, captureGeneration = 9)
                val layout = PixelTraits(alignment = SampleAlignment.LEFT, validBits = 12, roiX = 1, roiY = 1,
                    bayerPatternAtOutput = false)
                val display = frame(17).copy(data = ByteArray(4), width = 2, height = 2)
                pipeline.submit(display, layout.copy(bayerPatternAtOutput = true), run,
                    sourceWidth = 4, sourceHeight = 4, nativeSource = CameraCfaLayout.displayFrame(raw, layout))
                assertFalse(pipeline.needsNativeSource)
                pipeline.submit(frame(18), traits, run)
                assertEquals(2, returned.size)
                assertSame(display.data, returned[0])
                assertSame(raw.data, returned[1])
                assertTrue(data.all { it == 0.toByte() })

                val pinned = requireNotNull(pending.await())
                pinned.use {
                    assertEquals(run, it.previewGeneration)
                    assertEquals(17L, it.frameId)
                    assertEquals(4, it.width)
                    assertEquals(4, it.height)
                    assertTrue(it.cropped)
                    assertFalse(it.previewOnly)
                    assertEquals(directory, it.file.parentFile)
                    assertEquals("fits", it.file.extension)
                    RandomAccessFile(it.file, "r").use { file ->
                        val header = FitsHeaderParser.read(file)
                        assertEquals("BGGR", header["BAYERPAT"])
                        assertEquals(1, header.intValue("INDGROIX"))
                        assertEquals(1, header.intValue("INDGROIY"))
                        assertNull(header["XBAYROFF"])
                        assertNull(header["YBAYROFF"])
                        assertEquals(12, header.intValue("VALIDBIT"))
                        assertEquals(4, header.intValue("NAXIS1"))
                        assertEquals(0.25, header.doubleValue("EXPOSURE")!!, 1e-6)
                        for (index in 0..15) assertEquals(128 + index, file.readShort().toInt() + 32768)
                    }
                }
                pinned.close()
                assertFalse(pinned.file.exists())
            }
        }
    }

    @Test fun equalSizedRoiRefreshPreservesOnlyTheSameCameraOrigin() = runBlocking {
        Stream().use { stream ->
            with(stream) {
                suspend fun stamp(x: Int, y: Int): String {
                    camera.currentRoi = Roi(x, y, 4, 4)
                    val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                    pipeline.submit(frame(5).copy(width = 4, height = 4), traits, run)
                    return requireNotNull(pending.await()).use { pinned ->
                        val header = FitsHeaderParser.read(pinned.file)
                        assertTrue(pinned.cropped)
                        assertTrue(header.hasSubframeOrigin())
                        assertEquals(x, header.intValue("INDGROIX"))
                        assertEquals(y, header.intValue("INDGROIY"))
                        requireNotNull(geometryStamp(null, header, null))
                    }
                }
                val corner = stamp(0, 0)
                assertEquals(corner, stamp(0, 0))
                assertNotEquals(corner, stamp(2, 0))
                assertNotEquals(corner, stamp(0, 2))
            }
        }
    }

    @Test fun rejectsOldStartupTruncatedAndSoftwareReducedDeliveriesThenTakesOnlyTheNextCompleteOne() = runBlocking {
        Stream().use {
            with(it) {
                pipeline.submit(frame(1), traits, run)
                assertFalse(directory.exists())
                val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                assertNull(acquire())
                pipeline.submit(frame(2), traits, run - 1)
                pipeline.submit(frame(3).copy(captureGeneration = 8), traits, run)
                pipeline.submit(frame(4).copy(previewOnly = true), traits, run)
                pipeline.submit(frame(5).copy(data = ByteArray(63)), traits, run)
                pipeline.submit(frame(6), traits, run, sourceWidth = 16, sourceHeight = 16)
                assertTrue(pipeline.needsNativeSource)
                assertFalse(directory.exists())
                pipeline.submit(frame(7), traits, run)
                pipeline.submit(frame(8), traits, run)
                requireNotNull(pending.await()).use { first ->
                    assertEquals(7L, first.frameId)
                    assertFalse(first.cropped)
                    val refresh = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                    pipeline.submit(frame(9), traits, run)
                    requireNotNull(refresh.await()).use { second ->
                        assertEquals(9L, second.frameId)
                        assertNotEquals(first.file, second.file)
                    }
                    assertTrue(first.file.isFile)
                }
                assertTrue(directory.listFiles()!!.isEmpty())
            }
        }
    }

    @Test fun noStreamPauseTimeoutAndCancellationNeverResumeOrLeaveTheTapArmed() = runBlocking {
        Stream().use {
            with(it) {
                paused.set(true)
                assertNull(acquire())
                paused.set(false)
                camera.isCapturing.value = false
                assertNull(acquire())
                camera.isCapturing.value = true
                assertNull(acquire(20))
                assertFalse(pipeline.needsNativeSource)
                val waiting = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                waiting.cancelAndJoin()
                assertFalse(pipeline.needsNativeSource)
                pipeline.submit(frame(1), traits, run)
                pipeline.stop()
                assertNull(acquire())
                assertFalse(directory.exists())
            }
        }
    }

    @Test fun lossOfAccessOrCaptureChangesWhileNoFrameArrivesDoNotWaitForTheLongExposure() = runBlocking {
        for (change in listOf<Stream.() -> Unit>(
            { allowed.set(false) }, { camera.scienceCaptureGeneration = 10 },
            { camera.currentPixelFormat = PixelFormat.RGB24 },
            { camera.currentRoi = Roi(1, 1, 4, 4) }, { paused.set(true) },
            { camera.isOpen.value = false }, { pipeline.cancelInspection() }, { start() }
        )) {
            Stream().use { stream ->
                val waiting = async(start = CoroutineStart.UNDISPATCHED) { stream.acquire() }
                stream.change()
                assertNull(withTimeout(1_500) { waiting.await() })
                assertFalse(stream.pipeline.needsNativeSource)
                assertFalse(stream.directory.exists())
            }
        }
    }

    @Test fun onlyScratchFilesLeftByThePreviousProcessAreReclaimed() = runBlocking {
        Stream().use {
            with(it) {
                assertTrue(directory.mkdirs())
                val stale = File(directory, "frame-12345.fits").apply { writeText("stale"); setReadOnly() }
                val external = File(directory, "capture.fits").apply { writeText("keep") }
                val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                pipeline.submit(frame(9), traits, run)
                requireNotNull(pending.await()).use {
                    assertFalse(stale.exists())
                    assertEquals("keep", external.readText())
                }
            }
        }
    }

    @Test fun liveViewAndUnknownLayoutsAreFullSizeVisualOnly() = runBlocking {
        Stream { file, frame, _ -> file.writeBytes(frame.data) }.use {
            with(it) {
                for (mode in 0..3) {
                    camera.recordsLiveViewAsScience = mode != 0
                    camera.scienceCaptureGeneration = if (mode == 1) null else 9
                    val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                    val source = if (mode != 2) frame(7) else frame(7).copy(
                        pixelFormat = PixelFormat.RGB24, data = ByteArray(192) { 7 })
                    pipeline.submit(source, if (mode == 3) null else traits, run)
                    requireNotNull(pending.await()).use { pinned ->
                        assertTrue(pinned.previewOnly)
                        assertEquals("jpg", pinned.file.extension)
                        assertArrayEquals(source.data, pinned.file.readBytes())
                    }
                }
            }
        }
    }

    @Test fun cancelledOrRevokedDuringEncodingReturnsImmediatelyAndDiscardsLateFile() = runBlocking {
        for (revoke in listOf(false, true)) {
            val writing = CountDownLatch(1)
            val finish = CountDownLatch(1)
            Stream { file, source, _ ->
                writing.countDown()
                finish.await(5, TimeUnit.SECONDS)
                file.writeBytes(source.data)
            }.use {
                with(it) {
                    val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                    pipeline.submit(frame(5), traits = null, expectedGeneration = run)
                    try {
                        assertTrue(writing.await(2, TimeUnit.SECONDS))
                        if (revoke) allowed.set(false) else pipeline.cancelInspection()
                        assertNull(withTimeout(1_500) { pending.await() })
                        allowed.set(true)
                        // The decoder is deliberately still writing. Cancel must not open a
                        // second full-frame allocation, even after authority has returned.
                        assertNull(withTimeout(500) { acquire() })
                        assertFalse(pipeline.needsNativeSource)
                    } finally {
                        finish.countDown()
                    }
                    withTimeout(2_000) { while (directory.listFiles()!!.isNotEmpty()) delay(10) }
                    assertFalse(pipeline.needsNativeSource)
                }
            }
        }
    }

    @Test fun anEncoderFailureRemovesPartialOutputWithoutLosingThePreviewBuffer() = runBlocking {
        Stream { file, _, _ -> file.writeBytes(byteArrayOf(1)); error("failed to encode") }.use {
            with(it) {
                val pending = async(start = CoroutineStart.UNDISPATCHED) { acquire() }
                val input = frame(5)
                pipeline.submit(input, traits = null, expectedGeneration = run)
                assertNull(pending.await())
                assertTrue(directory.listFiles()!!.isEmpty())
                assertFalse(pipeline.needsNativeSource)
                pipeline.stop()
                assertSame(input.data, returned.single())
            }
        }
    }
}
