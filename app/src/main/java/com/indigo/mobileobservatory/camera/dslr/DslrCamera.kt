package com.indigo.mobileobservatory.camera.dslr

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import com.indigo.mobileobservatory.camera.Camera
import com.indigo.mobileobservatory.camera.CameraInfo
import com.indigo.mobileobservatory.camera.CameraStillCaptureCapable
import com.indigo.mobileobservatory.camera.CropInfo
import com.indigo.mobileobservatory.camera.DslrStillFormat
import com.indigo.mobileobservatory.camera.DslrStillResult
import com.indigo.mobileobservatory.camera.FloatRange
import com.indigo.mobileobservatory.camera.FrameCallback
import com.indigo.mobileobservatory.camera.GainCapability
import com.indigo.mobileobservatory.camera.GainPreset
import com.indigo.mobileobservatory.camera.GainValueNormalizer
import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.camera.Roi
import com.indigo.mobileobservatory.util.FileLogger
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DslrCamera : Camera, CameraStillCaptureCapable {
    private val _isOpen = MutableStateFlow(false)
    private val _isCapturing = MutableStateFlow(false)
    private val ptpLock = Any()
    private val stillCaptureLock = Any()
    @Volatile private var stillCaptureActive = false

    private var connection: UsbDeviceConnection? = null
    private var transport: PtpTransport? = null
    private var session: PtpSession? = null
    private var deviceInfo: PtpDeviceInfo? = null
    private var vendorProps: Set<Int> = emptySet()

    private var isoDesc: PtpPropertyDesc? = null
    private var shutterDesc: PtpPropertyDesc? = null
    private var nikonShutterDesc: PtpPropertyDesc? = null
    private var programModeDesc: PtpPropertyDesc? = null
    private var compressionDesc: PtpPropertyDesc? = null
    private var recordingMediaDesc: PtpPropertyDesc? = null

    private var enteredHostMode: Boolean = false
    private var savedProgramMode: Long? = null
    override var bulbSupported: Boolean = false
        private set
    private var desiredTimedShutterNative: Long? = null
    private var desiredNikonRationalShutter: Long? = null

    private var liveViewOps: NikonLiveViewOps? = null
    @Volatile private var liveViewRequested = false
    @Volatile private var cancelStillRequested = false
    private var liveViewThread: Thread? = null
    private var frameCallback: FrameCallback? = null
    private var nextFrameId = 0L

    override val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()
    override val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()
    override var cameraInfo: CameraInfo? = null
        private set

    override var exposureRange: FloatRange = FloatRange(125f, 30_000_000f, 10_000f)
        private set
    override var gainRange: FloatRange = FloatRange(100f, 100f, 100f)
        private set
    override var gainCapability: GainCapability =
        GainValueNormalizer.isoCapability(listOf(100f), 100f)
        private set

    override var currentExposureUs: Float = 10_000f
        private set
    override var currentGain: Float = 100f
        private set
    override var currentPixelFormat: PixelFormat = PixelFormat.RGB24
        private set
    override var supportedPixelFormats: List<PixelFormat> = listOf(PixelFormat.RGB24)
        private set
    override var currentRoi: Roi = Roi(0, 0, 640, 424)
        private set
    override var cropInfo: CropInfo = CropInfo(0, 0, 640, 424)
        private set
    override var hwExposureMaxUs: Float = 30_000_000f
        private set
    internal var openFailure: String? = null
        private set
    override var longExposureEnabled: Boolean = false
    override val supportsHostRoi: Boolean = false
    override val recordsLiveViewAsScience: Boolean = false
    override val stillCaptureSupported: Boolean = true
    override val supportedStillFormats: List<DslrStillFormat> = listOf(
        DslrStillFormat.JPEG,
        DslrStillFormat.RAW,
        DslrStillFormat.JPEG_PLUS_RAW
    )

    fun open(usbDevice: UsbDevice, usbConnection: UsbDeviceConnection): Boolean {
        close()
        openFailure = null
        val endpoints = DslrUsb.findPtpInterface(usbDevice)
        if (endpoints == null) {
            openFailure = "No PTP still-image interface found."
            usbConnection.close()
            return false
        }
        return try {
            val ptp = PtpTransport(usbConnection, endpoints)
            connection = usbConnection
            transport = ptp
            ptp.claim()

            var openedInfo: PtpDeviceInfo? = null
            var lastOpenError: Throwable? = null
            for (attempt in 1..2) {
                if (attempt > 1) {
                    // Attempt 1 performs a clean PTP OpenSession (no USB class reset / halt clear,
                    // which desynchronizes data toggles on healthy Nikon D610 / Z 6 / D5000 bodies).
                    // Attempt 2 runs transport-level recovery only if Attempt 1 failed.
                    ptp.recoverTransport()
                }
                val candidateSession = PtpSession(ptp)
                session = candidateSession
                val result = runCatching { candidateSession.open() }
                openedInfo = result.getOrNull()
                if (openedInfo != null) break
                lastOpenError = result.exceptionOrNull()
                if (candidateSession.isSessionOpen) {
                    runCatching { candidateSession.close() }
                }
                FileLogger.w(
                    TAG,
                    "Nikon PTP open attempt $attempt failed: ${lastOpenError?.message}"
                )
            }
            val info = openedInfo ?: throw (
                lastOpenError ?: PtpException("Nikon PTP produced no device information")
            )
            val activeSession = session ?: throw PtpException("Nikon PTP session unavailable")
            openWithSession(
                activeSession,
                info,
                fallbackName = DslrUsb.displayName(usbDevice),
                usbSerial = runCatching { usbDevice.serialNumber }.getOrNull(),
                fallbackSerial = "NIKON-${usbDevice.productId.toString(16)}-${usbDevice.deviceId}",
                vid = usbDevice.vendorId,
                pid = usbDevice.productId
            )
            true
        } catch (error: Throwable) {
            FileLogger.e(TAG, "PTP open failed: ${error.message}", error)
            openFailure = describeOpenFailure(error)
            restoreHostStateQuietly()
            session?.takeIf { it.isSessionOpen }?.let { openSession ->
                runCatching { openSession.close() }
            }
            releaseQuietly()
            false
        }
    }

    /** Testable entry point for exercising Nikon initialization & capture over a simulated PtpWire. */
    internal fun openForTest(
        wire: PtpWire,
        fallbackName: String = "Nikon PTP",
        usbSerial: String? = null,
        fallbackSerial: String = "NIKON-TEST"
    ): Boolean {
        close()
        openFailure = null
        return try {
            val candidateSession = PtpSession(wire)
            session = candidateSession
            val info = candidateSession.open()
            openWithSession(
                candidateSession,
                info,
                fallbackName = fallbackName,
                usbSerial = usbSerial,
                fallbackSerial = fallbackSerial,
                vid = PtpConstants.NIKON_VENDOR_ID,
                pid = 0
            )
            true
        } catch (error: Throwable) {
            openFailure = describeOpenFailure(error)
            restoreHostStateQuietly()
            runCatching { session?.close() }
            releaseQuietly()
            false
        }
    }

    private fun openWithSession(
        ptpSession: PtpSession,
        info: PtpDeviceInfo,
        fallbackName: String,
        usbSerial: String?,
        fallbackSerial: String,
        vid: Int,
        pid: Int
    ) {
        deviceInfo = info
        liveViewOps = NikonLiveView.detect(info)
        val modelTitle = info.model.trim().let { model ->
            when {
                model.isEmpty() -> fallbackName
                model.startsWith("Nikon", ignoreCase = true) -> model
                else -> "Nikon $model"
            }
        }
        val cleanSerial = NikonSerialNumber.clean(info.serialNumber, usbSerial, fallbackSerial)
        cameraInfo = CameraInfo(
            name = modelTitle,
            serialNumber = cleanSerial,
            sensorWidth = 640,
            sensorHeight = 424,
            maxBitDepth = 14,
            sensorName = info.model.trim().ifBlank { fallbackName }
        )
        synchronized(ptpLock) {
            vendorProps = ptpSession.nikonVendorProperties()
            recoverNikonBodyState(ptpSession, info)
            enterNikonHostManualModeIfNeeded(info, ptpSession)
            dumpProbe(vid, pid, info, ptpSession)
            // Drain any initial event queue so capture waits start from a clean slate.
            ptpSession.nikonEvents()
        }
        _isOpen.value = true
    }

    fun markDisconnected() {
        cancelStillRequested = true
        liveViewRequested = false
        _isCapturing.value = false
        _isOpen.value = false
        enteredHostMode = false
        savedProgramMode = null
        session = null
        transport = null
        connection = null
        deviceInfo = null
    }

    override fun close() {
        cancelStillRequested = true
        stopCapture()
        synchronized(ptpLock) {
            restoreHostStateQuietly()
            runCatching { session?.close() }
        }
        releaseQuietly()
        _isOpen.value = false
    }

    override fun startCapture(callback: FrameCallback) {
        stopCapture()
        frameCallback = callback
        liveViewRequested = true
        _isCapturing.value = true
        val ops = liveViewOps
        val ptpSession = session
        if (ops == null || ptpSession == null) {
            FileLogger.w(TAG, "No Nikon Live View opcodes available")
            _isCapturing.value = false
            return
        }
        liveViewThread = Thread({
            var lvStartedOnBody = false
            try {
                val started = synchronized(ptpLock) {
                    ensureTimedShutterForLiveView(ptpSession)
                    var res = ptpSession.operation(ops.start)
                    if (res.responseCode == PtpConstants.RC_NIKON_INVALID_STATUS ||
                        res.responseCode == PtpConstants.RC_DEVICE_BUSY ||
                        res.responseCode == PtpConstants.RC_NIKON_BUFFER_NOT_AVAILABLE ||
                        res.responseCode == PtpConstants.RC_NIKON_BULB_RELEASE_BUSY
                    ) {
                        // Recover from leftover unread SDRAM image (0xD1A4 bit 0x1000) or Bulb state (0x8000 / 0xA200)
                        recoverNikonBodyState(ptpSession, deviceInfo)
                        ensureTimedShutterForLiveView(ptpSession, forceDefaultTimed = true)
                        res = ptpSession.operation(ops.start)
                    }
                    if (res.ok || res.responseCode == PtpConstants.RC_DEVICE_BUSY) {
                        ptpSession.waitForNikonReady(maxWaitMs = 1_800L, pollIntervalMs = 60L)
                    }
                    res
                }
                if (!started.ok && started.responseCode != PtpConstants.RC_DEVICE_BUSY) {
                    // Check 0xD1A4 LiveViewProhibit reason if available for diagnostics.
                    val prohibit = synchronized(ptpLock) {
                        if (hasAnyProperty(PtpConstants.PROP_NIKON_LIVE_VIEW_PROHIBIT)) {
                            runCatching {
                                PtpPropertyDesc.decodeValue(
                                    PtpConstants.TYPE_UINT32,
                                    ptpSession.getPropertyValue(PtpConstants.PROP_NIKON_LIVE_VIEW_PROHIBIT).data
                                )
                            }.getOrNull()
                        } else null
                    }
                    FileLogger.w(
                        TAG,
                        "StartLiveView failed rc=0x${started.responseCode.toString(16)} " +
                            "prohibit=0x${prohibit?.toString(16) ?: "n/a"}"
                    )
                    return@Thread
                }
                lvStartedOnBody = true
                while (liveViewRequested && _isOpen.value) {
                    val frameTickStartMs = System.nanoTime() / 1_000_000L
                    try {
                        val image = synchronized(ptpLock) {
                            if (!liveViewRequested || !_isOpen.value) null
                            else ptpSession.operation(ops.getImage, timeoutMs = LIVE_VIEW_FRAME_TIMEOUT_MS)
                        } ?: break
                        if (!image.ok) {
                            if (image.responseCode == PtpConstants.RC_NIKON_NOT_LIVE_VIEW) {
                                FileLogger.w(TAG, "Camera exited Live View on body (0xA00B)")
                                lvStartedOnBody = false
                                break
                            }
                            Thread.sleep(45)
                            continue
                        }
                        val jpeg = PtpJpeg.extract(image.data)
                        if (jpeg == null) {
                            Thread.sleep(25)
                            continue
                        }
                        val frame = JpegLiveViewDecoder.decode(jpeg, nextFrameId++) ?: continue
                        applyLiveViewGeometry(frame.width, frame.height)
                        frameCallback?.onFrame(frame)
                        if (transport != null && liveViewRequested) {
                            val elapsedMs = (System.nanoTime() / 1_000_000L) - frameTickStartMs
                            val sleepMs = LIVE_VIEW_FRAME_INTERVAL_MS - elapsedMs
                            if (sleepMs > 2L) Thread.sleep(sleepMs)
                        }
                    } catch (error: Throwable) {
                        if (!liveViewRequested) break
                        FileLogger.w(TAG, "Live View frame failed: ${error.message}")
                        Thread.sleep(80)
                    }
                }
            } catch (error: Throwable) {
                if (liveViewRequested) {
                    FileLogger.e(TAG, "Live View loop failed: ${error.message}", error)
                }
            } finally {
                if (lvStartedOnBody && _isOpen.value) {
                    synchronized(ptpLock) {
                        runCatching {
                            ptpSession.operation(ops.end)
                            ptpSession.waitForNikonReady(maxWaitMs = 1_000L, pollIntervalMs = 50L)
                        }
                    }
                }
                _isCapturing.value = false
            }
        }, "DslrLiveView").apply {
            isDaemon = true
            start()
        }
    }

    override fun stopCapture() {
        liveViewRequested = false
        liveViewThread?.join(5_000)
        liveViewThread = null
        _isCapturing.value = false
        frameCallback = null
    }

    override fun setExposureTime(us: Float) {
        val requestedUs = us.coerceAtLeast(1f)
        val desc = shutterDesc
        val nikonDesc = nikonShutterDesc
        val isBulbRequest = bulbSupported && requestedUs > hwExposureMaxUs * 1.02f

        if (isBulbRequest) {
            // Keep Bulb exposure target in host state; do NOT write 0xFFFFFFFF (Bulb) while
            // Live View is running because Nikon DSLRs prohibit Live View (0xA004 / 0x8000) in Bulb.
            currentExposureUs = requestedUs
            exposureRange = exposureRange.copy(current = currentExposureUs)
            return
        }

        val native = if (desc != null) {
            PtpExposureTime.fromMicroseconds(requestedUs, desc.enumValues)
        } else {
            requestedUs.toLong()
        }
        desiredTimedShutterNative = native
        val rational = if (nikonDesc != null) {
            PtpExposureTime.nikonRationalFromMicroseconds(requestedUs, nikonDesc.enumValues)
        } else null
        if (rational != null) {
            desiredNikonRationalShutter = rational
        }

        currentExposureUs = when {
            desc != null -> PtpExposureTime.toMicroseconds(native, desc.enumValues)
            rational != null -> PtpExposureTime.nikonRationalToMicroseconds(rational) ?: requestedUs
            else -> requestedUs
        }
        exposureRange = exposureRange.copy(current = currentExposureUs)

        val ptpSession = session ?: return
        // Never block for 20+ seconds on ptpLock while a still exposure / 24 MB RAW download is running;
        // desiredTimedShutterNative is already updated and will apply automatically on the next shot.
        if (stillCaptureActive) return
        val lvActive = _isCapturing.value
        synchronized(ptpLock) {
            if (!lvActive) {
                ptpSession.waitForNikonReady(maxWaitMs = 600L, pollIntervalMs = 40L)
            }
            if (desc != null && desc.writable) {
                try {
                    ptpSession.setPropertyValue(desc.code, desc.dataType, native)
                    shutterDesc = desc.copy(currentValue = native)
                    return
                } catch (error: Throwable) {
                    val rc = (error as? PtpException)?.responseCode
                    if (lvActive && (rc == PtpConstants.RC_DEVICE_BUSY || rc == 0xA004 || rc == 0x200F)) {
                        // Some Nikon DSLRs lock 0x500D while the reflex mirror is up in Live View;
                        // desiredTimedShutterNative is applied automatically in captureStill().
                        return
                    }
                    FileLogger.w(TAG, "Set 0x500D shutter failed: ${error.message}")
                }
            }
            if (nikonDesc != null && nikonDesc.writable && rational != null) {
                try {
                    ptpSession.setPropertyValue(nikonDesc.code, nikonDesc.dataType, rational)
                    nikonShutterDesc = nikonDesc.copy(currentValue = rational)
                } catch (error: Throwable) {
                    val rc = (error as? PtpException)?.responseCode
                    if (!lvActive || (rc != PtpConstants.RC_DEVICE_BUSY && rc != 0xA004 && rc != 0x200F)) {
                        FileLogger.w(TAG, "Set 0xD100 Nikon shutter failed: ${error.message}")
                    }
                }
            }
        }
    }

    override fun setGain(value: Float) {
        val normalized = GainValueNormalizer.normalize(gainCapability, value)
        currentGain = normalized
        gainRange = FloatRange(gainCapability.min, gainCapability.max, currentGain)
        val desc = isoDesc ?: return
        if (!desc.writable) return
        val ptpSession = session ?: return
        if (stillCaptureActive) return
        synchronized(ptpLock) {
            try {
                ptpSession.setPropertyValue(desc.code, desc.dataType, normalized.toLong())
                val read = ptpSession.getPropertyValue(desc.code)
                currentGain = PtpPropertyDesc.decodeValue(desc.dataType, read.data).toFloat()
                gainRange = FloatRange(gainCapability.min, gainCapability.max, currentGain)
            } catch (error: Throwable) {
                FileLogger.w(TAG, "Set ISO failed: ${error.message}")
            }
        }
    }

    override fun captureStill(format: DslrStillFormat, outputDir: File): DslrStillResult =
        captureStill(format, outputDir) {}

    override fun captureStill(
        format: DslrStillFormat,
        outputDir: File,
        onPhase: (com.indigo.mobileobservatory.camera.DslrExposurePhase) -> Unit
    ): DslrStillResult =
        synchronized(stillCaptureLock) {
            stillCaptureActive = true
            try {
                captureStillLocked(format, outputDir, onPhase)
            } finally {
                stillCaptureActive = false
            }
        }

    private fun captureStillLocked(
        format: DslrStillFormat,
        outputDir: File,
        onPhase: (com.indigo.mobileobservatory.camera.DslrExposurePhase) -> Unit
    ): DslrStillResult {
        val ptpSession = session ?: error("PTP session is closed")
        val info = deviceInfo ?: error("PTP device info unavailable")
        val captureStartMs = System.currentTimeMillis()
        val resumeLiveView = liveViewRequested
        val callback = frameCallback
        stopCapture()
        cancelStillRequested = false
        outputDir.mkdirs()

        var previousCompression: Pair<PtpPropertyDesc, Long>? = null
        var previousMedia: Pair<PtpPropertyDesc, Long>? = null
        var previousTimedShutter: Pair<PtpPropertyDesc, Long>? = null
        var previousAfMode: Pair<PtpPropertyDesc, Long>? = null
        var useSdram =
            info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA) ||
                info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM)

        try {
            val useBulb = bulbSupported && currentExposureUs > hwExposureMaxUs * 1.02f
            val expectedExposureMs = (currentExposureUs / 1000f).toLong().coerceAtLeast(1L)

            var beforeHandles: Set<Long> = synchronized(ptpLock) {
                // ZWO-style self-healing preflight: clear any leftover Bulb (0xA200) or unread SDRAM buffer (0x90C3(0)).
                recoverNikonBodyState(ptpSession, info)

                // 1) Ensure image quality (0x5004) includes the requested still format (JPEG / RAW / both).
                refreshCompressionDesc(ptpSession, info)
                val compDesc = compressionDesc
                val overrideComp = NikonCompression.chooseOverride(compDesc, format)
                if (compDesc != null && overrideComp != null) {
                    val origVal = compDesc.currentValue
                    if (setPropertyWithBusyRetry(ptpSession, compDesc.code, compDesc.dataType, overrideComp)) {
                        previousCompression = compDesc to origVal
                        FileLogger.i(TAG, "Temporarily switched 0x5004 compression $origVal -> $overrideComp for $format")
                    }
                }

                // 2) ZWO ASIAIR strategy: ALWAYS capture directly to camera SDRAM (0xD10B = 1) when supported,
                // bypassing slow/full SD cards (which stall 15-25s on 24+ MB .NEF writes).
                if (useSdram) {
                    refreshRecordingMediaDesc(ptpSession)
                    val mediaDesc = recordingMediaDesc
                    if (mediaDesc != null && mediaDesc.currentValue != PtpConstants.NIKON_MEDIA_SDRAM) {
                        val origMedia = mediaDesc.currentValue
                        if (setPropertyWithBusyRetry(
                                ptpSession,
                                mediaDesc.code,
                                mediaDesc.dataType,
                                PtpConstants.NIKON_MEDIA_SDRAM
                            )
                        ) {
                            previousMedia = mediaDesc to origMedia
                        }
                    }
                }

                // 3) Apply exact still shutter speed now that Live View has stopped and mirror is down.
                val sDesc = shutterDesc
                val nDesc = nikonShutterDesc
                if (useBulb) {
                    if (sDesc != null && sDesc.writable) {
                        val safeRestore = when {
                            PtpExposureTime.isTimedValue(sDesc.currentValue) -> sDesc.currentValue
                            desiredTimedShutterNative != null -> desiredTimedShutterNative!!
                            else -> PtpExposureTime.fromMicroseconds(33_333f, sDesc.enumValues)
                        }
                        if (!setPropertyWithBusyRetry(ptpSession, sDesc.code, sDesc.dataType, PtpConstants.SHUTTER_BULB)) {
                            error("Failed to set Nikon shutter 0x500D to Bulb (0xFFFFFFFF)")
                        }
                        shutterDesc = sDesc.copy(currentValue = PtpConstants.SHUTTER_BULB)
                        previousTimedShutter = sDesc to safeRestore
                    } else if (nDesc != null && nDesc.writable) {
                        val origRat = nDesc.currentValue
                        if (setPropertyWithBusyRetry(ptpSession, nDesc.code, nDesc.dataType, PtpConstants.SHUTTER_BULB)) {
                            nikonShutterDesc = nDesc.copy(currentValue = PtpConstants.SHUTTER_BULB)
                            previousTimedShutter = nDesc to origRat
                        }
                    }
                    ptpSession.waitForNikonReady(maxWaitMs = 600L, pollIntervalMs = 40L)
                } else {
                    if (sDesc != null && sDesc.writable) {
                        val targetNative = desiredTimedShutterNative
                            ?: PtpExposureTime.fromMicroseconds(currentExposureUs, sDesc.enumValues)
                        if (setPropertyWithBusyRetry(ptpSession, sDesc.code, sDesc.dataType, targetNative)) {
                            shutterDesc = sDesc.copy(currentValue = targetNative)
                        } else {
                            FileLogger.w(TAG, "Still capture 0x500D write failed for target=$targetNative")
                        }
                    } else if (nDesc != null && nDesc.writable) {
                        val targetRat = desiredNikonRationalShutter
                            ?: PtpExposureTime.nikonRationalFromMicroseconds(currentExposureUs, nDesc.enumValues)
                        if (targetRat != null &&
                            setPropertyWithBusyRetry(ptpSession, nDesc.code, nDesc.dataType, targetRat)
                        ) {
                            nikonShutterDesc = nDesc.copy(currentValue = targetRat)
                        }
                    }
                    ptpSession.waitForNikonReady(maxWaitMs = 600L, pollIntervalMs = 40L)
                }

                ptpSession.nikonEvents()
                if (useSdram) emptySet() else ptpSession.allObjectHandles().toSet()
            }

            FileLogger.i(
                TAG,
                "Starting still capture format=$format expMs=$expectedExposureMs bulb=$useBulb sdram=$useSdram iso=${currentGain.toInt()}"
            )

            val pendingHandles = ArrayDeque<Long>()
            val seenHandles = HashSet<Long>()

            // 4) Trigger shutter actuation.
            if (useBulb) {
                triggerBulbExposure(
                    ptpSession = ptpSession,
                    info = info,
                    useSdram = useSdram,
                    durationMs = expectedExposureMs.coerceAtLeast(100L),
                    onPhase = onPhase
                )
            } else {
                val cmdTimeoutMs = (expectedExposureMs + 30_000L).coerceIn(15_000L, 660_000L).toInt()
                var shutterOpenedMonotonicMs = System.nanoTime() / 1_000_000L
                val notifyShutterAttempt: () -> Unit = {
                    val nowMono = System.nanoTime() / 1_000_000L
                    shutterOpenedMonotonicMs = nowMono
                    onPhase(
                        com.indigo.mobileobservatory.camera.DslrExposurePhase.Integrating(
                            durationMs = expectedExposureMs,
                            startedAtMonotonicMs = nowMono
                        )
                    )
                }
                val captureRes = synchronized(ptpLock) {
                    var res = triggerTimedCapture(ptpSession, info, useSdram, cmdTimeoutMs, notifyShutterAttempt)
                    if (res.responseCode == PtpConstants.RC_NIKON_OUT_OF_FOCUS) {
                        // 0xA002 means AF failed and NO photo was taken (e.g. legacy D5000/D90 0x90C0 on telescope/night sky).
                        // Switch 0xD161 temporarily to Manual Focus (4) and re-trigger immediately.
                        previousAfMode = forceManualFocusIfWritable(ptpSession)
                        res = triggerTimedCapture(ptpSession, info, useSdram, cmdTimeoutMs, notifyShutterAttempt)
                    }
                    if (!res.ok && useSdram && res.responseCode == PtpConstants.RC_OPERATION_NOT_SUPPORTED) {
                        // Body rejected SDRAM capture opcodes; fall back cleanly to card capture.
                        useSdram = false
                        beforeHandles = ptpSession.allObjectHandles().toSet()
                        res = triggerTimedCapture(ptpSession, info, useSdram = false, cmdTimeoutMs = cmdTimeoutMs, onAttempt = notifyShutterAttempt)
                    }
                    // Capture any immediate event queued synchronously
                    collectCapturedEvents(ptpSession, beforeHandles, seenHandles, pendingHandles)
                    res
                }
                val triggerElapsedMs = ((System.nanoTime() / 1_000_000L) - shutterOpenedMonotonicMs).coerceAtLeast(0L)
                if (!captureRes.ok) {
                    onPhase(com.indigo.mobileobservatory.camera.DslrExposurePhase.ReadingOut)
                    if (captureRes.responseCode == PtpConstants.RC_NIKON_OUT_OF_FOCUS) {
                        error("Camera autofocus failed (0xA002); switch lens/camera focus mode to MF")
                    }
                    error(
                        "Camera rejected shutter trigger: 0x${captureRes.responseCode.toString(16)} " +
                            "after ${triggerElapsedMs}ms"
                    )
                }
                // Silent integration window on real USB hardware: keep USB bus completely quiet while
                // the shutter is open integrating starlight (avoids USB polling glitches during long timed shots).
                if (transport != null && pendingHandles.isEmpty()) {
                    val quietSleepMs = expectedExposureMs - triggerElapsedMs - 80L
                    if (quietSleepMs > 80L) {
                        sleepQuietlyCancellable(quietSleepMs)
                        if (cancelStillRequested) {
                            synchronized(ptpLock) { terminateNikonBulbQuietly(ptpSession, info) }
                        }
                    }
                }
                onPhase(com.indigo.mobileobservatory.camera.DslrExposurePhase.ReadingOut)
            }

            // 5) Sequential handle discovery & download.
            // Note: In Nikon SDRAM RAW+JPEG mode, the camera emits 0xC101 for Handle 1 (JPEG) first, and ONLY
            // emits 0xC101 for Handle 2 (.NEF RAW) ~5 ms AFTER Handle 1 has been read from SDRAM!
            val postReadoutWaitMs = maxOf(25_000L, expectedExposureMs + 20_000L)
            val expectedCount = if (format == DslrStillFormat.JPEG_PLUS_RAW) 2 else 1
            val stamp = System.currentTimeMillis()
            var savedJpeg: File? = null
            var savedRaw: File? = null
            var downloadedCount = 0

            for (slot in 0 until expectedCount) {
                val slotWaitMs = if (slot == 0) postReadoutWaitMs else 5_000L
                val handle = awaitNextCapturedHandle(
                    ptpSession = ptpSession,
                    before = beforeHandles,
                    useSdram = useSdram,
                    seenHandles = seenHandles,
                    pendingHandles = pendingHandles,
                    waitMs = slotWaitMs
                )
                if (handle == null) {
                    if (slot == 0) {
                        error("Timed out waiting for captured ${format.name} image from camera")
                    }
                    break
                }
                downloadedCount++

                synchronized(ptpLock) {
                    if (!useSdram) {
                        ptpSession.waitForNikonReady(maxWaitMs = 8_000L, pollIntervalMs = 100L)
                    }
                    val objInfo = ptpSession.getObjectInfo(handle)
                    val bytes = ptpSession.getObject(
                        handle = handle,
                        timeoutMs = 90_000,
                        expectedSize = objInfo?.objectCompressedSize ?: 0L
                    )
                    if (useSdram) {
                        // Safe cleanup (no-op 0x2013 if 0x1009 already auto-freed SDRAM handle).
                        ptpSession.deleteObject(handle)
                    }

                    // Classify strictly by actual file magic bytes + filename (Nikon D610 SDRAM reports
                    // fmt=0x3800 even on 24 MB `DSC_0000.NEF` files, whose real bytes start with `4D 4D 00 2A`).
                    val isRawMagic = PtpJpeg.isTiffRawHeader(bytes)
                    val isJpegMagic = PtpJpeg.isJpegHeader(bytes)
                    val isJpegObject = isJpegMagic || (!isRawMagic && objInfo?.isJpeg == true)

                    FileLogger.i(
                        TAG,
                        "Downloaded handle=0x${handle.toString(16)} fname='${objInfo?.filename.orEmpty()}' " +
                            "bytes=${bytes.size} jpeg=$isJpegObject rawMagic=$isRawMagic"
                    )

                    if (isJpegObject && format != DslrStillFormat.RAW) {
                        val jpegBytes = PtpJpeg.extract(bytes) ?: bytes
                        val file = File(outputDir, "dslr-$stamp.jpg")
                        file.writeBytes(jpegBytes)
                        savedJpeg = file
                    } else if (!isJpegObject && format != DslrStillFormat.JPEG) {
                        val ext = objInfo?.filename
                            ?.substringAfterLast('.', "")
                            ?.lowercase()
                            ?.takeIf { it in setOf("nef", "nrw", "dng", "tif", "tiff") }
                            ?: "nef"
                        val file = File(outputDir, "dslr-$stamp.$ext")
                        file.writeBytes(bytes)
                        savedRaw = file
                    } else if (format == DslrStillFormat.JPEG && !isJpegObject) {
                        // Body returned a RAW NEF even though JPEG was requested: extract full embedded preview JPEG!
                        val embedded = PtpJpeg.extract(bytes)
                            ?: error("Camera is set to RAW-only mode and returned no embedded JPEG")
                        val file = File(outputDir, "dslr-$stamp.jpg")
                        file.writeBytes(embedded)
                        savedJpeg = file
                    }
                }
            }

            if (format == DslrStillFormat.JPEG_PLUS_RAW && savedJpeg == null && savedRaw != null) {
                runCatching { PtpJpeg.extract(savedRaw!!.readBytes()) }.getOrNull()?.let { embedded ->
                    val file = File(outputDir, "dslr-$stamp.jpg")
                    file.writeBytes(embedded)
                    savedJpeg = file
                }
            }
            if (downloadedCount == 0) {
                error("Timed out waiting for captured ${format.name} image from camera")
            }
            if (format == DslrStillFormat.JPEG && savedJpeg == null) {
                error("Camera did not produce a JPEG image")
            }
            if (format == DslrStillFormat.RAW && savedRaw == null) {
                error("Camera did not produce a RAW (NEF) image; check camera Image Quality setting")
            }

            FileLogger.i(
                TAG,
                "Completed still capture format=$format totalMs=${System.currentTimeMillis() - captureStartMs} " +
                    "jpeg=${savedJpeg?.length() ?: 0}B raw=${savedRaw?.length() ?: 0}B"
            )

            return DslrStillResult(
                jpegFile = savedJpeg,
                rawFile = savedRaw,
                iso = currentGain.toInt(),
                exposureUs = currentExposureUs.toLong(),
                bulb = useBulb
            )
        } finally {
            synchronized(ptpLock) {
                if (useSdram) {
                    runCatching { ptpSession.flushNikonSdram() }
                }
                previousAfMode?.let { (desc, orig) ->
                    runCatching { ptpSession.setPropertyValue(desc.code, desc.dataType, orig) }
                }
                previousTimedShutter?.let { (desc, orig) ->
                    runCatching {
                        ptpSession.setPropertyValue(desc.code, desc.dataType, orig)
                        if (desc.code == PtpConstants.PROP_EXPOSURE_TIME) {
                            shutterDesc = desc.copy(currentValue = orig)
                        } else if (desc.code == PtpConstants.PROP_NIKON_SHUTTER_SPEED) {
                            nikonShutterDesc = desc.copy(currentValue = orig)
                        }
                    }
                }
                previousMedia?.let { (desc, orig) ->
                    runCatching { ptpSession.setPropertyValue(desc.code, desc.dataType, orig) }
                }
                previousCompression?.let { (desc, orig) ->
                    runCatching { ptpSession.setPropertyValue(desc.code, desc.dataType, orig) }
                }
                if (useSdramCleanupNeeded(info)) {
                    runCatching {
                        ptpSession.waitForNikonReady(maxWaitMs = 1_000L)
                        ptpSession.nikonEvents()
                    }
                }
            }
            if (resumeLiveView && callback != null && _isOpen.value) {
                startCapture(callback)
            }
        }
    }

    override fun setPixelFormat(format: PixelFormat) = Unit
    override fun setRoi(roi: Roi) = Unit
    override fun resetRoi() = Unit
    override fun recycleBuffer(buf: ByteArray) = Unit

    private fun useSdramCleanupNeeded(info: PtpDeviceInfo): Boolean =
        info.hasOperation(PtpConstants.OC_NIKON_DEVICE_READY)

    private fun recoverNikonBodyState(ptpSession: PtpSession, info: PtpDeviceInfo?) {
        if (info == null) return
        if (info.hasOperation(PtpConstants.OC_NIKON_DEVICE_READY)) {
            val rdy = ptpSession.nikonDeviceReady()
            if (rdy == PtpConstants.RC_NIKON_BULB_RELEASE_BUSY) {
                FileLogger.w(TAG, "Camera was in BulbReleaseBusy (0xA200); terminating via 0x920C")
                terminateNikonBulbQuietly(ptpSession, info)
                ptpSession.waitForNikonReady(maxWaitMs = 5_000L, pollIntervalMs = 80L)
            }
        }
        if (info.hasOperation(PtpConstants.OC_NIKON_DELETE_IMAGES_IN_SDRAM)) {
            ptpSession.flushNikonSdram()
        }
        ptpSession.waitForNikonReady(maxWaitMs = 1_200L, pollIntervalMs = 50L)
        ptpSession.nikonEvents()
    }

    private fun terminateNikonBulbQuietly(ptpSession: PtpSession, info: PtpDeviceInfo): PtpResult {
        if (!info.hasOperation(PtpConstants.OC_NIKON_TERMINATE_CAPTURE)) {
            return PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
        }
        var last = PtpResult(PtpConstants.RC_DEVICE_BUSY)
        repeat(6) { attempt ->
            var res = runCatching {
                ptpSession.operation(PtpConstants.OC_NIKON_TERMINATE_CAPTURE, longArrayOf(0L, 0L))
            }.getOrNull()
            if (res != null && (
                    res.responseCode == PtpConstants.RC_PARAMETER_NOT_SUPPORTED ||
                        res.responseCode == PtpConstants.RC_INVALID_PARAMETER
                    )
            ) {
                res = runCatching {
                    ptpSession.operation(PtpConstants.OC_NIKON_TERMINATE_CAPTURE)
                }.getOrNull()
            }
            if (res != null) {
                last = res
                if (res.ok || res.responseCode != PtpConstants.RC_DEVICE_BUSY) {
                    return res
                }
            }
            if (attempt < 5) Thread.sleep(80L)
        }
        return last
    }

    private fun forceManualFocusIfWritable(ptpSession: PtpSession): Pair<PtpPropertyDesc, Long>? {
        if (!hasAnyProperty(PtpConstants.PROP_NIKON_AF_MODE)) return null
        val afDesc = runCatching {
            ptpSession.getPropertyDesc(PtpConstants.PROP_NIKON_AF_MODE)
        }.getOrNull() ?: return null
        if (!afDesc.writable || afDesc.currentValue == PtpConstants.NIKON_AF_MODE_MANUAL) return null
        val orig = afDesc.currentValue
        return if (runCatching {
                ptpSession.setPropertyValue(afDesc.code, afDesc.dataType, PtpConstants.NIKON_AF_MODE_MANUAL)
                ptpSession.waitForNikonReady(maxWaitMs = 400L)
            }.isSuccess
        ) {
            FileLogger.i(TAG, "Switched 0xD161 AFMode $orig -> 4 (MF) after 0xA002 OutOfFocus")
            afDesc to orig
        } else null
    }

    /**
     * Right after EndLiveView (0x9202), Nikon DSLRs report DeviceReady (0x90C8) == 0x2001 in 1 ms
     * even while the physical reflex mirror is still swinging down (~150-220 ms), causing property
     * writes or 0x9207/0x90C0 triggers to return 0x2019 (DeviceBusy) or 0xA004 (InvalidStatus).
     */
    private fun setPropertyWithBusyRetry(
        ptpSession: PtpSession,
        code: Int,
        dataType: Int,
        value: Long,
        maxAttempts: Int = 12,
        delayMs: Long = 90L
    ): Boolean {
        repeat(maxAttempts) { attempt ->
            try {
                ptpSession.setPropertyValue(code, dataType, value)
                return true
            } catch (err: Throwable) {
                val rc = (err as? PtpException)?.responseCode
                val transient = rc == PtpConstants.RC_DEVICE_BUSY || rc == PtpConstants.RC_NIKON_INVALID_STATUS
                if (!transient || attempt == maxAttempts - 1) return false
                Thread.sleep(delayMs)
            }
        }
        return false
    }

    private fun retryTriggerWhileMirrorSettling(
        ptpSession: PtpSession,
        useSdram: Boolean,
        maxAttempts: Int = 15,
        delayMs: Long = 110L,
        op: () -> PtpResult
    ): PtpResult {
        var last = PtpResult(PtpConstants.RC_DEVICE_BUSY)
        repeat(maxAttempts) { attempt ->
            val res = op()
            last = res
            if (res.ok) return res
            val transient = res.responseCode == PtpConstants.RC_DEVICE_BUSY ||
                res.responseCode == PtpConstants.RC_NIKON_BUFFER_NOT_AVAILABLE ||
                res.responseCode == PtpConstants.RC_NIKON_INVALID_STATUS
            if (!transient || attempt == maxAttempts - 1) return res
            if (useSdram && res.responseCode == PtpConstants.RC_NIKON_BUFFER_NOT_AVAILABLE) {
                ptpSession.flushNikonSdram()
            }
            Thread.sleep(delayMs)
            ptpSession.waitForNikonReady(maxWaitMs = 600L, pollIntervalMs = 40L)
        }
        return last
    }

    private fun triggerTimedCapture(
        ptpSession: PtpSession,
        info: PtpDeviceInfo,
        useSdram: Boolean,
        cmdTimeoutMs: Int,
        onAttempt: () -> Unit = {}
    ): PtpResult {
        if (useSdram) {
            // Primary ZWO-equivalent Nikon opcode (D5100/D600/D610/D750/D810A/D850/D6/Z-series):
            // 0x9207(0xFFFFFFFF = skip AF, 0x0001 = SDRAM), retrying across ~180 ms post-LiveView mirror settle.
            if (info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA)) {
                val res = retryTriggerWhileMirrorSettling(ptpSession, useSdram = true) {
                    onAttempt()
                    ptpSession.operation(
                        PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                        longArrayOf(0xFFFFFFFFL, 0x0001L),
                        timeoutMs = cmdTimeoutMs
                    )
                }
                if (res.ok) return res
                if (res.responseCode != PtpConstants.RC_OPERATION_NOT_SUPPORTED &&
                    !info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM)
                ) {
                    return res
                }
            }
            // Secondary / pre-2011 Nikon DSLR SDRAM opcode (D300/D700/D90/D5000 & mock test harnesses):
            // Try 1-param 0x90C0(0xFFFFFFFF = no AF on D610/D7000+) first, then 0-param 0x90C0() for D90/D5000.
            if (info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM)) {
                return retryTriggerWhileMirrorSettling(ptpSession, useSdram = true) {
                    onAttempt()
                    var res = ptpSession.operation(
                        PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM,
                        longArrayOf(0xFFFFFFFFL),
                        timeoutMs = cmdTimeoutMs
                    )
                    if (res.responseCode == PtpConstants.RC_PARAMETER_NOT_SUPPORTED ||
                        res.responseCode == PtpConstants.RC_INVALID_PARAMETER
                    ) {
                        onAttempt()
                        res = ptpSession.operation(
                            PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_SDRAM,
                            timeoutMs = cmdTimeoutMs
                        )
                    }
                    res
                }
            }
        }

        if (info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA)) {
            val res = retryTriggerWhileMirrorSettling(ptpSession, useSdram = false) {
                onAttempt()
                ptpSession.operation(
                    PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                    longArrayOf(0xFFFFFFFFL, 0x0000L),
                    timeoutMs = cmdTimeoutMs
                )
            }
            if (res.ok) return res
        }
        return if (info.hasOperation(PtpConstants.OC_INITIATE_CAPTURE)) {
            retryTriggerWhileMirrorSettling(ptpSession, useSdram = false) {
                onAttempt()
                ptpSession.operation(
                    PtpConstants.OC_INITIATE_CAPTURE,
                    longArrayOf(0L, 0L),
                    timeoutMs = cmdTimeoutMs
                )
            }
        } else {
            PtpResult(PtpConstants.RC_OPERATION_NOT_SUPPORTED)
        }
    }

    private fun triggerBulbExposure(
        ptpSession: PtpSession,
        info: PtpDeviceInfo,
        useSdram: Boolean,
        durationMs: Long,
        onPhase: (com.indigo.mobileobservatory.camera.DslrExposurePhase) -> Unit = {}
    ) {
        if (!info.hasOperation(PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA) ||
            !info.hasOperation(PtpConstants.OC_NIKON_TERMINATE_CAPTURE)
        ) {
            error("This Nikon body does not expose USB PTP Bulb opcodes (0x9207 / 0x920C); max USB exposure is 30s")
        }
        val mediaParam = if (useSdram) 0x0001L else 0x0000L
        val started = synchronized(ptpLock) {
            retryTriggerWhileMirrorSettling(ptpSession, useSdram = useSdram) {
                ptpSession.operation(
                    PtpConstants.OC_NIKON_INITIATE_CAPTURE_REC_IN_MEDIA,
                    longArrayOf(0xFFFFFFFFL, mediaParam)
                )
            }
        }
        if (!started.ok) {
            error("Nikon Bulb start failed: 0x${started.responseCode.toString(16)}")
        }
        onPhase(
            com.indigo.mobileobservatory.camera.DslrExposurePhase.Integrating(
                durationMs = durationMs,
                startedAtMonotonicMs = System.nanoTime() / 1_000_000L
            )
        )
        try {
            sleepQuietlyCancellable(durationMs)
        } finally {
            synchronized(ptpLock) {
                val term = terminateNikonBulbQuietly(ptpSession, info)
                if (!term.ok) {
                    FileLogger.w(TAG, "Nikon Bulb TerminateCapture (0x920C) returned 0x${term.responseCode.toString(16)}")
                }
            }
            onPhase(com.indigo.mobileobservatory.camera.DslrExposurePhase.ReadingOut)
        }
    }

    private fun sleepQuietlyCancellable(durationMs: Long) {
        val endAt = System.currentTimeMillis() + durationMs
        while (System.currentTimeMillis() < endAt && !cancelStillRequested && _isOpen.value) {
            val remain = (endAt - System.currentTimeMillis()).coerceAtMost(100L)
            if (remain > 0) Thread.sleep(remain)
        }
    }

    private fun collectCapturedEvents(
        ptpSession: PtpSession,
        before: Set<Long>,
        seenHandles: MutableSet<Long>,
        pendingHandles: ArrayDeque<Long>
    ): Boolean {
        var sawSdramComplete = false
        for (ev in ptpSession.nikonEvents()) {
            when (ev.code) {
                PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM -> {
                    val h = if (ev.param != 0L) ev.param else PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE
                    if (seenHandles.add(h)) pendingHandles.addLast(h)
                }
                PtpConstants.EVENT_OBJECT_ADDED -> {
                    if (ev.param != 0L && ev.param !in before && seenHandles.add(ev.param)) {
                        pendingHandles.addLast(ev.param)
                    }
                }
                PtpConstants.EVENT_NIKON_CAPTURE_COMPLETE_REC_IN_SDRAM -> {
                    sawSdramComplete = true
                }
            }
        }
        return sawSdramComplete
    }

    private fun awaitNextCapturedHandle(
        ptpSession: PtpSession,
        before: Set<Long>,
        useSdram: Boolean,
        seenHandles: MutableSet<Long>,
        pendingHandles: ArrayDeque<Long>,
        waitMs: Long
    ): Long? {
        if (pendingHandles.isNotEmpty()) {
            synchronized(ptpLock) {
                ptpSession.waitForNikonReady(maxWaitMs = 2_000L, pollIntervalMs = 50L)
            }
            return pendingHandles.removeFirst()
        }
        val deadline = System.currentTimeMillis() + waitMs
        var sawSdramComplete = false
        while (System.currentTimeMillis() < deadline && !cancelStillRequested) {
            var deviceReady: Boolean
            synchronized(ptpLock) {
                val rdyRc = ptpSession.nikonDeviceReady()
                deviceReady = (rdyRc == PtpConstants.RC_OK) ||
                    (rdyRc != PtpConstants.RC_DEVICE_BUSY && rdyRc != PtpConstants.RC_NIKON_BULB_RELEASE_BUSY)
                if (collectCapturedEvents(ptpSession, before, seenHandles, pendingHandles)) {
                    sawSdramComplete = true
                }
                if (pendingHandles.isEmpty() && useSdram && sawSdramComplete && deviceReady) {
                    if (ptpSession.getObjectInfo(PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE) != null &&
                        seenHandles.add(PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE)
                    ) {
                        pendingHandles.addLast(PtpConstants.NIKON_SDRAM_DEFAULT_HANDLE)
                    }
                }
                if (pendingHandles.isEmpty() && !useSdram && deviceReady) {
                    val handles = runCatching { ptpSession.allObjectHandles() }.getOrDefault(emptyList())
                    for (h in handles) {
                        if (h !in before && seenHandles.add(h)) {
                            pendingHandles.addLast(h)
                        }
                    }
                }
            }
            if (pendingHandles.isNotEmpty() && deviceReady) {
                return pendingHandles.removeFirst()
            }
            Thread.sleep(75L)
        }
        return if (pendingHandles.isNotEmpty()) pendingHandles.removeFirst() else null
    }

    private fun applyLiveViewGeometry(width: Int, height: Int) {
        if (currentRoi.width == width && currentRoi.height == height) return
        currentRoi = Roi(0, 0, width, height)
        cropInfo = CropInfo(0, 0, width, height)
        val info = cameraInfo
        if (info != null) {
            cameraInfo = info.copy(sensorWidth = width, sensorHeight = height)
        }
    }

    private fun hasAnyProperty(code: Int): Boolean =
        deviceInfo?.hasProperty(code) == true || code in vendorProps

    /**
     * Enters Nikon Host Mode (0x90C2 param=1) when supported and unlocks Manual (0x500E=1)
     * if the camera's physical mode dial is on U1/U2/U3/A/P/S (verified on Nikon Z 6 & D610).
     */
    private fun enterNikonHostManualModeIfNeeded(info: PtpDeviceInfo, ptpSession: PtpSession) {
        enteredHostMode = false
        savedProgramMode = null
        if (info.hasOperation(PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE)) {
            val res = runCatching {
                ptpSession.operation(PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE, longArrayOf(1L))
            }.getOrNull()
            if (res?.ok == true) {
                enteredHostMode = true
                FileLogger.i(TAG, "Entered Nikon Host Mode (0x90C2=1)")
            } else if (res != null) {
                FileLogger.i(TAG, "Nikon ChangeCameraMode(1) returned 0x${res.responseCode.toString(16)}")
            }
        }
        if (info.hasProperty(PtpConstants.PROP_EXPOSURE_PROGRAM_MODE)) {
            val modeDesc = runCatching {
                ptpSession.getPropertyDesc(PtpConstants.PROP_EXPOSURE_PROGRAM_MODE)
            }.getOrNull()
            programModeDesc = modeDesc
            if (modeDesc != null &&
                modeDesc.currentValue != PtpConstants.EXPOSURE_PROGRAM_MANUAL &&
                (modeDesc.writable || enteredHostMode)
            ) {
                val previous = modeDesc.currentValue
                if (runCatching {
                        ptpSession.setPropertyValue(
                            modeDesc.code,
                            modeDesc.dataType,
                            PtpConstants.EXPOSURE_PROGRAM_MANUAL
                        )
                        ptpSession.waitForNikonReady(maxWaitMs = 400L)
                    }.isSuccess
                ) {
                    savedProgramMode = previous
                    FileLogger.i(TAG, "Switched ExposureProgramMode 0x500E $previous -> 1 (Manual)")
                }
            }
        }
    }

    private fun restoreHostStateQuietly() {
        val ptpSession = session ?: return
        if (!ptpSession.isSessionOpen) return
        val prevMode = savedProgramMode
        val modeDesc = programModeDesc
        if (prevMode != null && modeDesc != null) {
            runCatching {
                ptpSession.setPropertyValue(modeDesc.code, modeDesc.dataType, prevMode)
            }
        }
        savedProgramMode = null
        if (enteredHostMode) {
            runCatching {
                ptpSession.operation(PtpConstants.OC_NIKON_CHANGE_CAMERA_MODE, longArrayOf(0L))
            }
        }
        enteredHostMode = false
    }

    private fun ensureTimedShutterForLiveView(
        ptpSession: PtpSession,
        forceDefaultTimed: Boolean = false
    ) {
        val sDesc = shutterDesc ?: return
        if (!sDesc.writable || sDesc.enumValues.isEmpty()) return
        val liveBodyVal = runCatching {
            PtpPropertyDesc.decodeValue(
                sDesc.dataType,
                ptpSession.getPropertyValue(sDesc.code).data
            )
        }.getOrDefault(sDesc.currentValue)
        if (!forceDefaultTimed && PtpExposureTime.isTimedValue(liveBodyVal)) {
            return
        }
        val safeTimed = if (!forceDefaultTimed && desiredTimedShutterNative != null &&
            PtpExposureTime.isTimedValue(desiredTimedShutterNative!!)
        ) {
            desiredTimedShutterNative!!
        } else {
            PtpExposureTime.fromMicroseconds(33_333f, sDesc.enumValues)
        }
        if (runCatching {
                ptpSession.setPropertyValue(sDesc.code, sDesc.dataType, safeTimed)
                shutterDesc = sDesc.copy(currentValue = safeTimed)
                ptpSession.waitForNikonReady(maxWaitMs = 500L, pollIntervalMs = 40L)
            }.isSuccess
        ) {
            FileLogger.i(
                TAG,
                "Switched body 0x500D from non-timed 0x${(liveBodyVal and 0xFFFFFFFFL).toString(16)} " +
                    "to timed $safeTimed so Nikon Live View is permitted"
            )
        }
    }

    private fun refreshCompressionDesc(ptpSession: PtpSession, info: PtpDeviceInfo) {
        if (!info.hasProperty(PtpConstants.PROP_COMPRESSION_SETTING)) return
        compressionDesc = runCatching {
            ptpSession.getPropertyDesc(PtpConstants.PROP_COMPRESSION_SETTING)
        }.getOrNull()
    }

    private fun refreshRecordingMediaDesc(ptpSession: PtpSession) {
        if (!hasAnyProperty(PtpConstants.PROP_NIKON_RECORDING_MEDIA)) return
        recordingMediaDesc = runCatching {
            ptpSession.getPropertyDesc(PtpConstants.PROP_NIKON_RECORDING_MEDIA)
        }.getOrNull()
    }

    private fun dumpProbe(vid: Int, pid: Int, info: PtpDeviceInfo, ptpSession: PtpSession) {
        FileLogger.i(
            TAG,
            "PTP DeviceInfo VID=0x${vid.toString(16)} " +
                "PID=0x${pid.toString(16)} " +
                "manufacturer=${info.manufacturer} model=${info.model} " +
                "version=${info.deviceVersion} serial=${info.serialNumber} " +
                "std=0x${info.standardVersion.toString(16)} " +
                "vendorExt=0x${info.vendorExtensionId.toString(16)}/${info.vendorExtensionVersion} " +
                "(${info.vendorExtensionDesc}) vendorProps=${vendorProps.size}"
        )
        FileLogger.i(TAG, "PTP operations: ${formatCodes(info.operations)}")
        FileLogger.i(TAG, "PTP properties: ${formatCodes(info.properties)}")
        FileLogger.i(TAG, "Live View ops: $liveViewOps")

        probeProperty(ptpSession, PtpConstants.PROP_EXPOSURE_INDEX, "ISO") { desc ->
            isoDesc = desc
            val values = desc.enumValues.filter { it in 25L..3_280_000L }.map { it.toFloat() }
            if (values.isNotEmpty()) {
                val hiPresets = values.filter { it >= 12_800f }.map { GainPreset(it, "Hi") }
                gainCapability = GainValueNormalizer.isoCapability(
                    allowedValues = values,
                    current = desc.currentValue.toFloat(),
                    writable = desc.writable,
                    presets = hiPresets
                )
                currentGain = GainValueNormalizer.normalize(gainCapability, desc.currentValue.toFloat())
                gainRange = FloatRange(gainCapability.min, gainCapability.max, currentGain)
            }
            FileLogger.i(
                TAG,
                "ISO writable=${desc.writable} current=${desc.currentValue} " +
                    "allowed=${desc.enumValues.joinToString()}"
            )
        }

        probeProperty(ptpSession, PtpConstants.PROP_EXPOSURE_TIME, "shutter") { desc ->
            shutterDesc = desc
            bulbSupported = bulbSupported || PtpExposureTime.hasBulb(desc.enumValues)
            val times = desc.enumValues.filter(PtpExposureTime::isTimedValue)
            if (times.isNotEmpty()) {
                hwExposureMaxUs = times.maxOf { PtpExposureTime.toMicroseconds(it, times) }
                desiredTimedShutterNative = if (PtpExposureTime.isTimedValue(desc.currentValue)) {
                    desc.currentValue
                } else {
                    PtpExposureTime.fromMicroseconds(33_333f, times)
                }
                currentExposureUs = PtpExposureTime.toMicroseconds(desiredTimedShutterNative!!, times)
                exposureRange = FloatRange(
                    times.minOf { PtpExposureTime.toMicroseconds(it, times) },
                    hwExposureMaxUs,
                    currentExposureUs
                )
            }
            FileLogger.i(
                TAG,
                "Shutter writable=${desc.writable} bulb=$bulbSupported current=${desc.currentValue} " +
                    "timedCount=${times.size}"
            )
        }

        probeProperty(ptpSession, PtpConstants.PROP_NIKON_SHUTTER_SPEED, "nikonShutter") { desc ->
            nikonShutterDesc = desc
            bulbSupported = bulbSupported || PtpExposureTime.hasBulb(desc.enumValues)
            if (shutterDesc == null) {
                val usList = desc.enumValues.mapNotNull(PtpExposureTime::nikonRationalToMicroseconds)
                if (usList.isNotEmpty()) {
                    hwExposureMaxUs = usList.max()
                    currentExposureUs = PtpExposureTime.nikonRationalToMicroseconds(desc.currentValue)
                        ?: usList.last()
                    exposureRange = FloatRange(usList.min(), hwExposureMaxUs, currentExposureUs)
                }
            }
        }

        refreshCompressionDesc(ptpSession, info)
        refreshRecordingMediaDesc(ptpSession)

        probeProperty(ptpSession, PtpConstants.PROP_F_NUMBER, "aperture") { desc ->
            FileLogger.i(
                TAG,
                "Aperture writable=${desc.writable} current=${desc.currentValue} " +
                    "allowed=${desc.enumValues.joinToString()}"
            )
        }
    }

    private fun probeProperty(
        ptpSession: PtpSession,
        code: Int,
        label: String,
        onDesc: (PtpPropertyDesc) -> Unit
    ) {
        if (!hasAnyProperty(code)) {
            return
        }
        try {
            onDesc(ptpSession.getPropertyDesc(code))
        } catch (error: Throwable) {
            FileLogger.w(TAG, "Failed to read $label (0x${code.toString(16)}): ${error.message}")
        }
    }

    private fun releaseQuietly() {
        liveViewRequested = false
        enteredHostMode = false
        savedProgramMode = null
        runCatching { transport?.release() }
        runCatching { connection?.close() }
        transport = null
        session = null
        connection = null
        deviceInfo = null
        vendorProps = emptySet()
        isoDesc = null
        shutterDesc = null
        nikonShutterDesc = null
        desiredTimedShutterNative = null
        desiredNikonRationalShutter = null
        programModeDesc = null
        compressionDesc = null
        recordingMediaDesc = null
        liveViewOps = null
    }

    private fun describeOpenFailure(error: Throwable): String {
        val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return when ((error as? PtpException)?.responseCode) {
            PtpConstants.RC_INVALID_TRANSACTION_ID ->
                "$message. Reconnect the USB cable and retry."
            PtpConstants.RC_SESSION_ALREADY_OPEN ->
                "$message. Close other camera applications, then reconnect USB."
            PtpConstants.RC_DEVICE_BUSY ->
                "$message. Wait for the camera to become idle, or reconnect USB."
            else -> message
        }
    }

    private fun formatCodes(codes: List<Int>): String =
        codes.joinToString { "0x${it.toString(16)}" }

    companion object {
        private const val TAG = "DslrCamera"
        private const val LIVE_VIEW_FRAME_TIMEOUT_MS = 1_200
        private const val LIVE_VIEW_FRAME_INTERVAL_MS = 32L
    }
}
