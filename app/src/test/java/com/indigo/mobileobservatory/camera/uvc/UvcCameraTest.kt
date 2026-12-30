package com.indigo.mobileobservatory.camera.uvc

import com.indigo.mobileobservatory.astro.*
import com.indigo.mobileobservatory.camera.*
import com.indigo.mobileobservatory.guide.GuideAcquisition
import com.indigo.mobileobservatory.pointing.AuxiliaryFrameCollector
import com.indigo.mobileobservatory.pointing.PointingReferenceCameraState
import com.indigo.mobileobservatory.pointing.PointingReferencePreflight
import com.indigo.mobileobservatory.pointing.PointingReferenceState
import com.indigo.mobileobservatory.stacking.SampleAlignment
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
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
        ae: Int = 4, maxUs: Long = 500_000L
    ) {
        mode(mono, "MONO8 2x1 / 33.3333 ms (VS 1)")
        mode(yuyv, "YUYV 2x2 / 200.0000 ms (VS 1)")
        mode(mjpeg, "MJPEG 2x1 / 33.3333 ms (VS 1)")
        val access = if (writable) 1L else 0L
        val gainFields = longArrayOf(gain, 0, 40, 2, -1, access)
        configured(id, ae, longArrayOf(exposure, 100, maxUs, 100, 2000, access), gainFields, writable, writable)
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
            if (accepted == -2) {
                seen[0] = id
                seen[1] = id
                sum[0] = pixels.first()
                return 1
            }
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

    private val planner: (Long, Long, Long, Long, Long, Long) -> LongArray? = { us, _, max, _, interval, _ ->
        when {
            us !in 100..30_000_000 -> null
            us <= max -> longArrayOf(us, 1, if (us * 10 > interval) 1 else 0, us)
            else -> longArrayOf(max, (us + max - 1) / max, 1, ((us + max - 1) / max) * max)
        }
    }

    private fun camera(
        decode: ((ByteArray, Int, Int, Boolean) -> ByteArray?)? = null,
        profile: SensorSpec? = null,
        input: UvcStream = stream
    ) = UvcCamera("Camera", "usb", UvcStream { request, generation, reader ->
        requests += request
        check(readers.incrementAndGet() == 1)
        try { input.run(request, generation, reader) } finally { readers.decrementAndGet() }
    }, { errors += it }, decodeJpeg = decode, nowNs = ticks::get, burstApi = converter,
        exposurePlanner = planner, configuredSensor = profile)

    // Supply a clocked stream during setup, then advance the live sensor one frame at a time.
    // Inline delivery makes the position of a stop within a stack deterministic.
    private inner class Sensor(
        guideUs: Float? = 500_000f, private val maxUs: Long = 500_000L, private var slowRuns: Int = 0,
        profile: SensorSpec? = null,
        blocker: (Long, Long, Int, Long, Long, Long, Long, Long, Long, Long) -> String? =
            { _, _, _, _, _, _, _, _, _, _ -> null }
    ) : UvcStream, FrameCallback {
        private val time = AtomicLong(1L)
        private var live = false
        private var pending: UvcRequest? = null
        @Volatile var failReadback = false
        @Volatile var reader: UvcPreviewCallback? = null
        val frames = mutableListOf<FrameData>()
        val elapsedMs get() = time.get() / 1_000_000L
        val camera = UvcCamera("Camera", "usb", this, { errors += it },
            io = Dispatchers.Unconfined, nowNs = time::get, burstApi = converter,
            exposurePlanner = planner, guideExposureUs = guideUs, configuredSensor = profile,
            guideReuseBlocker = blocker,
            guidePrimeUs = { hardware, period -> if (period > hardware * 1_600) 16_000L else 0L })

        override suspend fun run(request: UvcRequest, generation: Long, callback: UvcPreviewCallback): String {
            requests += request
            val hardware = request.exposureUs ?: 20_000L
            if (live) {
                check(reader == null)
                // JNI reports the verified controls just before the first frame.
                pending = request
                reader = callback
                try {
                    while (!callback.cancelled()) {
                        if (failReadback) callback.confirm(exposure = hardware + 100, ae = 1, maxUs = maxUs)
                        delay(1)
                    }
                } finally { reader = null }
            } else withContext(Dispatchers.IO) {
                // A stopped write waits for the USB worker to confirm the new controls.
                callback.confirm(exposure = hardware, gain = request.gain?.toLong() ?: 10L, ae = 1, maxUs = maxUs)
                val slow = hardware == maxUs && slowRuns > 0
                if (slow) slowRuns--
                val period = hardware * if (slow) 2_000L else 1_000L
                for (id in 1L..3L) {
                    if (callback.cancelled()) break
                    callback.send(byteArrayOf(id.toByte(), 1), sequence = id, time = time.addAndGet(period))
                }
            }
            return "Stopped"
        }

        suspend fun start() {
            camera.open()
            live = true
            camera.startCapture(this)
        }

        fun advance(ns: Long) = time.addAndGet(ns)

        fun updateWhileStopped(write: () -> Unit) {
            camera.stopCapture()
            check(camera.isCaptureStopped)
            live = false
            try { write() } finally { live = true }
            camera.startCapture(this)
        }

        fun configure() {
            val request = checkNotNull(pending)
            pending = null
            checkNotNull(reader).confirm(exposure = request.exposureUs ?: 20_000L,
                gain = request.gain?.toLong() ?: 10L, ae = 1, maxUs = maxUs)
        }

        fun feed(id: Int, target: UvcPreviewCallback = checkNotNull(reader), afterNs: Long = maxUs * 1_000L) {
            if (target === reader && pending != null) configure()
            target.send(byteArrayOf(id.toByte(), 1), sequence = id.toLong(), time = advance(afterNs))
        }

        suspend fun switchGuideStack() {
            start()
            feed(1, afterNs = 1_400_000_000L)
            for (id in 2..4) feed(id, afterNs = 502_000_000L)
            updateWhileStopped { camera.setExposureTime(1_000_000f) }
            advance(1_200_000_000L)
        }

        override fun onFrame(frame: FrameData) { frames += frame }
    }

    @Test fun confirmedTrainsSelectSensorsByIdRegardlessOfCameraNames() = runBlocking {
        val first = SensorSpec("user1", "IMX662", 2.9, 2, 1)
        val second = SensorSpec("user2", "IMX290", 3.5, 2, 1)
        val config = PointingOpticsConfiguration(
            OpticsTrainConfig(OpticsTrainId.PRIMARY, FovInstrumentMode.SENSOR, sensorId = first.id),
            OpticsTrainConfig(OpticsTrainId.SECONDARY, FovInstrumentMode.SENSOR, sensorId = second.id),
            OpticsEquipment.defaultTelescopes, OpticsEquipment.defaultEyepieces, listOf(first, second),
            confirmedTrains = OpticsTrainId.entries.toSet())
        val renamed = config.copy(cameras = listOf(second, first.copy(name = "任意名称 0C45:6366")))
        assertEquals(first.id, renamed.configuredSensor(guide = false)?.id)
        assertEquals(second.id, renamed.configuredSensor(guide = true)?.id)
        val mainOnly = config.copy(confirmedTrains = setOf(OpticsTrainId.PRIMARY))
        assertNull(mainOnly.configuredSensor(guide = true))
        assertEquals(first, mainOnly.configuredSensor(guide = false))
        assertNull(config.copy(primary = config.primary.copy(mode = FovInstrumentMode.EYEPIECE)).configuredSensor(false))
        assertNull(config.copy(cameras = listOf(second)).configuredSensor(false))
        suspend fun opened(profile: SensorSpec?, guideUs: Float? = null): CameraInfo {
            val camera = Sensor(guideUs = guideUs, profile = profile).camera
            return try { camera.open() } finally { camera.close() }
        }
        assertNull(opened(first.copy(widthPx = 4)).pixelSizeUm)
        assertNull(opened(first.copy(heightPx = 2)).pixelSizeUm)
        assertNull(opened(first.copy(pixelSizeUm = Double.NaN)).pixelSizeUm)
        assertNull(opened(first.copy(pixelSizeUm = 0.0)).pixelSizeUm)
        assertEquals(3.5f, opened(config.configuredSensor(guide = true), 500_000f).pixelSizeUm)
        val main = Sensor(guideUs = null, profile = config.configuredSensor(guide = false)).camera
        val sensor = try {
            val info = main.open()
            assertEquals(2.9f, info.pixelSizeUm)
            ConnectedOpticsGeometry.fromSensorRoi(requireNotNull(info.pixelSizeUm), 2, 1,
                main.currentRoi, main.roiSensorScale, CameraReferenceIdentity.of(main))
        } finally { main.close() }
        val reference = PointingOpticsSelection(OpticsTrainId.PRIMARY, PointingOpticsEndpoint.SENSOR)
        assertNull(config.verificationField(reference))
        assertNotNull(config.copy(primaryGeometry = sensor).verificationField(reference))
    }

    @Test fun cameraDefaultsKeepTheirDeviceKeyWhenTheReferenceModeChanges() = runBlocking {
        val camera = camera(decode = { _, _, _, _ -> byteArrayOf(20, 30) },
            profile = SensorSpec("user1", "IMX662", 2.9, 2, 1))
        val base = "${UvcCamera::class.java.name}:usb"
        try {
            camera.open()
            fun checkIdentity(suffix: String) {
                val info = requireNotNull(camera.cameraInfo)
                assertEquals("Camera", info.name)
                assertEquals("usb", info.serialNumber)
                assertEquals(base + suffix, CameraReferenceIdentity.of(camera))
            }
            checkIdentity("/mode/$mono/um/2.9")
            assertTrue(camera.setNativeReadoutMode(mjpeg))
            checkIdentity("/mode/$mjpeg/um/2.9")
            assertTrue(camera.setNativeReadoutMode(yuyv))
            checkIdentity("") // Different dimensions, no confirmed pixel size for this mode.
            assertTrue(camera.setNativeReadoutMode(mono))
            checkIdentity("/mode/$mono/um/2.9")
        } finally { camera.close() }
    }

    @Test fun reconnectPreservesDeviceSerialAndExistingMainAndGuideReferenceIds() = runBlocking {
        val profile = SensorSpec("user1", "IMX662", 2.9, 2, 1)
        val base = "${UvcCamera::class.java.name}:usb"
        suspend fun reference(sensor: SensorSpec?, guide: Boolean = false): String {
            val camera = Sensor(guideUs = if (guide) 500_000f else null, profile = sensor).camera
            return try {
                assertEquals("usb", camera.open().serialNumber)
                CameraReferenceIdentity.of(camera)
            } finally { camera.close() }
        }
        assertEquals(base, reference(null))
        assertEquals("$base/mode/$mono/um/2.9", reference(profile))
        assertEquals("$base/mode/$mono/um/3.5", reference(profile.copy(pixelSizeUm = 3.5)))
        assertEquals("$base/mode/$mono", reference(null, guide = true))
        assertEquals("$base/mode/$mono/um/2.9", reference(profile, guide = true))
    }

    @Test fun customSensorUsesTheConfirmedTrainsOwnDimensionsAndPitch() {
        val main = OpticsTrainConfig(OpticsTrainId.PRIMARY, FovInstrumentMode.SENSOR,
            sensorId = OpticsEquipment.CUSTOM_SENSOR_ID, customSensorPixelUm = "2.9",
            customSensorWidth = "1920", customSensorHeight = "1080")
        val guide = main.copy(id = OpticsTrainId.SECONDARY, customSensorPixelUm = "4.2",
            customSensorWidth = "1280", customSensorHeight = "720")
        val config = PointingOpticsConfiguration(main, guide, emptyList(), emptyList(),
            OpticsEquipment.defaultSensors, confirmedTrains = OpticsTrainId.entries.toSet())
        val custom = OpticsEquipment.defaultSensors.single { it.id == OpticsEquipment.CUSTOM_SENSOR_ID }
        assertEquals(custom.copy(pixelSizeUm = 2.9, widthPx = 1920, heightPx = 1080), config.configuredSensor(false))
        assertEquals(custom.copy(pixelSizeUm = 4.2, widthPx = 1280, heightPx = 720), config.configuredSensor(true))
        assertNull(config.copy(secondary = guide.copy(customSensorPixelUm = "")).configuredSensor(true))
    }

    @Test fun guideVerifiesSavedExposureBeforeConnectionAndPrimesOnlySlowStreams() = runBlocking {
        for (slowRuns in 0..1) {
            requests.clear()
            val camera = Sensor(guideUs = 1_000_000f, slowRuns = slowRuns).camera
            try {
                camera.open()
                assertEquals(1_000_000f, camera.currentExposureUs, 0f)
                assertTrue(requests.all { it.guide })
                assertEquals(if (slowRuns == 1) listOf(null, 500_000L, 16_000L, 500_000L) else listOf(null, 500_000L),
                    requests.map { it.exposureUs })
                val opens = requests.size
                camera.setExposureTime(1_000_000f)
                assertEquals(opens, requests.size)
                assertTrue(camera.isCaptureStopped)
            } finally { camera.close() }
        }
    }

    @Test fun persistentDoublePeriodDoesNotLoopOrPublishAConnectedGuide() = runBlocking {
        val camera = Sensor(slowRuns = 2).camera
        try {
            assertTrue(runCatching { camera.open() }.isFailure)
            assertEquals(listOf(null, 500_000L, 16_000L, 500_000L), requests.map { it.exposureUs })
            assertFalse(camera.isOpen.value)
            assertTrue(camera.isCaptureStopped)
            assertNull(camera.scienceCaptureGeneration)
        } finally { camera.close() }
    }

    @Test fun guideFastRestartRetiresOldCallbackAndDropsCrossingExposure() = runBlocking {
        val sensor = Sensor()
        val camera = sensor.camera
        try {
            sensor.start()
            sensor.feed(1); sensor.feed(2)
            val previous = requireNotNull(camera.scienceCaptureGeneration)
            val transport = sensor.reader
            val count = sensor.frames.size
            val next = mutableListOf<FrameData>()
            camera.stopCapture()
            assertFalse(camera.isCapturing.value)
            assertNull(camera.scienceCaptureGeneration)
            camera.startCapture(object : FrameCallback {
                override fun onFrame(frame: FrameData) { next += frame }
            })
            val generation = requireNotNull(camera.scienceCaptureGeneration)
            assertNotEquals(previous, generation)
            assertSame(transport, sensor.reader)
            sensor.feed(3)
            assertTrue(next.isEmpty())
            sensor.feed(4)
            assertEquals(generation, next.single().captureGeneration)
            assertEquals(4, next.single().data.first().toInt())
            assertEquals(count, sensor.frames.size)
            camera.stopCapture()
            assertTrue(camera.isCaptureStopped)
            assertNull(sensor.reader)
        } finally { camera.close() }
    }

    @Test fun guideFastRestartDiscardsPartialSumAndRetainsReaderUntilIdleExpiry() = runBlocking {
        val sensor = Sensor(guideUs = 1_000_000f)
        val camera = sensor.camera
        try {
            sensor.start()
            for (id in 1..3) sensor.feed(id) // First full pair and half of the next.
            assertArrayEquals(byteArrayOf(1, 2, 0, 0), sensor.frames.single().data)
            val transport = sensor.reader
            camera.stopCapture()
            camera.startCapture(sensor)
            assertSame(transport, sensor.reader)
            sensor.feed(4); sensor.feed(5)
            assertEquals(1, sensor.frames.size)
            sensor.feed(6)
            assertArrayEquals(byteArrayOf(5, 6, 0, 0), sensor.frames[1].data)
            camera.stopCapture()
            // Cleanup must complete even when nobody asks for isCaptureStopped.
            withTimeout(3000) { while (sensor.reader != null) delay(2) }
            assertTrue(camera.isCaptureStopped)
        } finally { camera.close() }
    }

    @Test fun firstGuideStackAfterExposureChangeUsesOnlyNewCompleteFrames() = runBlocking {
        val checks = mutableListOf<Long>()
        val sensor = Sensor(guideUs = 1_000_000f) { _, _, _, period, raw, output, first, prior, _, _ ->
            if (output == -1L) {
                assertEquals(0L, period)
                assertEquals(95_000_000L, raw)
                assertEquals(raw, first)
                checks += prior
            }
            null
        }
        val camera = sensor.camera
        try {
            sensor.start()
            for (id in 1..4) sensor.feed(id, afterNs = 502_000_000L)
            sensor.updateWhileStopped { camera.setExposureTime(2_000_000f) }
            val old = camera.scienceCaptureGeneration
            val reader = sensor.reader
            sensor.feed(1)
            sensor.advance(95_000_000L)
            camera.stopCapture()
            camera.startCapture(sensor)
            assertSame(reader, sensor.reader)
            assertEquals(listOf(502_000_000L, 502_000_000L), checks)
            sensor.feed(2, afterNs = 405_000_000L)
            for (id in 3..5) sensor.feed(id)
            assertEquals(2, sensor.frames.size)
            sensor.feed(6)
            assertNotEquals(old, sensor.frames.last().captureGeneration)
            assertArrayEquals(byteArrayOf(3, 4, 5, 6), sensor.frames.last().data)
        } finally { camera.close() }
    }

    @Test fun zeroRawHandoffBeforeDuringAndAfterConfigurationKeepsOnlyFreshPixels() = runBlocking {
        for (phase in listOf("before_config", "after_config", "parked_frame")) {
            var checks = 0
            val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, period, raw, output, first, prior, age, startup ->
                if (raw == -1L) {
                    assertEquals(-1L, output)
                    assertEquals(-1L, first)
                    assertEquals(0L, period)
                    assertEquals(502_000_000L, prior)
                    assertEquals(1_400_000_000L, startup)
                    assertTrue(age >= 1_200_000_000L)
                    checks++
                }
                null
            }
            val camera = sensor.camera
            try {
                sensor.switchGuideStack()
                val reader = checkNotNull(sensor.reader)
                val old = checkNotNull(camera.scienceCaptureGeneration)
                val next = mutableListOf<FrameData>()
                if (phase == "after_config") sensor.configure()
                camera.stopCapture()
                assertNull(camera.scienceCaptureGeneration)
                assertFalse(camera.isCapturing.value)
                if (phase == "parked_frame") sensor.feed(1, afterNs = 50_000_000L)
                camera.startCapture(object : FrameCallback {
                    override fun onFrame(frame: FrameData) { next += frame }
                })
                assertSame(reader, sensor.reader)
                assertTrue(checks > 0)
                val generation = checkNotNull(camera.scienceCaptureGeneration)
                assertNotEquals(old, generation)
                sensor.feed(2) // An exposure crossing the logical restart cannot contribute.
                sensor.feed(3)
                assertTrue(next.isEmpty())
                sensor.feed(4)
                assertEquals(generation, camera.readback.value?.generation)
                assertEquals(generation, next.single().captureGeneration)
                assertArrayEquals(byteArrayOf(3, 4, 0, 0), next.single().data)
                assertEquals(1, sensor.frames.size)
            } finally { camera.close() }
        }
    }

    @Test fun zeroRawHandoffRequiresRecentHistoryAndRechecksAtStart() = runBlocking {
        for (expired in listOf(true, false)) {
            var checks = 0
            val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, _, raw, _, _, _, _, _ ->
                if (raw == -1L && ++checks == 2) "first_frame_deadline" else null
            }
            val camera = sensor.camera
            try {
                sensor.switchGuideStack()
                val reader = checkNotNull(sensor.reader)
                if (expired) sensor.advance(16_000_000_000L)
                camera.stopCapture()
                camera.startCapture(sensor)
                assertEquals(if (expired) 0 else 2, checks)
                withTimeout(3000) { while (sensor.reader === reader || sensor.reader == null) delay(2) }
                sensor.feed(1); sensor.feed(2)
                assertArrayEquals(byteArrayOf(1, 2, 0, 0), sensor.frames.last().data)
            } finally { camera.close() }
        }
    }

    @Test fun zeroRawHandoffCannotRepeatAndRealStopOrCloseReleasesUsb() = runBlocking {
        for (action in listOf("stop", "close", "repeat")) {
            val sensor = Sensor(guideUs = 2_000_000f)
            val camera = sensor.camera
            try {
                sensor.switchGuideStack()
                val reader = checkNotNull(sensor.reader)
                camera.stopCapture()
                assertSame(reader, sensor.reader)
                if (action == "close") camera.close()
                if (action == "repeat") {
                    camera.startCapture(sensor)
                    assertSame(reader, sensor.reader)
                    camera.stopCapture()
                    assertNull(sensor.reader)
                }
                assertTrue(camera.isCaptureStopped)
                assertNull(sensor.reader)
                assertNull(camera.scienceCaptureGeneration)
                assertEquals(1, sensor.frames.size)
            } finally { camera.close() }
        }
    }

    @Test fun zeroRawHandoffCannotBypassControlReadback() = runBlocking {
        val sensor = Sensor(guideUs = 2_000_000f)
        val camera = sensor.camera
        try {
            sensor.switchGuideStack()
            val reader = checkNotNull(sensor.reader)
            camera.stopCapture()
            camera.startCapture(sensor)
            assertSame(reader, sensor.reader)
            sensor.failReadback = true
            withTimeout(3000) { while (errors.isEmpty()) delay(2) }
            assertTrue(errors.single().contains("Unconfirmed USB camera settings"))
            assertTrue(camera.isCaptureStopped)
            assertNull(camera.scienceCaptureGeneration)
            assertEquals(1, sensor.frames.size)
        } finally { camera.close() }
    }

    @Test fun firstGuideStackWithoutHistoryRequiresDecodedInputAndOnlyOneEarlyHandoff() = runBlocking {
        var checks = 0
        val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, _, _, _, _, _, _, _ -> checks++; null }
        val camera = sensor.camera
        try {
            sensor.start()
            camera.stopCapture()
            assertNull(sensor.reader)
            assertEquals(0, checks)
            camera.startCapture(sensor)
            sensor.feed(1)
            camera.stopCapture()
            camera.startCapture(sensor)
            sensor.feed(2)
            camera.stopCapture()
            assertNull(sensor.reader)
            assertEquals(2, checks)
            assertTrue(sensor.frames.isEmpty())
        } finally { camera.close() }
    }

    @Test fun priorGuideTimingExpiresAndCannotSurviveAChangeOfGain() = runBlocking {
        for (changeGain in listOf(false, true)) {
            val history = mutableListOf<Long>()
            val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, _, _, _, _, prior, _, _ ->
                history += prior
                "no_cadence"
            }
            val camera = sensor.camera
            try {
                sensor.start()
                if (changeGain) sensor.updateWhileStopped { camera.setGain(12f) }
                else {
                    sensor.advance(14_000_000_000L)
                    sensor.updateWhileStopped { camera.setExposureTime(1_000_000f) }
                }
                sensor.feed(1, afterNs = 600_000_000L)
                camera.stopCapture()
                assertEquals(listOf(0L), history)
                assertNull(sensor.reader)
            } finally { camera.close() }
        }
    }

    @Test fun firstGuideStackRechecksMeasuredPeriodDuringPark() = runBlocking {
        val checks = mutableListOf<Pair<Long, Long>>()
        val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, period, _, _, _, prior, _, _ ->
            checks += period to prior
            if (period > 0) "first_frame_deadline" else null
        }
        val camera = sensor.camera
        try {
            sensor.start()
            sensor.feed(1)
            val reader = sensor.reader
            sensor.advance(490_000_000L)
            camera.stopCapture()
            sensor.feed(2, afterNs = 80_000_000L)
            camera.startCapture(sensor)
            assertEquals(listOf(0L to 500_000_000L, 570_000_000L to 0L), checks)
            withTimeout(3000) { while (sensor.reader === reader || sensor.reader == null) delay(2) }
            assertTrue(sensor.frames.isEmpty())
        } finally { camera.close() }
    }

    @Test fun guideStopWithoutFastRestartRetainsLastMeasuredInterval() = runBlocking {
        val checks = mutableListOf<Long>()
        val sensor = Sensor(guideUs = 2_000_000f) { _, _, _, _, _, output, _, prior, _, _ ->
            if (output == -1L) {
                checks += prior
                "first_frame_deadline"
            } else null
        }
        val camera = sensor.camera
        try {
            sensor.start()
            for (id in 1..4) sensor.feed(id)
            sensor.advance(490_000_000L)
            camera.stopCapture()
            sensor.feed(5, afterNs = 80_000_000L)
            assertTrue(camera.isCaptureStopped)
            camera.startCapture(sensor)
            sensor.feed(1)
            camera.stopCapture()
            assertEquals(listOf(570_000_000L), checks)
            assertNull(sensor.reader)
        } finally { camera.close() }
    }

    @Test fun lateTwoSecondGuideHandoffDiscardsPartialStackAndCrossingFrame() = runBlocking {
        val checks = mutableListOf<Long>()
        val sensor = Sensor(guideUs = 2_000_000f) { us, hardware, frames, period, raw, output, _, _, _, _ ->
            assertEquals(2_000_000L, us)
            assertEquals(500_000L, hardware)
            assertEquals(4, frames)
            assertEquals(500_000_000L, period)
            assertEquals(0L, raw)
            checks += output
            null
        }
        val camera = sensor.camera
        try {
            sensor.start()
            for (id in 1..7) sensor.feed(id)
            val old = sensor.frames.single()
            val reader = sensor.reader
            camera.stopCapture()
            camera.startCapture(sensor)
            assertSame(reader, sensor.reader)
            assertEquals(listOf(1_500_000_000L, 1_500_000_000L), checks)
            for (id in 8..11) sensor.feed(id)
            assertEquals(1, sensor.frames.size)
            sensor.feed(12)
            val fresh = sensor.frames.last()
            assertNotEquals(old.captureGeneration, fresh.captureGeneration)
            assertEquals(old.frameId + 1, fresh.frameId)
            assertArrayEquals(byteArrayOf(9, 10, 11, 12), fresh.data)
        } finally { camera.close() }
    }

    @Test fun rawBoundaryDuringParkRechecksTimingWithoutDeliveringOldPixels() = runBlocking {
        val checks = mutableListOf<Pair<Long, Long>>()
        val sensor = Sensor(guideUs = 2_000_000f, maxUs = 1_000_000L) { _, _, _, period, raw, output, _, _, _, _ ->
            assertEquals(1_000_000_000L, period)
            checks += raw to output
            if (checks.size == 1) null else "first_frame_deadline"
        }
        val camera = sensor.camera
        try {
            sensor.start()
            sensor.feed(1); sensor.feed(2)
            val reader = sensor.reader
            sensor.advance(990_000_000L)
            camera.stopCapture()
            sensor.feed(3, afterNs = 10_000_000L)
            camera.startCapture(sensor)
            assertEquals(listOf(990_000_000L to 990_000_000L, 0L to 1_000_000_000L), checks)
            withTimeout(3000) { while (sensor.reader === reader || sensor.reader == null) delay(2) }
            assertEquals(1, sensor.frames.size)
            sensor.feed(4); sensor.feed(5)
            assertArrayEquals(byteArrayOf(4, 5, 0, 0), sensor.frames.last().data)
        } finally { camera.close() }
    }

    @Test fun nativeGuideHandoffUsesOneMeasuredIntervalAfterEarlyRestart() = runBlocking {
        val timings = mutableListOf<Pair<Long, Long>>()
        val sensor = Sensor(1_000_000f, 1_000_000L) { _, hardware, frames, period, raw, output, first, prior, _, _ ->
            assertEquals(1_000_000L, hardware)
            assertEquals(1, frames)
            timings += period to prior
            if (period > 0) "first_frame_deadline" else {
                assertEquals(650_000_000L, raw)
                assertEquals(raw, first)
                assertEquals(raw, output)
                null
            }
        }
        val camera = sensor.camera
        try {
            sensor.start()
            sensor.feed(1)
            sensor.feed(2, afterNs = 1_006_000_000L)
            sensor.advance(41_000_000L)
            camera.stopCapture()
            assertNull(sensor.reader)
            camera.startCapture(sensor)
            val reader = checkNotNull(sensor.reader)
            sensor.feed(1)
            sensor.advance(650_000_000L)
            val old = camera.scienceCaptureGeneration
            camera.stopCapture()
            camera.startCapture(sink)
            assertSame(reader, sensor.reader)
            assertEquals(listOf(1_006_000_000L to 0L, 0L to 1_006_000_000L, 0L to 1_006_000_000L), timings)
            sensor.feed(2, afterNs = 356_000_000L)
            assertFalse(callback.isCompleted)
            sensor.feed(3, afterNs = 1_006_000_000L)
            val fresh = withTimeout(1000) { callback.await() }
            assertEquals(3, fresh.data.first().toInt())
            assertEquals(camera.scienceCaptureGeneration, fresh.captureGeneration)
            assertNotEquals(old, fresh.captureGeneration)
            assertEquals(3, sensor.frames.size)
        } finally { camera.close() }
    }

    @Test fun nativeGuideHistoryExpiresAndCannotSeedAStackOrSurviveBadTiming() = runBlocking {
        for (change in listOf("age", "stack", "gain", "slow")) {
            val history = mutableListOf<Long>()
            val sensor = Sensor(1_000_000f, 1_000_000L) { _, _, _, period, _, _, _, prior, _, _ ->
                if (period == 0L) history += prior
                if (change == "slow") "cadence" else "first_frame_deadline"
            }
            val camera = sensor.camera
            try {
                sensor.start()
                sensor.feed(1)
                sensor.feed(2, afterNs = if (change == "slow") 2_012_000_000L else 1_006_000_000L)
                sensor.updateWhileStopped {
                    when (change) {
                        "stack" -> camera.setExposureTime(2_000_000f)
                        "gain" -> camera.setGain(12f)
                        "age" -> sensor.advance(14_000_000_000L)
                    }
                }
                sensor.feed(1)
                sensor.advance(650_000_000L)
                camera.stopCapture()
                assertEquals(change, listOf(0L), history)
                assertNull(sensor.reader)
            } finally { camera.close() }
        }
    }

    @Test fun nativeGuideSecondFrameDuringHandoffSupersedesHistory() = runBlocking {
        val timings = mutableListOf<Pair<Long, Long>>()
        val sensor = Sensor(1_000_000f, 1_000_000L) { _, _, _, period, _, _, _, prior, _, _ ->
            timings += period to prior
            if (period == 0L && prior > 0) null else "first_frame_deadline"
        }
        val camera = sensor.camera
        try {
            sensor.start()
            val reader = checkNotNull(sensor.reader)
            sensor.feed(1)
            sensor.advance(890_000_000L)
            camera.stopCapture()
            sensor.feed(2, afterNs = 90_000_000L)
            camera.startCapture(sensor)
            assertEquals(listOf(0L to 1_000_000_000L, 980_000_000L to 0L), timings)
            withTimeout(3000) { while (sensor.reader === reader || sensor.reader == null) delay(2) }
            assertEquals(1, sensor.frames.size)
            sensor.feed(1)
            sensor.advance(650_000_000L)
            camera.stopCapture()
            assertEquals(0L to 0L, timings.last())
        } finally { camera.close() }
    }

    @Test fun unfitGuidePhasePhysicallyRestartsAndRejectsLateOldFrame() = runBlocking {
        // A 1 s native camera just delivered a frame. Waiting for two more would miss 1.75 s.
        var checked = false
        val sensor = Sensor(guideUs = 1_000_000f, maxUs = 1_000_000L) { us, hardware, frames, period, raw, output, _, _, _, _ ->
            assertEquals(1_000_000L, us)
            assertEquals(us, hardware)
            assertEquals(1, frames)
            assertEquals(1_000_000_000L, period)
            assertEquals(0L, raw)
            assertEquals(0L, output)
            checked = true
            "first_frame_deadline"
        }
        val camera = sensor.camera
        try {
            sensor.start()
            sensor.feed(1); sensor.feed(2)
            val previous = checkNotNull(sensor.reader)
            val count = sensor.frames.size
            camera.stopCapture()
            assertTrue(checked)
            assertNull(sensor.reader)
            camera.startCapture(sensor)
            assertNotSame(previous, sensor.reader)
            assertTrue(requests.last().warmRestart)
            sensor.feed(3, previous)
            assertEquals(count, sensor.frames.size)
            sensor.feed(4)
            assertEquals(4, sensor.frames.last().data.first().toInt())
        } finally { camera.close() }
    }

    @Test fun auxiliaryCollectorReceivesThreeFreshSamplesAfterPhysicalGuideRestart() = runBlocking {
        for (maximum in listOf(500_000L, 1_000_000L)) {
            val sensor = Sensor(guideUs = 1_000_000f, maxUs = maximum) { _, _, _, _, _, _, _, _, _, _ -> "first_frame_deadline" }
            val camera = sensor.camera
            try {
                sensor.start()
                sensor.feed(1); sensor.feed(2)
                val old = requireNotNull(camera.scienceCaptureGeneration)
                camera.stopCapture()
                val start = sensor.elapsedMs
                val collector = AuxiliaryFrameCollector(start, start, 1000, 4)
                camera.startCapture(object : FrameCallback {
                    override fun onFrame(frame: FrameData) = collector.accept(frame, camera.sciencePixelTraits,
                        sensor.elapsedMs, sensor.elapsedMs)
                })
                val generation = requireNotNull(camera.scienceCaptureGeneration)
                assertNotEquals(old, generation)
                var id = 3
                repeat(3) { sample ->
                    val first = id
                    repeat(if (maximum == 500_000L) 2 else 1) { sensor.feed(id++) }
                    val raw = withTimeout(1000) { collector.receive() }
                    assertEquals(generation, raw.frame.captureGeneration)
                    assertEquals(first, raw.frame.data.first().toInt())
                    assertEquals(start + (sample + 1) * 1000L, raw.endElapsedMs)
                }
                collector.close()
            } finally { camera.close() }
        }
    }

    @Test fun guideMotionWaitsForPhysicalStopEvenWhenFastReuseIsAvailable() = runBlocking {
        val sensor = Sensor()
        val camera = sensor.camera
        val acquisition = GuideAcquisition(Mutex(), { camera }, { it.startCapture(sensor) }, {}, {})
        try {
            sensor.start()
            sensor.feed(1); sensor.feed(2)
            val old = checkNotNull(sensor.reader)
            acquisition.requested = true
            acquisition.withMotion(camera) {
                assertTrue(camera.isCaptureStopped)
                assertNull(sensor.reader)
            }
            assertTrue(camera.isCapturing.value)
            assertNotSame(old, checkNotNull(sensor.reader))
        } finally { camera.close() }
    }

    @Test fun interleavedMainAndGuideFramesHaveIndependentConsecutiveIds() = runBlocking {
        val main = Sensor(guideUs = null)
        val guide = Sensor()
        try {
            main.start(); guide.start()
            main.feed(1)
            assertTrue(main.frames.isEmpty())
            for (id in 1..3) {
                main.feed(id + 1); guide.feed(id)
            }
            assertEquals(2, main.frames.first().data.first().toInt())
            for (sensor in listOf(main, guide)) {
                val ids = sensor.frames.map { it.frameId }
                assertEquals(3, ids.size)
                assertEquals(listOf(1L, 1L), ids.zipWithNext { a, b -> b - a })
            }
            guide.camera.stopCapture()
            guide.camera.close()
            main.feed(5)
            assertEquals(4, main.frames.size)
        } finally {
            guide.camera.close()
            main.camera.close()
        }
    }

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
        assertArrayEquals(byteArrayOf(3, 3, 3, 3), first.data)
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
