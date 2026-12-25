package com.indigo.mobileobservatory.camera

import com.indigo.mobileobservatory.util.FileLogger
import galaxy.Device
import galaxy.EnumDefineSet
import galaxy.ExceptionSet
import galaxy.RawImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val DAHENG_FRAME_NATIVE_OK = 0

internal object DahengFrameNative {
    val available: Boolean = try {
        System.loadLibrary("imaging_codec_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    external fun normalizeCrop(
        source: ByteArray,
        destination: ByteArray,
        sourceWidth: Int,
        sourceHeight: Int,
        payloadSize: Int,
        cropX: Int,
        cropY: Int,
        outputWidth: Int,
        outputHeight: Int,
        bytesPerPixel: Int
    ): Int

    @JvmStatic
    external fun accumulatorCreate(): Long

    @JvmStatic
    external fun accumulatorReset(handle: Long)

    @JvmStatic
    external fun accumulatorRelease(handle: Long)

    @JvmStatic
    external fun accumulatorAddFrame(
        handle: Long,
        source: ByteArray,
        destination: ByteArray,
        sourceWidth: Int,
        sourceHeight: Int,
        payloadSize: Int,
        cropX: Int,
        cropY: Int,
        outputWidth: Int,
        outputHeight: Int,
        bytesPerPixel: Int,
        subCount: Int
    ): Int
}

/**
 * Strict 1:1 mapping between unpacked Galaxy SDK pixel formats and [PixelFormat].
 * Packed formats (`*_P`, `*_PACKED`), planar formats, BGR/YUV/YCbCr, and unknown values return
 * null so unsupported payloads are never misread with an incompatible byte layout.
 */
internal object DahengPixelFormatMapper {
    fun fromSdkValue(sdkValue: Int): PixelFormat? {
        val entry = try {
            EnumDefineSet.PixelFormatEntry.valueOf(sdkValue)
        } catch (_: Exception) {
            null
        }
        return fromEntry(entry)
    }

    fun fromEntry(entry: EnumDefineSet.PixelFormatEntry?): PixelFormat? = when (entry) {
        EnumDefineSet.PixelFormatEntry.MONO8 -> PixelFormat.MONO8
        EnumDefineSet.PixelFormatEntry.MONO10 -> PixelFormat.MONO10
        EnumDefineSet.PixelFormatEntry.MONO12 -> PixelFormat.MONO12
        EnumDefineSet.PixelFormatEntry.MONO14 -> PixelFormat.MONO14
        EnumDefineSet.PixelFormatEntry.MONO16 -> PixelFormat.MONO16
        EnumDefineSet.PixelFormatEntry.BAYER_RG8 -> PixelFormat.BAYER_RG8
        EnumDefineSet.PixelFormatEntry.BAYER_GR8 -> PixelFormat.BAYER_GR8
        EnumDefineSet.PixelFormatEntry.BAYER_GB8 -> PixelFormat.BAYER_GB8
        EnumDefineSet.PixelFormatEntry.BAYER_BG8 -> PixelFormat.BAYER_BG8
        EnumDefineSet.PixelFormatEntry.BAYER_RG10 -> PixelFormat.BAYER_RG10
        EnumDefineSet.PixelFormatEntry.BAYER_GR10 -> PixelFormat.BAYER_GR10
        EnumDefineSet.PixelFormatEntry.BAYER_GB10 -> PixelFormat.BAYER_GB10
        EnumDefineSet.PixelFormatEntry.BAYER_BG10 -> PixelFormat.BAYER_BG10
        EnumDefineSet.PixelFormatEntry.BAYER_RG12 -> PixelFormat.BAYER_RG12
        EnumDefineSet.PixelFormatEntry.BAYER_GR12 -> PixelFormat.BAYER_GR12
        EnumDefineSet.PixelFormatEntry.BAYER_GB12 -> PixelFormat.BAYER_GB12
        EnumDefineSet.PixelFormatEntry.BAYER_BG12 -> PixelFormat.BAYER_BG12
        EnumDefineSet.PixelFormatEntry.BAYER_RG14 -> PixelFormat.BAYER_RG14
        EnumDefineSet.PixelFormatEntry.BAYER_GR14 -> PixelFormat.BAYER_GR14
        EnumDefineSet.PixelFormatEntry.BAYER_GB14 -> PixelFormat.BAYER_GB14
        EnumDefineSet.PixelFormatEntry.BAYER_BG14 -> PixelFormat.BAYER_BG14
        EnumDefineSet.PixelFormatEntry.BAYER_RG16 -> PixelFormat.BAYER_RG16
        EnumDefineSet.PixelFormatEntry.BAYER_GR16 -> PixelFormat.BAYER_GR16
        EnumDefineSet.PixelFormatEntry.BAYER_GB16 -> PixelFormat.BAYER_GB16
        EnumDefineSet.PixelFormatEntry.BAYER_BG16 -> PixelFormat.BAYER_BG16
        EnumDefineSet.PixelFormatEntry.RGB8 -> PixelFormat.RGB24
        EnumDefineSet.PixelFormatEntry.RGB16 -> PixelFormat.RGB48
        else -> null
    }

