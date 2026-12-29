package com.indigo.mobileobservatory.camera.uvc

import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.pointing.PointingReferenceCameraState
import com.indigo.mobileobservatory.pointing.PointingReferencePreflight
import com.indigo.mobileobservatory.pointing.PointingReferenceState
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** Fake transport and pixel boundary. Instrumentation exercises the actual Rust implementation. */
class UvcCameraTest {
    private val mono = "1/1/1/MONO8/2x1/333333"
    private val yuyv = "1/2/2/YUYV/2x2/2000000"
    private val mjpeg = "1/3/3/MJPEG/2x1/333333"
    private val errors = CopyOnWriteArrayList<String>()
    private val requests = CopyOnWriteArrayList<UvcRequest>()
    private val readers = AtomicInteger()
    private val ticks = AtomicLong(1)
    private val curves = CopyOnWriteArrayList<Int>()
    private val callback = CompletableDeferred<FrameData>()
    private val sink = object : FrameCallback {
        override fun onFrame(frame: FrameData) { callback.complete(frame) }
    }
    private fun UvcPreviewCallback.confirm(
        id: String = mono, exposure: Long = 20_000L, gain: Long = 10L, writable: Boolean = true,
        ae: Int = 4
    ) {
        mode(mono, "MONO8 2x1 / 33.3333 ms (VS 1)")
        mode(yuyv, "YUYV 2x2 / 200.0000 ms (VS 1)")
        mode(mjpeg, "MJPEG 2x1 / 33.3333 ms (VS 1)")
        val access = if (writable) 1L else 0L
        val gainFields = longArrayOf(gain, 0, 40, 2, -1, access)
        configured(id, ae, longArrayOf(exposure, 100, 500_000, 100, 2000, access), gainFields, writable, writable)
        gainFields.fill(-1) // Native arrays cannot change the captured snapshot.
    }

    private fun UvcPreviewCallback.send(
        data: ByteArray = byteArrayOf(8, 9), format: String = "MONO8", height: Int = 1, sequence: Long = 12L, time: Long = ticks.incrementAndGet()
    ) = frame(data, format, 2, height, sequence, time, "transfer=7 matrix=1")

    // Tag each accepted frame by its first byte, so ordering is visible in the result.
    private val converter = object : UvcBurstApi {
        override fun linear(pixels: ByteArray, width: Int, height: Int, transfer: Int): ByteArray {
            curves += transfer
            return ByteArray(pixels.size * 2) { pixels[it / 2] }
        }

        override fun add(sum: ByteArray, seen: LongArray, accepted: Int, pixels: ByteArray,
                         width: Int, height: Int, transfer: Int): Int {
            curves += transfer
            check(sum.size == pixels.size * 4)
            val id = pixels.first().toLong()
            if (id in seen) return 0
            seen[accepted + 1] = id
            if (accepted >= 0) sum[accepted] = pixels.first()
            return 1
        }

        override fun finish(sum: ByteArray, frames: Int, width: Int, height: Int) =
            sum.copyOf(width * height * 2)
    }

    private val stream = UvcStream { request, _, reader ->
        val id = request.modeId.ifEmpty { mono }
        reader.confirm(id, request.exposureUs ?: 20_000L, request.gain?.toLong() ?: 10L)
        var index = 1L
        val h = if (id == yuyv) 2 else 1
        while (!reader.cancelled()) {
            val size = if (request.rgb24 && id == yuyv) 2 * h * 3 else 2 * h
            reader.send(ByteArray(size) { (index % 100 + 1).toByte() }, id.split('/')[3], h, index++)
            delay(2)
        }
        "Stopped"
    }

    private fun camera(
        decode: ((ByteArray, Int, Int, Boolean) -> ByteArray?)? = null,
        input: UvcStream = stream
    ) = UvcCamera("Camera", "usb", UvcStream { request, generation, reader ->
        requests += request
        check(readers.incrementAndGet() == 1)
        try { input.run(request, generation, reader) } finally { readers.decrementAndGet() }
    }, { errors += it }, decodeJpeg = decode, nowNs = ticks::get, burstApi = converter,
        exposurePlanner = { us, _, max, _, _, _ ->
            when {
                us !in 100..30_000_000 -> null
                us <= max -> longArrayOf(us, 1, 0, us)
                else -> longArrayOf(max, (us + max - 1) / max, 1, ((us + max - 1) / max) * max)
            }
        })

