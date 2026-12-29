package com.indigo.mobileobservatory.camera.uvc

import android.hardware.usb.UsbDeviceConnection
import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.camera.CameraNativeReadoutMode
import com.indigo.mobileobservatory.camera.CameraNativeReadoutModeCapable
import com.indigo.mobileobservatory.camera.CameraScienceLayouts
import com.indigo.mobileobservatory.camera.CameraSingleExposureCapable
import com.indigo.mobileobservatory.camera.CaptureGeneration
import com.indigo.mobileobservatory.camera.CropInfo
import com.indigo.mobileobservatory.camera.FloatRange
import com.indigo.mobileobservatory.camera.FrameCallback
import com.indigo.mobileobservatory.camera.FrameData
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainValueNormalizer
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.util.FileLogger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** One selected attachment. A reconnect gets a new adapter, even for the same USB ID. */
class UvcCamera internal constructor(
    private val name: String,
    private val identity: String,
    private val stream: UvcStream,
    private val onError: (String) -> Unit,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val decodeJpeg: ((ByteArray, Int, Int, Boolean) -> ByteArray?)? = null,
    private val nowNs: () -> Long = System::nanoTime,
    private val burstApi: UvcBurstApi = UvcBurstApi.Native,
    private val exposurePlanner: (Long, Long, Long, Long, Long, Long) -> LongArray? =
        { requested, min, max, step, interval, budget ->
            UvcNative.exposurePlan(requested, min, max, step, interval, budget)
        }
) : Camera, CameraNativeReadoutModeCapable, CameraSingleExposureCapable {
    constructor(
        name: String, identity: String, openConnection: () -> UsbDeviceConnection?, onError: (String) -> Unit
    ) : this(name, identity, usbStream(openConnection), onError)

    private val opened = MutableStateFlow(false)
    private val capturing = MutableStateFlow(false)
    private val verified = MutableStateFlow<UvcReadback?>(null)
    override val isOpen = opened.asStateFlow()
    override val isCapturing = capturing.asStateFlow()
    val readback = verified.asStateFlow()
    @Volatile override var cameraInfo: CameraInfo? = null
        private set
    @Volatile override var lastCaptureError: String? = null
        private set
    @Volatile override var supportedNativeReadoutModes = emptyList<CameraNativeReadoutMode>()
        private set
    @Volatile private var maxMonoExposureUs = 30_000_000f
    override val currentNativeReadoutModeId get() = verified.value?.modeId.orEmpty()

    private val scope = CoroutineScope(io)
    private val generation = CaptureGeneration()
    private var closed = false
    private var opening = false
    private var readerDone: CountDownLatch? = null
    private val delivering = AtomicBoolean()
    private var settings = UvcRequest()
    // At most the current stream and the latest replacement. Never queue frames or restart jobs.
    private var desired: Run? = null
    override val isCaptureStopped get() = synchronized(this) { !opening && readerDone == null }

    fun isCurrent(generation: Long?) =
        generation != null && capturing.value && this.generation.isActive(generation)

    /** Probe with no writes. Do not report a connection until a valid frame was decoded
     * and the probe's native stream and Java FD have both closed.
     */
    suspend fun open(): CameraInfo {
        val probe = synchronized(this) {
            check(!closed && !opening && !opened.value) { "USB camera cannot be reopened" }
            opening = true
            Run(settings, null)
        }
        try {
            val result = probe.read()
            currentCoroutineContext().ensureActive()
            return synchronized(this) {
                check(!closed && result == "Stopped" && probe.received) { result }
                generation.stop()
                probe.publish()
                val actual = checkNotNull(verified.value)
                // The app owns auto exposure. Pin the initial controls on manual cameras.
                val plan = actual.exposure.current?.let { actual.plan(actual.modeId, it) }
                settings = actual.request(plan)
                opened.value = true
                checkNotNull(cameraInfo)
            }
        } finally {
            synchronized(this) {
                if (!opened.value) generation.stop()
                opening = false
            }
        }
    }

    @Synchronized
    override fun startCapture(callback: FrameCallback) {
        if (opened.value && desired == null) restart(callback)
    }

    @Synchronized
    override fun startSingleExposure(callback: FrameCallback) {
        check(opened.value && isCaptureStopped) { "USB camera is busy" }
        restart(callback, single = true)
    }

    private fun restart(callback: FrameCallback?, single: Boolean = false) {
        desired?.ready?.countDown()
        generation.stop()
        desired = Run(settings, callback, single)
        capturing.value = callback != null
        if (readerDone == null) {
            readerDone = CountDownLatch(1)
            scope.launch { drain() }
        }
    }

    private fun readerStopped() {
        readerDone?.countDown()
        readerDone = null
    }

    private suspend fun drain() {
        while (true) {
            val run = synchronized(this) {
                desired ?: run {
                    readerStopped()
                    return
                }
            }
            val result = run.read()
            val failed = synchronized(this) {
                if (desired !== run) false else {
                    desired = null
                    generation.stop()
                    readerStopped()
                    if (run.callback == null) {
                        if (result == "Stopped" && run.received) run.publish()
                        else {
                            lastCaptureError = result
                            run.ready.countDown()
                        }
                        return
                    }
                    capturing.value = false
                    if (run.single && result == "Stopped" && run.delivered) return
                    lastCaptureError = result
                    run.ready.countDown()
                    if (run.single) return
                    true
                }
            }
            if (failed) {
                onError(result)
                return
            }
        }
    }

    private fun retire() {
        desired?.ready?.countDown()
        desired = null
        generation.stop()
        capturing.value = false
    }

    override fun stopCapture() {
        val done = synchronized(this) {
            retire()
            readerDone
        }
        // The standard capture path requires USB teardown before a new exposure.
        // Never wait with the camera lock held. Timeouts leave isCaptureStopped false.
        try {
            if (done != null && !done.await(5, TimeUnit.SECONDS)) lastCaptureError = "USB reader did not stop"
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        opened.value = false
        retire()
        cameraInfo = null
        supportedNativeReadoutModes = emptyList()
        maxMonoExposureUs = 30_000_000f
        verified.value = null
    }

    private fun UvcReadback.plan(modeId: String, requestedUs: Long): UvcExposurePlan? {
        if (!manual || !exposure.canSet) return null
        val interval = modeId.substringAfterLast('/').toLongOrNull() ?: return null
        val plan = exposurePlanner(
            requestedUs, exposure.min ?: return null, exposure.max ?: return null,
            exposure.step ?: -1L, interval, 60_000L
        ) ?: return null
        if (plan.size != 4 || plan[3] !in 1..30_000_000 || plan[1] !in 1..120 || plan[2] !in 0..1) return null
        return UvcExposurePlan(requestedUs, plan[0], plan[1].toInt(), plan[2] == 1L, plan[3])
    }

    private fun UvcReadback.maxPlannedExposureUs(): Float {
        val fallback = (exposure.max?.toFloat() ?: exposure.current?.toFloat() ?: 0f).coerceAtMost(30_000_000f)
        val minUs = exposure.min ?: return fallback
        if (!manual || !exposure.canSet || exposure.max == null) return fallback
        if (plan(modeId, 30_000_000L) != null) return 30_000_000f
        if (plan(modeId, minUs) == null) return fallback
        var low = minUs
        var high = 30_000_000L
        while (low < high) {
            val mid = low + (high - low + 1) / 2
            if (plan(modeId, mid) != null) low = mid else high = mid - 1
        }
        return low.toFloat()
    }

    private fun UvcReadback.request(plan: UvcExposurePlan?, mode: String = modeId): UvcRequest {
        val color = pixelFormat == PixelFormat.RGB24 && "/MONO8/" !in mode
        if (plan == null) return UvcRequest(modeId = mode, rgb24 = color)
        return UvcRequest(mode, 1, gain.current?.takeIf { gain.canSet && manual }?.toInt(), plan, color)
    }

    // Reopen once to verify a stopped-camera write. Live AE can also request
    // a replacement from the delivery worker while the USB reader is active.
    private inline fun applyVerified(write: (UvcReadback) -> UvcRequest?): Boolean {
        val previous: UvcRequest
        val run = synchronized(this) {
            if (!opened.value || desired?.single == true) return false
            previous = settings
            val request = write(verified.value ?: return false) ?: return false
            // RGB video uses one native frame. Never truncate a requested sum on a format change.
            if (request.rgb24 && request.exposurePlan?.isStacked == true) return false
            if (request == previous && verified.value?.exposurePlan == request.exposurePlan) return true
            settings = request
            restart(desired?.callback)
            checkNotNull(desired)
        }
        val ready = try {
            run.ready.await(30, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        return synchronized(this) {
            if (ready && verified.value?.generation == run.token && (run.callback == null || isCurrent(run.token))) {
                return true
            }
            if (settings === run.request) settings = previous
            if (!ready && desired === run) {
                lastCaptureError = "USB camera settings timed out"
                retire()
                run.callback?.let { restart(it) }
            }
            false
        }
    }

    override fun setNativeReadoutMode(id: String) = applyVerified { actual ->
        if (id == actual.modeId) return true
        if (supportedNativeReadoutModes.none { it.id == id }) return@applyVerified null
        val plan = actual.plan(id, currentExposureUs.toLong())
        if (plan == null && settings.exposurePlan != null) null else actual.request(plan, id)
    }

    override fun setExposureTime(us: Float) {
        val live = isCapturing.value
        val applied = applyVerified { actual ->
            if (!us.isFinite()) return@applyVerified null
            val plan = actual.plan(actual.modeId, us.toLong()) ?: return@applyVerified null
            actual.request(plan)
        }
        // Live writes originate from the application's auto exposure callback.
        // Keep the last confirmed value if a step is unavailable.
        if (!applied && !live) error(lastCaptureError ?: "Unsupported USB exposure")
    }

    override fun setGain(value: Float) {
        if (value == currentGain || gainCapability.isReadOnly) return
        val applied = applyVerified {
            if (!value.isFinite() || value !in gainRange.min..gainRange.max) return@applyVerified null
            settings.copy(ae = 1, gain = GainValueNormalizer.normalize(gainCapability, value).toInt())
        }
        if (!applied) FileLogger.w("UvcCamera", lastCaptureError ?: "USB gain was not applied")
    }

    override val exposureRange get() = verified.value?.let {
        FloatRange(it.exposure.min?.toFloat() ?: currentExposureUs, hwExposureMaxUs, currentExposureUs)
    } ?: FloatRange(0f, 0f, 0f)
    override val gainRange get() = verified.value?.gain?.range() ?: FloatRange(0f, 0f, 0f)
    // INDI reports the requested duration for stacks. The verified plan retains the full sum.
    override val currentExposureUs get() = verified.value?.let { actual ->
        (actual.exposurePlan?.takeIf { it.isStacked }?.requestedUs ?: actual.exposure.current)?.toFloat()
    } ?: 0f
    override val hwExposureMaxUs get() = verified.value?.takeIf { it.pixelFormat == PixelFormat.RGB24 }
        ?.let { (it.exposure.max?.toFloat() ?: currentExposureUs).coerceAtMost(5_000_000f) } ?: maxMonoExposureUs
    override val currentGain get() = gainRange.current
    override val gainCapability: GainCapability
        get() {
            val caps = verified.value
            val gain = caps?.gain
            val range = gain?.range() ?: FloatRange(0f, 0f, 0f)
            return GainCapability(
                min = range.min, max = range.max, step = gain?.step?.toFloat() ?: 1f,
                defaultValue = gain?.defaultValue?.toFloat() ?: range.current,
                writable = caps?.manual == true && gain?.canSet == true
            )
        }
    override fun adjustGainForExposure(stops: Float) = currentGain
    override val currentPixelFormat get() = verified.value?.pixelFormat ?: PixelFormat.MONO16
    override val supportedPixelFormats get() = when (currentNativeReadoutModeId.split('/').getOrNull(3)) {
        "MJPEG", "YUYV" -> listOf(PixelFormat.MONO16, PixelFormat.RGB24)
        else -> listOf(PixelFormat.MONO16)
    }
    override val currentRoi get() = cameraInfo.let { Roi(0, 0, it?.sensorWidth ?: 0, it?.sensorHeight ?: 0) }
    override val cropInfo get() = currentRoi.let { CropInfo(0, 0, it.width, it.height) }
    override val supportsHostRoi = false
    override val sciencePixelTraits get() = CameraScienceLayouts.fullContainer(currentPixelFormat)
    override val scienceCaptureGeneration get() = generation.scienceGeneration
    @Volatile override var longExposureEnabled = false
    override fun setPixelFormat(format: PixelFormat) {
        if (format == currentPixelFormat) return
        applyVerified {
            if (format !in supportedPixelFormats) return@applyVerified null
            settings.copy(rgb24 = format == PixelFormat.RGB24)
        }
    }
    override fun setRoi(roi: Roi) = Unit
    override fun resetRoi() = Unit
    override fun recycleBuffer(buf: ByteArray) = Unit // Each JNI frame belongs solely to its consumer.

    private inner class Run(
        val request: UvcRequest, val callback: FrameCallback?, val single: Boolean = false
    ) : UvcPreviewCallback {
        val ready = CountDownLatch(1)
        // Only pinned, previously read-back settings can establish a run. No
        // frame is admitted until the new stream confirms those settings again.
        val token = generation.begin(verifiedSettings = callback != null && request.ae == 1 &&
            request.exposureUs != null && request.gain != null && verified.value?.let {
                it.modeId == request.modeId && it.manual &&
                    it.exposure.current == request.exposureUs && it.gain.current == request.gain.toLong()
            } == true)
        private val startedNs = nowNs()
        private var burst: UvcBurst? = null
        private var transfer = -1
        private var baseline: ByteArray? = null
        private var lastSequence = -1L
        private var lastReceipt = -1L
        var delivered = false
            private set
        private lateinit var owner: Job
        private val modes = linkedMapOf<String, String>()
        private val jpeg = UvcJpegDecoder()
        private lateinit var snapshot: UvcReadback
        private var plannedMaxExposureUs = 30_000_000f
        private lateinit var info: CameraInfo
        private lateinit var source: String
        var received = false
            private set

        suspend fun read(): String {
            owner = currentCoroutineContext().job
            return try {
                stream.run(request, token, this)
            } catch (_: LinkageError) {
                "Cannot load UVC library"
            } catch (_: OutOfMemoryError) {
                "Not enough memory for USB preview"
            } catch (e: Exception) {
                owner.ensureActive()
                e.message ?: "USB camera failed"
            }
        }

        private fun isCurrentRun() = generation.isActive(token) && owner.isActive
        override fun cancelled() = !isCurrentRun() || (callback == null && received) || (single && delivered)
        override fun controls(details: String) = Unit
        override fun event(message: String) = Unit

        override fun mode(id: String, label: String) {
            if (!cancelled()) modes[id] = label
        }

        override fun configured(
            modeId: String, ae: Int, exposure: LongArray, gain: LongArray, manual: Boolean, auto: Boolean
        ) {
            if (cancelled()) return
            check(!::snapshot.isInitialized && modeId in modes &&
                (request.modeId.isEmpty() || request.modeId == modeId)) { "Unexpected USB camera mode" }
            // The bridge token embeds the negotiated source format and frame dimensions.
            val fields = modeId.split('/')
            require(fields.size == 6)
            source = fields[3]
            check(!request.rgb24 || source == "YUYV" || source == "MJPEG") { "USB mode has no color" }
            val width = fields[4].substringBefore('x').toInt()
            val height = fields[4].substringAfter('x').toInt()
            require(width in 1..4096 && height in 1..3072) { "Invalid USB frame dimensions" }
            info = CameraInfo(name, identity, width, height, maxBitDepth = 16)
            snapshot = UvcReadback(
                modeId, ae, manual, auto, UvcControl.from(exposure), UvcControl.from(gain), token, request.exposurePlan,
                if (request.rgb24) PixelFormat.RGB24 else PixelFormat.MONO16
            )
            check((request.ae != 1 || ae == 1 || ae == 4) &&
                (request.ae != 2 || ae == 2 || ae == 8) &&
                (request.exposureUs == null || snapshot.exposure.current == request.exposureUs) &&
                (request.gain == null || snapshot.gain.current == request.gain.toLong())) { "Unconfirmed USB camera settings" }
            // AE/mode changes and STREAMON may change the range or reset controls.
            // Never publish an exposure plan the confirmed stream cannot reproduce.
            request.exposurePlan?.let { plan ->
                check(snapshot.plan(modeId, plan.requestedUs) == plan) { "USB exposure plan changed" }
            }
            plannedMaxExposureUs = snapshot.maxPlannedExposureUs()
        }

        // Called only while holding the camera monitor, after the first image decoded.
        fun publish() {
            cameraInfo = info
            supportedNativeReadoutModes = modes.map { CameraNativeReadoutMode(it.key, it.value) }
            maxMonoExposureUs = plannedMaxExposureUs
            lastCaptureError = null
            verified.value = snapshot
            ready.countDown()
        }

        override fun frame(
            data: ByteArray, format: String, width: Int, height: Int, sequence: Long, monotonicNs: Long, metadata: String
        ) {
            if (cancelled()) return
            check(::snapshot.isInitialized && source == format && width == info.sensorWidth &&
                height == info.sensorHeight) { "Unexpected USB frame layout" }
            if (sequence <= lastSequence || sequence !in 0..0xffff_ffffL ||
                monotonicNs <= lastReceipt || monotonicNs > nowNs()) return
            lastReceipt = monotonicNs
            lastSequence = sequence
            val pixels = when (format) {
                "MONO8", "YUYV" -> data // Rust already packed the visible luma or RGB bytes.
                "MJPEG" -> if (data.size in 1..16 * 1024 * 1024)
                    (decodeJpeg ?: jpeg::decode)(data, width, height, request.rgb24) else null
                else -> null
            }
            val samples = if (request.rgb24) 3 else 1
            check(pixels != null && pixels.size == width * height * samples) { "Invalid USB preview image" }
            if (!received) synchronized(this@UvcCamera) {
                if (cancelled()) return
                received = true
                // YUYV carries video-range luma. The JPEG decoder returns full-range RGB.
                val code = metadata.substringAfter("transfer=", "").substringBefore(' ').toIntOrNull()
                    ?.takeIf { it in 0..7 } ?: 0
                transfer = if (source == "YUYV") code or 0x100 else code
                if (callback != null) publish()
            }
            if (callback == null || cancelled()) return
            val plan = request.exposurePlan
            val output = if (plan != null && plan.isStacked) {
                val group = burst ?: UvcBurst(plan.frames, width, height, transfer, burstApi).also { burst = it }
                group.accept(pixels, monotonicNs, single) ?: return
            } else {
                if (single) {
                    val first = baseline
                    if (first == null) {
                        baseline = pixels
                        return
                    }
                    if (first.contentEquals(pixels)) return
                } else if (delivering.get()) return
                if (request.rgb24) pixels else burstApi.linear(pixels, width, height, transfer)
            }
            val layout = snapshot.pixelFormat
            check(output != null && output.size == width * height * layout.bytesPerPixel) { "Invalid USB exposure layout" }
            if (cancelled()) return
            val frame = FrameData(output, width, height, layout, frameIds.incrementAndGet(),
                System.currentTimeMillis(), captureGeneration = token)
            if (!delivered) {
                delivered = true
                FileLogger.i("UvcCamera", "First exposure generation=$token mode=${snapshot.modeId} " +
                    "output=$layout ae=${snapshot.ae} gain=${snapshot.gain.current} transfer=$transfer " +
                    "hardwareUs=${snapshot.exposure.current} maximumUs=${snapshot.exposure.max} " +
                    "plan=$plan elapsedNs=${monotonicNs - startedNs}")
            }
            if (single) {
                callback.onFrame(frame)
            } else if (delivering.compareAndSet(false, true)) {
                // Software AE can synchronously write and verify a new setting.
                // Keep the USB reader available and bound delivery to one callback.
                scope.launch {
                    try {
                        if (isCurrentRun()) callback.onFrame(frame)
                    } catch (failure: Exception) {
                        val report = synchronized(this@UvcCamera) {
                            if (desired !== this@Run) false else {
                                lastCaptureError = failure.message ?: "USB image delivery failed"
                                retire()
                                true
                            }
                        }
                        if (report) onError(lastCaptureError.orEmpty())
                    } finally {
                        delivering.set(false)
                    }
                }
            }
        }
    }

    private companion object {
        val frameIds = AtomicLong()
    }
}