    fun toEntry(format: PixelFormat): EnumDefineSet.PixelFormatEntry = when (format) {
        PixelFormat.MONO8 -> EnumDefineSet.PixelFormatEntry.MONO8
        PixelFormat.MONO10 -> EnumDefineSet.PixelFormatEntry.MONO10
        PixelFormat.MONO12 -> EnumDefineSet.PixelFormatEntry.MONO12
        PixelFormat.MONO14 -> EnumDefineSet.PixelFormatEntry.MONO14
        PixelFormat.MONO16 -> EnumDefineSet.PixelFormatEntry.MONO16
        PixelFormat.BAYER_RG8 -> EnumDefineSet.PixelFormatEntry.BAYER_RG8
        PixelFormat.BAYER_GR8 -> EnumDefineSet.PixelFormatEntry.BAYER_GR8
        PixelFormat.BAYER_GB8 -> EnumDefineSet.PixelFormatEntry.BAYER_GB8
        PixelFormat.BAYER_BG8 -> EnumDefineSet.PixelFormatEntry.BAYER_BG8
        PixelFormat.BAYER_RG10 -> EnumDefineSet.PixelFormatEntry.BAYER_RG10
        PixelFormat.BAYER_GR10 -> EnumDefineSet.PixelFormatEntry.BAYER_GR10
        PixelFormat.BAYER_GB10 -> EnumDefineSet.PixelFormatEntry.BAYER_GB10
        PixelFormat.BAYER_BG10 -> EnumDefineSet.PixelFormatEntry.BAYER_BG10
        PixelFormat.BAYER_RG12 -> EnumDefineSet.PixelFormatEntry.BAYER_RG12
        PixelFormat.BAYER_GR12 -> EnumDefineSet.PixelFormatEntry.BAYER_GR12
        PixelFormat.BAYER_GB12 -> EnumDefineSet.PixelFormatEntry.BAYER_GB12
        PixelFormat.BAYER_BG12 -> EnumDefineSet.PixelFormatEntry.BAYER_BG12
        PixelFormat.BAYER_RG14 -> EnumDefineSet.PixelFormatEntry.BAYER_RG14
        PixelFormat.BAYER_GR14 -> EnumDefineSet.PixelFormatEntry.BAYER_GR14
        PixelFormat.BAYER_GB14 -> EnumDefineSet.PixelFormatEntry.BAYER_GB14
        PixelFormat.BAYER_BG14 -> EnumDefineSet.PixelFormatEntry.BAYER_BG14
        PixelFormat.BAYER_RG16 -> EnumDefineSet.PixelFormatEntry.BAYER_RG16
        PixelFormat.BAYER_GR16 -> EnumDefineSet.PixelFormatEntry.BAYER_GR16
        PixelFormat.BAYER_GB16 -> EnumDefineSet.PixelFormatEntry.BAYER_GB16
        PixelFormat.BAYER_BG16 -> EnumDefineSet.PixelFormatEntry.BAYER_BG16
        PixelFormat.RGB24 -> EnumDefineSet.PixelFormatEntry.RGB8
        PixelFormat.RGB48 -> EnumDefineSet.PixelFormatEntry.RGB16
    }
}

class DahengCamera : Camera {

    companion object {
        private const val TAG = "DahengCamera"
        private const val DATA_STREAM_INDEX = 0
        private const val GET_IMAGE_TIMEOUT = 100
        private const val DB_PER_STOP = 6.0206f
    }

    private var device: Device? = null
    private var captureThread: Thread? = null
    private val running = AtomicBoolean(false)
    private val bufferPool = ConcurrentLinkedQueue<ByteArray>()
    override var roiMinWidth = 8; private set
    override var roiMinHeight = 8; private set
    override var roiWidthStep = 8; private set
    override var roiHeightStep = 8; private set
    override var roiOffsetXStep = 1; private set
    override var roiOffsetYStep = 1; private set

    private val _isOpen = MutableStateFlow(false)
    override val isOpen: StateFlow<Boolean> = _isOpen.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    override val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    override val isCaptureStopped: Boolean
        get() = !_isCapturing.value && captureThread?.isAlive != true

    @Volatile override var lastCaptureError: String? = null
        private set

    override var cameraInfo: CameraInfo? = null
        private set

    override var exposureRange: FloatRange = FloatRange(100f, 1_000_000f, 10_000f)
        private set

    override var gainRange: FloatRange = FloatRange(0f, 24f, 0f)
        private set