    @Test fun probeIsReadOnlyAndPublishesStandardScienceLayout() = runBlocking {
        val camera = camera()
        val info = camera.open()
        assertEquals(UvcRequest(), requests.single())
        assertEquals(0, readers.get())
        assertEquals(16, info.maxBitDepth)
        assertEquals(listOf(mono, yuyv, mjpeg), camera.supportedNativeReadoutModes.map { it.id })
        assertEquals(PixelFormat.MONO16, camera.currentPixelFormat)
        assertEquals(16, camera.sciencePixelTraits?.validBits)
        assertEquals(SampleAlignment.RIGHT, camera.sciencePixelTraits?.alignment)
        assertTrue(camera.recordsLiveViewAsScience)
        assertTrue(camera.supportsSingleExposure)
        assertEquals(30_000_000f, camera.exposureRange.max)
        assertEquals(500_000L, camera.readback.value!!.exposure.max)
        assertNull(camera.scienceCaptureGeneration)
        camera.close()
    }

    @Test fun standardPointingAcceptsLogicalExposureUpToThirtySeconds() = runBlocking {
        val camera = camera()
        camera.open()
        camera.setExposureTime(30_000_000f)
        val state = PointingReferenceState(PointingReferenceCameraState.of(camera), true)
        assertNull(PointingReferencePreflight.issue(state, singleExposure = true))
        assertEquals(60, requests.last().exposurePlan?.frames)
        assertTrue(runCatching { camera.setExposureTime(31_000_000f) }.isFailure)
        assertEquals(30_000_000f, camera.currentExposureUs)
        camera.close()
    }

    @Test fun stackedExposureReportsRequestAndRetainsVerifiedSum() = runBlocking {
        val camera = camera()
        camera.open()
        camera.setExposureTime(750_000f)
        // This stub only supports stacks of whole 500 ms frames.
        assertEquals(750_000L, camera.readback.value?.exposurePlan?.requestedUs)
        assertEquals(1_000_000L, camera.readback.value?.exposurePlan?.appliedUs)
        assertEquals(750_000f, camera.currentExposureUs)
        assertEquals(750_000f, PointingReferenceCameraState.of(camera).exposureUs)
        assertTrue(camera.setNativeReadoutMode(yuyv))
        assertEquals(750_000f, camera.exposureRange.current)
        assertEquals(500_000L, requests.last().exposureUs)
        assertTrue(camera.readback.value!!.experimental)
        camera.setExposureTime(10_000f)
        assertEquals(10_000f, camera.currentExposureUs)
        assertEquals(10_000L, requests.last().exposureUs)
        assertFalse(camera.readback.value!!.experimental)
        camera.close()
    }

    @Test fun liveNativeFrameCarriesTheVerifiedGenerationUntilStop() = runBlocking {
        val camera = camera()
        camera.open()
        camera.startCapture(sink)
        val first = withTimeout(3000) { callback.await() }
        assertFalse(first.previewOnly)
        assertEquals(4, first.data.size)
        assertEquals(PixelFormat.MONO16, first.pixelFormat)
        assertTrue(camera.isCurrent(first.captureGeneration))
        assertEquals(first.captureGeneration, camera.scienceCaptureGeneration)
        camera.stopCapture()
        assertTrue(camera.isCaptureStopped)
        assertEquals(0, readers.get())
        assertFalse(camera.isCurrent(first.captureGeneration))
        assertNull(camera.scienceCaptureGeneration)
        assertEquals(1, requests.last().ae)
        assertEquals(10, requests.last().gain)
        assertEquals(setOf(7), curves.toSet())
        camera.close()
    }

    @Test fun standardSingleExposureSkipsTheStartupFrame() = runBlocking {
        val camera = camera()
        camera.open()
        val frame = checkNotNull(captureSingleExposureFrame(camera, 3000)).frame
        assertArrayEquals(byteArrayOf(3, 3, 3, 3), frame.data)
        assertTrue(camera.isCaptureStopped)
        assertTrue(errors.isEmpty())
        camera.close()
    }