    override var gainCapability: GainCapability = GainCapability(
        min = 0f,
        max = 24f,
        defaultValue = 0f
    )
        private set
    private var gainIsDb = false

    override var currentExposureUs: Float = 10_000f
        private set

    override var currentGain: Float = 0f
        private set

    override var currentPixelFormat: PixelFormat = PixelFormat.MONO8
        private set

    override var supportedPixelFormats: List<PixelFormat> = listOf(PixelFormat.MONO8)
        private set

    override var currentRoi: Roi = Roi(0, 0, 1920, 1200)
        private set

    @Volatile override var cropInfo: CropInfo = CropInfo(0, 0, 1920, 1200)
        private set

    override var hwExposureMaxUs: Float = 1_000_000f
        private set

    @Volatile private var _longExposureEnabled: Boolean = false
    override var longExposureEnabled: Boolean
        get() = _longExposureEnabled
        set(value) {
            if (_longExposureEnabled != value) {
                _longExposureEnabled = value
                if (!value && longExposureMode) {
                    longExposureMode = false
                    resetLongExposureAccumulator()
                }
            }
        }
    override val supportsSoftwareStacking: Boolean = true
    override val softwareStackingProgress: Pair<Int, Int>?
        get() = if (longExposureMode) longExpoSubsDone.get() to longExpoSubCount.get() else null

    private val longExpoSubCount = AtomicInteger(1)
    private val longExpoSubsDone = AtomicInteger(0)
    @Volatile private var longExposureMode = false
    private val accumulatorLock = Any()
    private var accumulatorHandle: Long = 0L

    private var frameCallback: FrameCallback? = null

    fun open(device: Device, serialNumber: String): Boolean {
        try {
            if (!DahengFrameNative.available) {
                FileLogger.e(TAG, "Rust imaging_codec_jni library is unavailable")
                return false
            }
            this.device = device
            lastCaptureError = null
            FileLogger.i(TAG, "Opening camera SN=$serialNumber ...")

            val modelName = try { device.DeviceModelName.get() } catch (_: Exception) { "Unknown" }
            FileLogger.i(TAG, "Model: $modelName")

            val sensorModel = try {
                device.getStringFeature("SensorDescription")?.get()
            } catch (_: Exception) { null }
            FileLogger.i(TAG, "Sensor description from SDK: $sensorModel")

            if (!initializePixelFormat(device)) {
                FileLogger.e(TAG, "No supported unpacked Galaxy pixel format available")
                this.device = null
                return false
            }
            val maxBitDepth = supportedPixelFormats.maxOfOrNull { it.nativeBits }
                ?: currentPixelFormat.nativeBits

            // Normalize binning, decimation, and ROI origin before querying sensor size and ROI constraints.
            resetSamplingToNative(device)
            val widthFeature = device.getIntFeature("Width")
            val heightFeature = device.getIntFeature("Height")
            val offsetXFeature = runCatching { device.getIntFeature("OffsetX") }.getOrNull()
            val offsetYFeature = runCatching { device.getIntFeature("OffsetY") }.getOrNull()
            runCatching { offsetXFeature?.set(0) }
            runCatching { offsetYFeature?.set(0) }

            val sensorW = readPositiveIntFeature(device, "SensorWidth")
                ?: readPositiveIntFeature(device, "WidthMax")
                ?: widthFeature.getMax().toInt()
            val sensorH = readPositiveIntFeature(device, "SensorHeight")
                ?: readPositiveIntFeature(device, "HeightMax")
                ?: heightFeature.getMax().toInt()
            readRoiConstraints(widthFeature, heightFeature, offsetXFeature, offsetYFeature)

            cameraInfo = CameraInfo(
                name = modelName,
                serialNumber = serialNumber,
                sensorWidth = sensorW,
                sensorHeight = sensorH,
                maxBitDepth = maxBitDepth,
                sensorName = sensorModel ?: CameraInfo.lookupSensor(modelName)
            )

            try {
                val throughputLimit = device.getEnumFeature("DeviceLinkThroughputLimitMode")
                throughputLimit.set(0)
                FileLogger.i(TAG, "Disabled throughput limit")
            } catch (_: Exception) {
                FileLogger.w(TAG, "DeviceLinkThroughputLimitMode not available")
            }

            try { device.getEnumFeature("TriggerMode").set("Off") }
            catch (_: Exception) { FileLogger.w(TAG, "TriggerMode not available") }

            try { device.getEnumFeature("AcquisitionMode").set("Continuous") }
            catch (_: Exception) { FileLogger.w(TAG, "AcquisitionMode not available") }

            try { device.getEnumFeature("AcquisitionFrameRateMode").set("Off") }
            catch (_: Exception) { FileLogger.w(TAG, "AcquisitionFrameRateMode not available") }

            readExposureRange()
            readGainRange()
            FileLogger.i(TAG, "After config: hwExposureMaxUs=${hwExposureMaxUs.toInt()}, gain=${gainRange.min}-${gainRange.max}")

            if (hwExposureMaxUs <= 1_100_000f) {
                FileLogger.w(TAG, "hwExposureMaxUs limited at ${hwExposureMaxUs.toInt()}us")
            }

            // Reset ROI to full frame when writable, then read back actual hardware ROI.
            runCatching { offsetXFeature?.set(0) }
            runCatching { offsetYFeature?.set(0) }
            runCatching { widthFeature.set(widthFeature.getMax()) }
            runCatching { heightFeature.set(heightFeature.getMax()) }
            syncRoiFromDevice(device, sensorW, sensorH)

            synchronized(accumulatorLock) {
                if (accumulatorHandle == 0L) {
                    accumulatorHandle = DahengFrameNative.accumulatorCreate()
                } else {
                    DahengFrameNative.accumulatorReset(accumulatorHandle)
                }
            }
            longExpoSubsDone.set(0)

            _isOpen.value = true
            FileLogger.i(
                TAG,
                "Camera opened: $modelName ($serialNumber) ${sensorW}x${sensorH} " +
                    "fmt=${currentPixelFormat.name} roi=$currentRoi"
            )
            return true
        } catch (e: ExceptionSet) {
            FileLogger.e(TAG, "Failed to open camera (SDK): ${e.message}")
            this.device = null
            return false
        } catch (e: Throwable) {
            FileLogger.e(TAG, "Failed to open camera: ${e.message}", e)
            this.device = null
            return false
        }
    }

    override fun close() {
        stopCapture()
        synchronized(accumulatorLock) {
            if (accumulatorHandle != 0L) {
                DahengFrameNative.accumulatorRelease(accumulatorHandle)
                accumulatorHandle = 0L
            }
        }
        longExpoSubsDone.set(0)
        try {
            device?.streamOff()
        } catch (_: Exception) {}
        try {
            device?.closeDevice()
        } catch (_: Exception) {}
        device = null
        _isOpen.value = false
        cameraInfo = null
        FileLogger.i(TAG, "Camera closed")
    }

    private fun resetLongExposureAccumulator() {
        synchronized(accumulatorLock) {
            if (accumulatorHandle != 0L) {
                DahengFrameNative.accumulatorReset(accumulatorHandle)
            }
        }
        longExpoSubsDone.set(0)
    }

    override fun startCapture(callback: FrameCallback) {
        val dev = device ?: return
        if (!_isOpen.value) return
        if (!isCaptureStopped) return
        if (!DahengFrameNative.available) {
            lastCaptureError = "imaging_codec_jni unavailable"
            FileLogger.e(TAG, "startCapture aborted: imaging_codec_jni unavailable")
            return
        }

        frameCallback = callback
        lastCaptureError = null
        resetLongExposureAccumulator()

        try {
            dev.streamOn()
        } catch (e: ExceptionSet) {
            lastCaptureError = e.message ?: "streamOn failed"
            FileLogger.e(TAG, "streamOn failed: ${e.message}")
            return
        }

        running.set(true)
        captureThread = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            captureLoop()
        }, "DahengCapture").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }

        _isCapturing.value = true
        FileLogger.i(TAG, "Capture started")
    }

    override fun stopCapture() {
        if (!_isCapturing.value && captureThread == null) {
            resetLongExposureAccumulator()
            return
        }
        running.set(false)
        val reader = captureThread
        reader?.join(2000)
        if (reader?.isAlive != true) {
            captureThread = null
        }

        try {
            device?.streamOff()
        } catch (_: Exception) {}

        resetLongExposureAccumulator()
        _isCapturing.value = false
        frameCallback = null
        FileLogger.i(TAG, "Capture stopped")
    }

    override fun setExposureTime(us: Float) {
        val dev = device ?: return
        try {
            val hwMax = hwExposureMaxUs
            val softMax = if (longExposureEnabled) 300_000_000f else hwMax
            val clamped = us.coerceIn(exposureRange.min, softMax)
            currentExposureUs = clamped

            if (longExposureEnabled && clamped > hwMax) {
                val subCount = ((clamped + hwMax - 1) / hwMax).toInt().coerceAtLeast(2)
                val subUs = (clamped / subCount).coerceIn(exposureRange.min, hwMax)

                longExpoSubCount.set(subCount)
                resetLongExposureAccumulator()
                longExposureMode = true

                val feature = dev.getFloatFeature("ExposureTime")
                val setVal = subUs.toDouble().coerceAtLeast(feature.min)
                try {
                    feature.set(setVal)
                } catch (_: Exception) {
                    feature.set(setVal.coerceAtMost(feature.max))
                }
                FileLogger.i(TAG, "SetExposureTime: ${clamped.toInt()} us (long: $subCount subs x ${subUs.toInt()} us)")
            } else {
                longExposureMode = false
                resetLongExposureAccumulator()

                val feature = dev.getFloatFeature("ExposureTime")
                val setVal = clamped.toDouble().coerceAtLeast(feature.min)
                try {
                    feature.set(setVal)
                    currentExposureUs = setVal.toFloat()
                } catch (_: Exception) {
                    val hwClamped = setVal.coerceAtMost(feature.max)
                    feature.set(hwClamped)
                    currentExposureUs = hwClamped.toFloat()
                }
            }
        } catch (e: ExceptionSet) {
            FileLogger.e(TAG, "setExposureTime failed: ${e.message}")
        }
    }

    override fun setGain(value: Float) {
        val dev = device ?: return
        try {
            val feature = dev.getFloatFeature("Gain")
            val gain = GainValueNormalizer.normalize(gainCapability, value)
            feature.set(gain.toDouble().coerceIn(feature.min, feature.max))
            currentGain = GainValueNormalizer.normalize(gainCapability, feature.get().toFloat())
        } catch (e: ExceptionSet) {
            FileLogger.e(TAG, "setGain failed: ${e.message}")
        }
    }

    override fun gainDbEquivalent(value: Float): Float? = null

    override fun adjustGainForExposure(stops: Float): Float =
        if (gainIsDb) {
            GainValueNormalizer.normalize(gainCapability, currentGain + stops * DB_PER_STOP)
        } else {
            currentGain
        }

    override fun setPixelFormat(format: PixelFormat) {
        val dev = device ?: return
        val wasCapturing = _isCapturing.value
        val cb = frameCallback
        if (wasCapturing) stopCapture()

        try {
            val feature = dev.getEnumFeature("PixelFormat")
            val entry = DahengPixelFormatMapper.toEntry(format)
            feature.set(entry.value.toLong())
            val readback = DahengPixelFormatMapper.fromSdkValue(feature.get().toInt())
            if (readback != null) {
                currentPixelFormat = readback
                FileLogger.i(TAG, "PixelFormat set to ${readback.name} (requested ${format.name})")
            } else {
                FileLogger.w(TAG, "PixelFormat readback returned unsupported code after requesting ${format.name}")
            }
        } catch (e: ExceptionSet) {
            FileLogger.e(TAG, "setPixelFormat failed: ${e.message}")
            runCatching {
                val actual = DahengPixelFormatMapper.fromSdkValue(
                    dev.getEnumFeature("PixelFormat").get().toInt()
                )
                if (actual != null) currentPixelFormat = actual
            }
        }

        resetLongExposureAccumulator()
        cameraInfo?.let { info ->
            runCatching {
                readRoiConstraints(
                    dev.getIntFeature("Width"),
                    dev.getIntFeature("Height"),
                    runCatching { dev.getIntFeature("OffsetX") }.getOrNull(),
                    runCatching { dev.getIntFeature("OffsetY") }.getOrNull()
                )
            }
            syncRoiFromDevice(dev, info.sensorWidth, info.sensorHeight)
        }
        readGainRange()
        if (wasCapturing && cb != null) startCapture(cb)
    }

    private fun readPositiveIntFeature(dev: Device, name: String): Int? = runCatching {
        val feature = dev.getIntFeature(name)
        if (feature.isImplemented && feature.isReadable) {
            feature.get().toInt().takeIf { it > 0 }
        } else {
            null
        }
    }.getOrNull()

    private fun resetSamplingToNative(dev: Device) {
        for (name in listOf("BinningHorizontal", "BinningVertical", "DecimationHorizontal", "DecimationVertical")) {
            runCatching {
                val feature = dev.getIntFeature(name)
                if (feature.isImplemented && feature.isWritable && feature.get() != 1L) {
                    feature.set(1L)
                }
            }
        }
    }

    private fun readRoiConstraints(
        widthFeature: galaxy.FeatureSet.IntFeature,
        heightFeature: galaxy.FeatureSet.IntFeature,
        offsetXFeature: galaxy.FeatureSet.IntFeature?,
        offsetYFeature: galaxy.FeatureSet.IntFeature?
    ) {
        roiMinWidth = widthFeature.min.toInt().coerceAtLeast(8)
        roiMinHeight = heightFeature.min.toInt().coerceAtLeast(8)
        roiWidthStep = widthFeature.inc.toInt().coerceAtLeast(1)
        roiHeightStep = heightFeature.inc.toInt().coerceAtLeast(1)
        roiOffsetXStep = offsetXFeature?.inc?.toInt()?.coerceAtLeast(1) ?: 1
        roiOffsetYStep = offsetYFeature?.inc?.toInt()?.coerceAtLeast(1) ?: 1
    }

    private fun initializePixelFormat(dev: Device): Boolean {
        val formats = mutableListOf<PixelFormat>()
        val feature = try {
            dev.getEnumFeature("PixelFormat")
        } catch (e: Exception) {
            FileLogger.e(TAG, "PixelFormat feature unavailable: ${e.message}")
            return false
        }
        try {
            val range = feature.range
            if (range != null) {
                for (desc in range) {
                    val mapped = DahengPixelFormatMapper.fromSdkValue(desc.value.toInt())
                    if (mapped != null && mapped !in formats) formats.add(mapped)
                }
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "readSupportedPixelFormats: ${e.message}")
        }

        val currentRaw = runCatching { feature.get().toInt() }.getOrNull()
        var active = currentRaw?.let(DahengPixelFormatMapper::fromSdkValue)
        if (active == null && formats.isNotEmpty()) {
            val fallback = formats.first()
            try {
                feature.set(DahengPixelFormatMapper.toEntry(fallback).value.toLong())
                active = DahengPixelFormatMapper.fromSdkValue(feature.get().toInt())
                FileLogger.i(
                    TAG,
                    "Switched camera from unsupported pixel format 0x${currentRaw?.toString(16) ?: "?"} " +
                        "to ${active?.name ?: fallback.name}"
                )
            } catch (e: Exception) {
                FileLogger.e(TAG, "Failed to switch unsupported pixel format to ${fallback.name}: ${e.message}")
            }
        }
        if (active == null) return false
        if (active !in formats) formats.add(0, active)
        supportedPixelFormats = formats
        currentPixelFormat = active
        FileLogger.i(
            TAG,
            "PixelFormat current=${currentPixelFormat.name} supported=${supportedPixelFormats.joinToString { it.name }}"
        )
        return true
    }

    private fun syncRoiFromDevice(dev: Device, sensorW: Int, sensorH: Int) {
        val actualW = runCatching { dev.getIntFeature("Width").get().toInt() }
            .getOrDefault(sensorW)
            .coerceIn(1, sensorW)
        val actualH = runCatching { dev.getIntFeature("Height").get().toInt() }
            .getOrDefault(sensorH)
            .coerceIn(1, sensorH)
        val actualX = runCatching { dev.getIntFeature("OffsetX").get().toInt() }
            .getOrDefault(0)
            .coerceIn(0, (sensorW - actualW).coerceAtLeast(0))
        val actualY = runCatching { dev.getIntFeature("OffsetY").get().toInt() }
            .getOrDefault(0)
            .coerceIn(0, (sensorH - actualH).coerceAtLeast(0))
        currentRoi = Roi(actualX, actualY, actualW, actualH)
        cropInfo = CropInfo(0, 0, actualW, actualH)
    }

    override fun setRoi(roi: Roi) {
        val dev = device ?: return
        val info = cameraInfo ?: return
        val wasCapturing = _isCapturing.value
        val cb = frameCallback
        if (wasCapturing) stopCapture()

        try {
            val offsetXF = dev.getIntFeature("OffsetX")
            val offsetYF = dev.getIntFeature("OffsetY")
            val widthF = dev.getIntFeature("Width")
            val heightF = dev.getIntFeature("Height")

            val stepW = widthF.inc.coerceAtLeast(1)
            val stepH = heightF.inc.coerceAtLeast(1)
            val stepX = offsetXF.inc.coerceAtLeast(1)
            val stepY = offsetYF.inc.coerceAtLeast(1)

            val reqX = roi.x.coerceIn(0, info.sensorWidth - 1)
            val reqY = roi.y.coerceIn(0, info.sensorHeight - 1)
            val reqW = roi.width.coerceIn(1, info.sensorWidth - reqX)
            val reqH = roi.height.coerceIn(1, info.sensorHeight - reqY)

            val sdkOx = (reqX.toLong() / stepX * stepX)
            val sdkOy = (reqY.toLong() / stepY * stepY)
            val cropOx = (reqX - sdkOx).toInt()
            val cropOy = (reqY - sdkOy).toInt()

            var sdkW = ((reqW + cropOx + stepW.toInt() - 1).toLong() / stepW * stepW)
            var sdkH = ((reqH + cropOy + stepH.toInt() - 1).toLong() / stepH * stepH)
            sdkW = sdkW.coerceIn(widthF.min, widthF.max)
            sdkH = sdkH.coerceIn(heightF.min, heightF.max)

            var finalOx = sdkOx
            var finalOy = sdkOy
            if (finalOx + sdkW > info.sensorWidth) finalOx = (info.sensorWidth - sdkW).coerceAtLeast(0)
            if (finalOy + sdkH > info.sensorHeight) finalOy = (info.sensorHeight - sdkH).coerceAtLeast(0)
            finalOx = (finalOx / stepX * stepX).coerceIn(offsetXF.min, offsetXF.max)
            finalOy = (finalOy / stepY * stepY).coerceIn(offsetYF.min, offsetYF.max)

            offsetXF.set(0)
            offsetYF.set(0)
            widthF.set(sdkW)
            heightF.set(sdkH)
            offsetXF.set(finalOx)
            offsetYF.set(finalOy)

            val actualW = widthF.get().toInt().coerceIn(1, info.sensorWidth)
            val actualH = heightF.get().toInt().coerceIn(1, info.sensorHeight)
            val actualOx = offsetXF.get().toInt().coerceIn(0, (info.sensorWidth - actualW).coerceAtLeast(0))
            val actualOy = offsetYF.get().toInt().coerceIn(0, (info.sensorHeight - actualH).coerceAtLeast(0))
            val actualCropX = (reqX - actualOx).coerceIn(0, (actualW - 1).coerceAtLeast(0))
            val actualCropY = (reqY - actualOy).coerceIn(0, (actualH - 1).coerceAtLeast(0))
            val outW = reqW.coerceIn(1, actualW - actualCropX)
            val outH = reqH.coerceIn(1, actualH - actualCropY)

            currentRoi = Roi(actualOx + actualCropX, actualOy + actualCropY, outW, outH)
            cropInfo = CropInfo(actualCropX, actualCropY, actualW, actualH)
            FileLogger.i(
                TAG,
                "ROI set: ${outW}x${outH}@(${currentRoi.x},${currentRoi.y}) -> " +
                    "SDK ${actualW}x${actualH}@($actualOx,$actualOy) crop($actualCropX,$actualCropY)"
            )
        } catch (e: ExceptionSet) {
            FileLogger.e(TAG, "setRoi failed: ${e.message}")
            syncRoiFromDevice(dev, info.sensorWidth, info.sensorHeight)
        }

        resetLongExposureAccumulator()
        if (wasCapturing && cb != null) startCapture(cb)
    }

    override fun resetRoi() {
        val info = cameraInfo ?: return
        setRoi(Roi(0, 0, info.sensorWidth, info.sensorHeight))
    }

    override fun recycleBuffer(buf: ByteArray) {
        if (bufferPool.size < 8) bufferPool.offer(buf)
    }

    private fun getBuffer(size: Int): ByteArray {
        val pooled = bufferPool.poll()
        return if (pooled != null && pooled.size == size) pooled else ByteArray(size)
    }

    private fun captureLoop() {
        val dev = device ?: return
        var frameSeq = 0L
        var lastUnsupportedFormatCode: Int? = null
        val dataStream = dev.getDataStream(DATA_STREAM_INDEX)

        val payloadSize = try { dev.PayloadSize?.get()?.toInt() ?: 0 } catch (_: Exception) { 0 }

        while (running.get()) {
            try {
                val rawImage: RawImage = dataStream.getRawImage(GET_IMAGE_TIMEOUT)

                if (rawImage.status != 0) continue

                val rawDataOriginal = rawImage.data
                val w = rawImage.width
                val h = rawImage.height
                val pixFmt = DahengPixelFormatMapper.fromSdkValue(rawImage.pixelFormat)
                if (pixFmt == null) {
                    val code = rawImage.pixelFormat
                    lastCaptureError = "Unsupported Daheng pixel format: 0x${code.toString(16)}"
                    if (lastUnsupportedFormatCode != code) {
                        lastUnsupportedFormatCode = code
                        FileLogger.e(TAG, "Skipping unsupported Daheng pixel format 0x${code.toString(16)}")
                    }
                    continue
                }
                lastUnsupportedFormatCode = null
                if (pixFmt != currentPixelFormat) {
                    currentPixelFormat = pixFmt
                    resetLongExposureAccumulator()
                }

                if (w <= 0 || h <= 0) continue
                val bpp = pixFmt.bytesPerPixel
                val ci = cropInfo
                val roi = currentRoi
                val cropX = ci.offsetX.coerceIn(0, w - 1)
                val cropY = ci.offsetY.coerceIn(0, h - 1)
                val outW = if (cropX > 0 || roi.width < w) roi.width.coerceIn(1, w - cropX) else w
                val outH = if (cropY > 0 || roi.height < h) roi.height.coerceIn(1, h - cropY) else h
                val outSize = outW * outH * bpp

                if (frameSeq == 0L) {
                    FileLogger.i(
                        TAG,
                        "Frame: ${w}x${h} -> ${outW}x${outH} bpp=$bpp fmt=${pixFmt.name} " +
                            "actual=${rawDataOriginal.size} payloadSize=$payloadSize"
                    )
                }

                val dst = getBuffer(outSize)
                if (longExposureMode) {
                    val subCount = longExpoSubCount.get().coerceAtLeast(1)
                    val status = synchronized(accumulatorLock) {
                        val handle = accumulatorHandle
                        if (handle == 0L) -1
                        else DahengFrameNative.accumulatorAddFrame(
                            handle = handle,
                            source = rawDataOriginal,
                            destination = dst,
                            sourceWidth = w,
                            sourceHeight = h,
                            payloadSize = payloadSize.coerceAtLeast(0),
                            cropX = cropX,
                            cropY = cropY,
                            outputWidth = outW,
                            outputHeight = outH,
                            bytesPerPixel = bpp,
                            subCount = subCount
                        )
                    }
                    if (status < 0) {
                        recycleBuffer(dst)
                        lastCaptureError = "Daheng long-exposure frame processing failed ($status)"
                        continue
                    }
                    if (status == DAHENG_FRAME_NATIVE_OK) {
                        longExpoSubsDone.set(subCount)
                        lastCaptureError = null
                        frameSeq++
                        val frame = FrameData(
                            data = dst,
                            width = outW,
                            height = outH,
                            pixelFormat = pixFmt,
                            frameId = frameSeq,
                            timestamp = System.currentTimeMillis()
                        )
                        try {
                            frameCallback?.onFrame(frame)
                        } finally {
                            longExpoSubsDone.set(0)
                        }
                        FileLogger.d(TAG, "LongExposure: $subCount subs averaged, frame ${outW}x${outH}")
                    } else {
                        longExpoSubsDone.set(status)
                        recycleBuffer(dst)
                    }
                } else {
                    val status = DahengFrameNative.normalizeCrop(
                        source = rawDataOriginal,
                        destination = dst,
                        sourceWidth = w,
                        sourceHeight = h,
                        payloadSize = payloadSize.coerceAtLeast(0),
                        cropX = cropX,
                        cropY = cropY,
                        outputWidth = outW,
                        outputHeight = outH,
                        bytesPerPixel = bpp
                    )
                    if (status != DAHENG_FRAME_NATIVE_OK) {
                        recycleBuffer(dst)
                        lastCaptureError = "Daheng frame normalization failed ($status)"
                        continue
                    }
                    lastCaptureError = null
                    frameSeq++
                    val frame = FrameData(
                        data = dst,
                        width = outW,
                        height = outH,
                        pixelFormat = pixFmt,
                        frameId = frameSeq,
                        timestamp = System.currentTimeMillis()
                    )
                    frameCallback?.onFrame(frame)
                }

            } catch (_: ExceptionSet.Timeout) {
                // normal timeout, retry
            } catch (e: ExceptionSet) {
                lastCaptureError = e.message ?: "Daheng capture error"
                FileLogger.e(TAG, "Capture error: ${e.message}")
                if (!running.get()) break
                try { Thread.sleep(10) } catch (_: InterruptedException) {}
            } catch (e: Exception) {
                lastCaptureError = e.message ?: "Unexpected Daheng capture error"
                FileLogger.e(TAG, "Unexpected capture error: ${e.message}")
                if (!running.get()) break
                try { Thread.sleep(10) } catch (_: InterruptedException) {}
            }
        }
        FileLogger.i(TAG, "Capture loop ended")
    }

    private fun readExposureRange() {
        try {
            val feature = device?.getFloatFeature("ExposureTime") ?: return
            if (feature.isImplemented) {
                val min = feature.min.toFloat()
                val max = feature.max.toFloat()
                val cur = feature.get().toFloat()
                hwExposureMaxUs = max
                exposureRange = FloatRange(min, max, cur)
                currentExposureUs = cur
                FileLogger.i(TAG, "Exposure range: ${min.toInt()}-${max.toInt()} us (hw max = ${max.toInt()})")
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "readExposureRange: ${e.message}")
        }
    }

    private fun readGainRange() {
        try {
            val feature = device?.getFloatFeature("Gain") ?: return
            if (feature.isImplemented) {
                val min = feature.min.toFloat()
                val max = feature.max.toFloat()
                val cur = feature.get().toFloat()
                gainRange = FloatRange(min, max, cur)
                val step = if (feature.hasInc()) {
                    feature.getInc().toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
                } else {
                    1f
                }
                val unit = feature.getUnit().trim().takeIf { it.isNotEmpty() }
                gainIsDb = unit.equals("dB", ignoreCase = true)
                gainCapability = GainCapability(
                    unit = unit,
                    min = min,
                    max = max,
                    step = step,
                    defaultValue = cur,
                    decimalPlaces = GainValueNormalizer.decimalPlacesForStep(step)
                )
                currentGain = GainValueNormalizer.normalize(gainCapability, cur)
            }
        } catch (e: Exception) {
            FileLogger.w(TAG, "readGainRange: ${e.message}")
        }
    }
}