    @Test fun stackedSinglesUseFreshGroupsAndPreserveModeGainAndLogicalTime() = runBlocking {
        val camera = camera()
        camera.open()
        camera.setExposureTime(2_000_000f)
        camera.setGain(13.8f)
        assertTrue(camera.setNativeReadoutMode(yuyv))
        val generations = mutableSetOf<Long>()
        repeat(2) {
            val shot = checkNotNull(captureSingleExposureFrame(camera, 3000)).frame
            assertArrayEquals(byteArrayOf(3, 4, 5, 6, 0, 0, 0, 0), shot.data)
            assertTrue(generations.add(checkNotNull(shot.captureGeneration)))
            assertEquals(2_000_000f, camera.currentExposureUs)
            assertEquals(14f, camera.currentGain)
            assertEquals(yuyv, camera.currentNativeReadoutModeId)
            assertEquals(500_000L, requests.last().exposureUs)
            assertEquals(UvcExposurePlan(2_000_000, 500_000, 4, true, 2_000_000), camera.readback.value?.exposurePlan)
            assertTrue(camera.isCaptureStopped)
            assertEquals(0, readers.get())
        }
        assertEquals(setOf(0x107), curves.toSet())
        camera.close()
    }

    @Test fun softwareAutoExposureCanWriteFromDeliveryCallback() = runBlocking {
        val camera = camera()
        camera.open()
        val auto = AutoExposureController().apply { mode = AutoExposureMode.CONTINUOUS }
        camera.startCapture(object : FrameCallback {
            override fun onFrame(frame: FrameData) {
                if (!callback.isCompleted) {
                    auto.processFrame(frame, camera, 5_000_000f)
                    callback.complete(frame)
                }
            }
        })
        val first = withTimeout(4000) { callback.await() }
        assertTrue(camera.currentExposureUs > 20_000f)
        assertFalse(camera.isCurrent(first.captureGeneration))
        assertTrue(camera.isCapturing.value)
        camera.stopCapture()
        assertTrue(errors.isEmpty())
        camera.close()
    }

    @Test fun mjpegUsesDecodedPixelsAndFullRange() = runBlocking {
        val camera = camera(decode = { _, _, _, color ->
            check(!color)
            byteArrayOf(20, 30)
        })
        camera.open()
        assertTrue(camera.setNativeReadoutMode(mjpeg))
        camera.startCapture(sink)
        val image = withTimeout(3000) { callback.await() }
        camera.stopCapture()
        assertArrayEquals(byteArrayOf(20, 20, 30, 30), image.data)
        assertEquals(setOf(7), curves.toSet())
        camera.close()
    }

    @Test fun colorChoiceFollowsSourceModeAndKeepsNativeControls() = runBlocking {
        val camera = camera(decode = { _, _, _, color ->
            if (color) byteArrayOf(-1, 0, 0, 0, 0, -1) else byteArrayOf(76, 29)
        })
        camera.open()
        assertEquals(listOf(PixelFormat.MONO16), camera.supportedPixelFormats)
        camera.setPixelFormat(PixelFormat.RGB24)
        assertEquals(PixelFormat.MONO16, camera.currentPixelFormat)
        assertTrue(camera.setNativeReadoutMode(yuyv))
        assertEquals(listOf(PixelFormat.MONO16, PixelFormat.RGB24), camera.supportedPixelFormats)
        assertEquals(PixelFormat.MONO16, camera.currentPixelFormat)
        camera.setPixelFormat(PixelFormat.RGB24)
        camera.setGain(18f)
        camera.setExposureTime(500_000f)
        assertEquals(500_000f, camera.hwExposureMaxUs)
        assertNull(camera.sciencePixelTraits)
        assertTrue(requests.last().rgb24)
        assertEquals(18, requests.last().gain)
        assertTrue(runCatching { camera.setExposureTime(500_001f) }.isFailure)
        assertEquals(500_000f, camera.currentExposureUs)
        val packed = checkNotNull(captureSingleExposureFrame(camera, 3000)).frame
        assertEquals(PixelFormat.RGB24, packed.pixelFormat)
        assertArrayEquals(ByteArray(12) { 3 }, packed.data)
        assertTrue(camera.setNativeReadoutMode(mjpeg))
        camera.startCapture(sink)
        val image = withTimeout(3000) { callback.await() }
        camera.stopCapture()
        assertFalse(image.previewOnly)
        assertEquals(PixelFormat.RGB24, image.pixelFormat)
        assertArrayEquals(byteArrayOf(-1, 0, 0, 0, 0, -1), image.data)
        assertTrue(curves.isEmpty())
        assertTrue(camera.setNativeReadoutMode(mono))
        assertEquals(PixelFormat.MONO16, camera.currentPixelFormat)
        assertEquals(16, camera.sciencePixelTraits?.validBits)
        assertEquals(30_000_000f, camera.hwExposureMaxUs)
        camera.close()
    }

    @Test fun colorCannotReplaceAStackOrPublishAnInvalidFrame() = runBlocking {
        val camera = camera(decode = { _, _, _, _ -> byteArrayOf(20, 30) })
        camera.open()
        assertTrue(camera.setNativeReadoutMode(yuyv))
        camera.setExposureTime(750_000f)
        camera.setPixelFormat(PixelFormat.RGB24)
        assertEquals(PixelFormat.MONO16, camera.currentPixelFormat)
        assertEquals(750_000f, camera.currentExposureUs)
        camera.setExposureTime(10_000f)
        camera.setPixelFormat(PixelFormat.RGB24)
        assertEquals(PixelFormat.RGB24, camera.currentPixelFormat)
        camera.setPixelFormat(PixelFormat.MONO16)
        assertTrue(camera.setNativeReadoutMode(mjpeg))
        val verified = camera.readback.value
        camera.setPixelFormat(PixelFormat.RGB24)
        assertEquals(verified, camera.readback.value)
        assertEquals("Invalid USB preview image", camera.lastCaptureError)
        camera.setExposureTime(750_000f)
        assertEquals(2, requests.last().exposurePlan?.frames)
        assertFalse(requests.last().rgb24)
        camera.close()
    }

    @Test fun failedWriteLeavesPreviousVerifiedState() = runBlocking {
        val camera = camera { _, _, reader ->
            reader.confirm()
            reader.send()
            "Stopped"
        }
        camera.open()
        val before = camera.readback.value
        assertFalse(camera.setNativeReadoutMode("stale"))
        assertFalse(camera.setNativeReadoutMode(yuyv))
        assertTrue(runCatching { camera.setExposureTime(500_000f) }.isFailure)
        assertEquals(before, camera.readback.value)
        assertEquals("Unconfirmed USB camera settings", camera.lastCaptureError)
        assertTrue(camera.isCaptureStopped)
        camera.close()
    }

    @Test fun readOnlyControlsCannotClaimVerifiedManualSettings() = runBlocking {
        val camera = camera { _, _, reader ->
            reader.confirm(exposure = -1, gain = -1, writable = false)
            var sequence = 1L
            while (!reader.cancelled()) {
                reader.send(sequence = sequence++)
                delay(2)
            }
            "Stopped"
        }
        camera.open()
        assertTrue(camera.gainCapability.isReadOnly)
        assertTrue(runCatching { camera.setExposureTime(100f) }.isFailure)
        camera.setGain(14f)
        camera.startCapture(sink)
        withTimeout(3000) { callback.await() }
        assertNull(camera.scienceCaptureGeneration)
        assertNull(requests.last().gain)
        assertNull(requests.last().exposureUs)
        camera.stopCapture()
        camera.close()
    }

    @Test fun invalidLayoutUnconfirmedSettingsAndDecodeFailureNeverOpen() = runBlocking {
        val invalid = listOf<UvcPreviewCallback.() -> Unit>(
            { send() },
            { confirm(); send(format = "RAW") },
            { confirm(); send(height = 2) },
            { confirm(); send(byteArrayOf(1)) },
            { confirm(); send(byteArrayOf(1, 2, 3)) },
            { confirm(mjpeg); send(format = "MJPEG") },
            { confirm("stale"); send() }
        )
        for (probe in invalid) {
            val camera = camera(decode = { _, _, _, _ -> null }) { _, _, callback ->
                callback.probe()
                "Stopped"
            }
            assertTrue(runCatching { camera.open() }.isFailure)
            assertFalse(camera.isOpen.value)
            assertTrue(camera.isCaptureStopped)
            assertNull(camera.cameraInfo)
            assertNull(camera.readback.value)
            assertFalse(callback.isCompleted)
        }
    }

    @Test fun cancelledProbeAndLateCallbacksCannotOpenCamera() = runBlocking {
        val late = CompletableDeferred<UvcPreviewCallback>()
        val camera = camera { _, _, reader ->
            late.complete(reader)
            awaitCancellation()
        }
        val probe = launch { camera.open() }
        val reader = late.await()
        probe.cancelAndJoin()
        reader.confirm()
        reader.send()
        assertTrue(camera.isCaptureStopped)
        assertFalse(camera.isOpen.value)
        assertNull(camera.readback.value)
        camera.close()
    }

    @Test fun unchangedSingleExposureTimesOutAndReleasesReader() = runBlocking {
        val camera = camera { _, _, reader ->
            reader.confirm()
            var sequence = 1L
            while (!reader.cancelled()) {
                reader.send(sequence = sequence++)
                delay(2)
            }
            "Stopped"
        }
        camera.open()
        assertNull(captureSingleExposureFrame(camera, 150))
        assertTrue(camera.isCaptureStopped)
        assertEquals(0, readers.get())
        camera.close()
    }

    @Test fun staleTimeAndOutOfOrderInputsNeverDriveSingleExposure() = runBlocking {
        val camera = camera { _, _, reader ->
            reader.confirm()
            reader.send(sequence = 10)
            reader.send(byteArrayOf(4, 4), sequence = 9)
            reader.send(byteArrayOf(5, 5), sequence = 11, time = 0L)
            reader.send(byteArrayOf(6, 6), sequence = 12, time = Long.MAX_VALUE)
            reader.send(byteArrayOf(7, 7), sequence = 13)
            "Stopped"
        }
        camera.open()
        val frame = checkNotNull(captureSingleExposureFrame(camera, 3000)).frame
        assertArrayEquals(byteArrayOf(7, 7, 7, 7), frame.data)
        camera.close()
    }

    @Test fun groupsDiscardDuplicatesAndCarryLastFingerprintAcrossBoundary() {
        val group = UvcBurst(2, 2, 1, 6, converter)
        fun feed(id: Int) = group.accept(byteArrayOf(id.toByte(), 0), ticks.incrementAndGet())
        for (id in listOf(1, 1, 2, 1, 2)) assertNull(feed(id))
        assertArrayEquals(byteArrayOf(2, 3, 0, 0), feed(3))
        assertNull(feed(3))
        assertNull(feed(4))
        assertArrayEquals(byteArrayOf(4, 5, 0, 0), feed(5))
    }

    @Test fun expiredContinuousGroupStartsOverWithNewBaseline() {
        val group = UvcBurst(2, 2, 1, 6, converter)
        val limit = 60_000_000_000L
        assertNull(group.accept(byteArrayOf(1, 0), 0))
        assertNull(group.accept(byteArrayOf(2, 0), 1))
        assertNull(group.accept(byteArrayOf(3, 0), limit))
        assertNull(group.accept(byteArrayOf(4, 0), limit + 1))
        assertArrayEquals(byteArrayOf(4, 5, 0, 0), group.accept(byteArrayOf(5, 0), limit + 2))
    }

    @Test(expected = IllegalStateException::class)
    fun expiredSingleFailsWithoutDeliveringPartialExposure() {
        val group = UvcBurst(2, 2, 1, 6, converter)
        group.accept(byteArrayOf(1, 0), 0, single = true)
        group.accept(byteArrayOf(2, 0), 60_000_000_000L, single = true)
    }

    @Test fun monoExposureRangeMatchesPlannerCeiling() = runBlocking {
        val shortExposureStream = UvcStream { request, _, reader ->
            val id = request.modeId.ifEmpty { mono }
            reader.mode(mono, "MONO8 2x1 / 33.3333 ms (VS 1)")
            reader.configured(
                id, 4,
                longArrayOf(request.exposureUs ?: 20_000L, 100, 50_000, 100, 2000, 1),
                longArrayOf(request.gain?.toLong() ?: 10L, 0, 40, 2, -1, 1),
                manual = true, auto = true
            )
            var index = 1L
            while (!reader.cancelled()) {
                reader.send(byteArrayOf(1, 2), "MONO8", 1, index++)
                delay(2)
            }
            "Stopped"
        }
        val limited = UvcCamera(
            "ShortCamera", "usb-short", shortExposureStream, { errors += it },
            nowNs = ticks::get, burstApi = converter,
            exposurePlanner = { us, _, max, _, _, _ ->
                val frames = (us + max - 1) / max
                when {
                    us !in 100..30_000_000 || frames > 120 -> null
                    us <= max -> longArrayOf(us, 1, 0, us)
                    else -> longArrayOf(max, frames, 1, frames * max)
                }
            }
        )
        limited.open()
        assertEquals(6_000_000f, limited.hwExposureMaxUs, 0f)
        assertEquals(6_000_000f, limited.exposureRange.max, 0f)
        limited.setExposureTime(limited.exposureRange.max)
        assertEquals(6_000_000f, limited.currentExposureUs, 0f)
        limited.close()
    }
}
