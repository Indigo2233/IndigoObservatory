package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.camera.PixelFormat
import com.indigo.mobileobservatory.util.FitsReadoutCrop
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.abs

/** Layout describes the *output* sensor mosaic, independent of container endian/alignment. */
data class CalibrationGeometry(val width: Int, val height: Int, val layout: String, val validBits: Int) {
    init {
        // Geometry is metadata, also used while inspecting large SER headers. Allocation
        // budgets belong at processing/master-loading entry points, not in this value object.
        require(width > 0 && height > 0 && width.toLong() * height <= Int.MAX_VALUE / channels) { "calibration_dimensions" }
        require(layout in setOf("MONO", "RGB", "RGGB", "GRBG", "GBRG", "BGGR")) { "calibration_layout" }
        // A normalized floating-point FITS can carry the same sensor samples without a sensor bit count.
        require(validBits in 0..32) { "calibration_depth" }
        if (isBayer) require(width >= 2 && height >= 2) { "calibration_dimensions" }
    }
    val channels: Int get() = if (layout == "RGB") 3 else 1
    val sampleCount: Int get() = width * height * channels
    val isBayer: Boolean get() = layout != "MONO" && layout != "RGB"
    internal fun matches(other: CalibrationGeometry) = width == other.width && height == other.height &&
        layout == other.layout && (validBits == other.validBits || validBits == 0 || other.validBits == 0)
    internal fun group(sample: Int): Int = if (channels == 3) sample % 3 else if (isBayer)
        ((sample / width) and 1) * 2 + (sample % width and 1) else 0
    fun check(image: LinearImage) {
        require(image.width == width && image.height == height && image.channels == channels) { "calibration_geometry_mismatch" }
    }
    companion object {
        fun from(width: Int, height: Int, format: PixelFormat, traits: PixelTraits): CalibrationGeometry {
            require(traits.binning >= 1 && traits.roiX >= 0 && traits.roiY >= 0)
            require(!format.isBayer || traits.bayerPatternAtOutput || traits.binning % 2 == 1) { "calibration_unknown_cfa" }
            val layout = if (format.isRgb) "RGB" else if (format.isMono) "MONO" else {
                val x = (if (format.name.startsWith("BAYER_GR") || format.name.startsWith("BAYER_BG")) 1 else 0) xor
                    (if (traits.bayerPatternAtOutput) 0 else traits.roiX and 1)
                val y = (if (format.name.startsWith("BAYER_GB") || format.name.startsWith("BAYER_BG")) 1 else 0) xor
                    (if (traits.bayerPatternAtOutput) 0 else traits.roiY and 1)
                when { y == 0 && x == 0 -> "RGGB"; y == 0 -> "GRBG"; x == 0 -> "GBRG"; else -> "BGGR" }
            }
            return CalibrationGeometry(width, height, layout, traits.validBits ?: format.nativeBits)
        }
    }
}

/** Null means genuinely unknown, never a guessed camera setting. ROI is before software binning. */
data class CalibrationCapture(
    val camera: String? = null, val exposureUs: Double? = null, val gain: Double? = null,
    val offset: Double? = null, val roiX: Int? = null, val roiY: Int? = null,
    val hardwareBin: Int? = null, val filter: String? = null, val readout: String? = null,
    val temperatureC: Double? = null, val hardwareBinY: Int? = null, val iso: Int? = null,
    val rowOrder: String? = null, val fitsCrop: FitsReadoutCrop? = null
) {
    init {
        require(exposureUs == null || exposureUs.isFinite() && exposureUs > 0) { "calibration_exposure" }
        require(listOf(gain, offset, temperatureC).all { it == null || it.isFinite() }) { "calibration_capture" }
        require(roiX == null || roiX >= 0); require(roiY == null || roiY >= 0)
        require(hardwareBin == null || hardwareBin >= 1)
        require(hardwareBinY == null || hardwareBinY >= 1)
        require(fitsCrop?.valid != false) { "calibration_geometry_mismatch" }
    }
    companion object {
        fun from(key: StackSessionKey, temperatureC: Double? = null) = CalibrationCapture(key.camera, key.exposureUs, key.gain.toDouble(),
            key.offset?.toDouble(), key.sensorRoiX, key.sensorRoiY, key.hardwareBin, key.filter, key.readout, temperatureC)
    }
}

typealias CalibrationCaptureContext = CalibrationCapture

data class CalibrationDescriptor(
    val id: String, val name: String, val type: CalibrationType, val geometry: CalibrationGeometry,
    val capture: CalibrationCapture, val sourceIdentity: String, val frameCount: Long,
    val createdAtMillis: Long, val biasId: String? = null
) {
    init {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "calibration_id" }
        require(name.length <= 1024 && sourceIdentity.length <= 8192) { "calibration_metadata_size" }
        require(frameCount in 1..10_000_000L && createdAtMillis >= 0) { "calibration_metadata" }
        require(type == CalibrationType.FLAT || biasId == null) { "Dark masters must retain their bias" }
    }
}

internal interface CalibrationSamples {
    val size: Int
    val heapBytes: Long
    val nativeBytes: Long
    fun get(index: Int): Float
    fun copy(): FloatArray
    fun nativeBuffer(): ByteBuffer?
    fun validate(flat: Boolean): Boolean
}

private class HeapCalibrationSamples(private val values: FloatArray) : CalibrationSamples {
    private var directBuffer: ByteBuffer? = null
    override val size: Int get() = values.size
    override val heapBytes: Long get() = values.size * 4L
    // Reserve the lazy direct copy in admission even before the first native use.
    override val nativeBytes: Long get() = values.size * 4L
    override fun get(index: Int): Float = values[index]
    override fun copy(): FloatArray = values.copyOf()
    @Synchronized override fun nativeBuffer(): ByteBuffer =
        directBuffer ?: ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.BIG_ENDIAN).also { buffer ->
            buffer.asFloatBuffer().put(values)
            directBuffer = buffer
        }
    override fun validate(flat: Boolean): Boolean = NativeCalibration.validate(values, flat)
}

private class NativeCalibrationSamples(
    private val buffer: ByteBuffer,
    private val offset: Int,
    override val size: Int
) : CalibrationSamples {
    init {
        require(buffer.isDirect && buffer.order() == ByteOrder.BIG_ENDIAN &&
            offset >= 0 && size >= 0 && offset.toLong() + size * 4L <= buffer.limit()) {
            "calibration_buffer"
        }
    }
    override val heapBytes: Long get() = 0L
    override val nativeBytes: Long get() = size * 4L
    override fun get(index: Int): Float = buffer.getFloat(offset + index * 4)
    override fun copy(): FloatArray = FloatArray(size) { get(it) }
    override fun nativeBuffer(): ByteBuffer = buffer
    override fun validate(flat: Boolean): Boolean =
        NativeCalibration.validate(buffer, size, flat)
}

/** Masters cannot expose mutable retained pixels. Library masters use read-only mapped Float32
 * samples, so selecting calibration does not consume the Java heap used by the stack engines. */
class CalibrationMaster internal constructor(
    val descriptor: CalibrationDescriptor,
    private val samples: CalibrationSamples
) {
    internal constructor(descriptor: CalibrationDescriptor, samples: FloatArray) :
        this(descriptor, HeapCalibrationSamples(samples))

    init {
        require(samples.size == descriptor.geometry.sampleCount) { "calibration_buffer" }
        require(samples.validate(descriptor.type == CalibrationType.FLAT)) {
            "calibration_invalid_master"
        }
    }
    /** Logical Float32 payload size, including read-only mapped file data. */
    val memoryBytes: Long get() = samples.size * 4L
    val heapBytes: Long get() = samples.heapBytes
    val nativeBytes: Long get() = samples.nativeBytes
    internal fun sample(index: Int): Float = samples.get(index)
    internal fun nativeBuffer(): ByteBuffer? = samples.nativeBuffer()
    fun imageCopy(): LinearImage = descriptor.geometry.let {
        LinearImage(it.width, it.height, it.channels, samples.copy())
    }

    companion object {
        internal fun direct(descriptor: CalibrationDescriptor, buffer: ByteBuffer) =
            CalibrationMaster(descriptor, NativeCalibrationSamples(buffer, 0, descriptor.geometry.sampleCount))
    }
}

/** Compares only science-relevant fields. Bias exposure and flat exposure need not equal lights;
 * dark exposure MUST equal lights because this implementation never rescales darks. */
internal fun captureIssues(type: CalibrationType, master: CalibrationCapture, light: CalibrationCapture): Pair<List<String>, List<String>> {
    val mismatch = mutableListOf<String>(); val unknown = mutableListOf<String>()
    fun compare(field: String, a: Any?, b: Any?, required: Boolean = true) {
        val left = if (a is String) a.takeIf { it.isNotBlank() } else a
        val right = if (b is String) b.takeIf { it.isNotBlank() } else b
        if (left == null || right == null) { if (required || left != null || right != null) unknown += field; return }
        val same = if (left is Double && right is Double) abs(left - right) <= 1e-6 else left == right
        if (!same) mismatch += field
    }
    compare("camera", master.camera, light.camera)
    compare("gain", master.gain, light.gain)
    compare("offset", master.offset, light.offset, false)
    compare("roiX", master.roiX, light.roiX); compare("roiY", master.roiY, light.roiY)
    // An explicit moving window or readout crop requires a matching, fixed pixel
    // footprint. A legacy master cannot establish that, even if its dimensions fit.
    if (master.fitsCrop != light.fitsCrop) mismatch += "ROI"
    compare("hardwareBin", master.hardwareBin, light.hardwareBin)
    if (master.hardwareBinY != null || light.hardwareBinY != null)
        compare("hardwareBinY", master.hardwareBinY ?: master.hardwareBin, light.hardwareBinY ?: light.hardwareBin)
    compare("iso", master.iso, light.iso, false)
    compare("rowOrder", master.rowOrder, light.rowOrder, false)
    compare("readout", master.readout, light.readout)
    if (type == CalibrationType.DARK) {
        compare("exposureUs", master.exposureUs, light.exposureUs)
        // Unknown temperatures are explicitly acknowledged too; an uncooled camera has no guarantee.
        if (master.temperatureC == null || light.temperatureC == null) unknown += "temperatureC"
        else if (abs(master.temperatureC - light.temperatureC) > 2.0) mismatch += "temperatureC"
    }
    if (type == CalibrationType.FLAT) compare("filter", master.filter, light.filter)
    return mismatch to unknown
}

internal fun unknownCaptureFields(type: CalibrationType, capture: CalibrationCapture): List<String> =
    captureIssues(type, capture, capture).second.distinct()

/** Optional immutable snapshot. Flat masters already contain a bias-corrected (when provided),
 * parity/channel-normalized response. Dark masters contain bias: subtract dark OR bias, never both.
 * Calibration precedes debayer, matching https://siril.readthedocs.io/en/stable/preprocessing/calibration.html . */
class CalibrationSelection(
    val bias: CalibrationMaster? = null, val dark: CalibrationMaster? = null, val flat: CalibrationMaster? = null
) {
    /** Worker-owned calibrated sensor output for the live synchronous pipeline. */
    class Workspace {
        private var pixels = FloatArray(0)
        private var inUse = false
        private var allocations = 0L
        val retainedBytes: Long @Synchronized get() = pixels.size * 4L
        val arrayAllocations: Long @Synchronized get() = allocations
        @Synchronized internal fun acquire(size: Int): FloatArray {
            check(!inUse) { "Calibration workspace is already in use" }
            if (pixels.size != size) { pixels = FloatArray(size); allocations++ }
            inUse = true
            return pixels
        }
        @Synchronized internal fun finish() { inUse = false }
        @Synchronized fun release() {
            check(!inUse) { "Cannot release calibration workspace while processing" }
            pixels = FloatArray(0)
        }
    }

    init {
        require(bias == null || bias.descriptor.type == CalibrationType.BIAS)
        require(dark == null || dark.descriptor.type == CalibrationType.DARK)
        require(flat == null || flat.descriptor.type == CalibrationType.FLAT)
    }
    val enabled: Boolean get() = bias != null || dark != null || flat != null
    val heapBytes: Long get() = listOfNotNull(bias, dark, flat).sumOf { it.heapBytes }
    val nativeBytes: Long get() = listOfNotNull(bias, dark, flat).sumOf { it.nativeBytes }
    fun unknownWarnings(geometry: CalibrationGeometry, capture: CalibrationCapture): List<String> =
        listOfNotNull(bias, dark, flat).flatMap { master ->
            require(master.descriptor.geometry.matches(geometry)) { "calibration_geometry_mismatch" }
            captureIssues(master.descriptor.type, master.descriptor.capture, capture).second.map { "${master.descriptor.type}:$it" }
        }.distinct()

    fun validate(geometry: CalibrationGeometry, capture: CalibrationCapture) {
        for (master in listOfNotNull(bias, dark, flat)) {
            require(master.descriptor.geometry.matches(geometry)) { "calibration_geometry_mismatch" }
            val (mismatch, _) = captureIssues(master.descriptor.type, master.descriptor.capture, capture)
            require(mismatch.isEmpty()) { "calibration_settings_mismatch: ${master.descriptor.type} ${mismatch.joinToString()}" }
        }
    }

    private fun applyNative(
        sensor: LinearImage,
        output: FloatArray,
        startOffset: Long,
        masterRowPitch: Long,
        subtraction: CalibrationMaster?,
        flat: CalibrationMaster?,
        cancelCheck: () -> Unit
    ) {
        val subtractionBuffer = subtraction?.nativeBuffer()
        val flatBuffer = flat?.nativeBuffer()
        check(subtraction == null || subtractionBuffer != null)
        check(flat == null || flatBuffer != null)
        NativeCalibration.apply(
            sensor.pixels,
            output,
            sensor.width,
            sensor.height,
            sensor.channels,
            startOffset,
            masterRowPitch,
            subtractionBuffer,
            flatBuffer,
            cancelCheck
        )
    }

    fun apply(sensor: LinearImage, geometry: CalibrationGeometry, capture: CalibrationCapture,
              cancelCheck: () -> Unit = {}): LinearImage =
        applyImpl(sensor, geometry, capture, null, cancelCheck)

    /** A file crop retains its original sensor coordinates. Read matching master samples
     * directly, including the demosaic border, without copying full-size masters or lights. */
    fun applyRegion(sensor: LinearImage, geometry: CalibrationGeometry, capture: CalibrationCapture,
                    region: PixelRoi, cancelCheck: () -> Unit = {}): LinearImage {
        region.checked(geometry.width, geometry.height)
        require(sensor.width == region.width && sensor.height == region.height && sensor.channels == geometry.channels) {
            "calibration_geometry_mismatch"
        }
        validate(geometry, capture)
        cancelCheck()
        if (!enabled) return sensor
        val subtraction = dark ?: bias
        val output = FloatArray(sensor.pixels.size)
        val startOffset = (region.top.toLong() * geometry.width + region.left) * sensor.channels
        val masterRowPitch = geometry.width.toLong() * sensor.channels
        applyNative(sensor, output, startOffset, masterRowPitch, subtraction, flat, cancelCheck)
        return sensor.copy(pixels = output)
    }

    /** Returns workspace-owned calibrated pixels. Disabled calibration passes [sensor] through. */
    internal fun applyBorrowed(sensor: LinearImage, geometry: CalibrationGeometry,
                               capture: CalibrationCapture, workspace: Workspace,
                               cancelCheck: () -> Unit = {}): LinearImage =
        applyImpl(sensor, geometry, capture, workspace, cancelCheck)

    /** Region form of [applyBorrowed]: [sensor] is a sub-rectangle of the master geometry, and the
     * calibrated tile is written into [workspace] so a tiled worker keeps one output buffer. */
    internal fun applyRegionBorrowed(sensor: LinearImage, geometry: CalibrationGeometry,
                                     capture: CalibrationCapture, region: PixelRoi,
                                     workspace: Workspace,
                                     cancelCheck: () -> Unit = {}): LinearImage {
        validate(geometry, capture)
        return applyValidatedRegion(sensor, geometry, region, workspace, cancelCheck)
    }

    /** The FITS worker validates the header once per frame before visiting its tiles. */
    internal fun applyValidatedRegion(sensor: LinearImage, geometry: CalibrationGeometry, region: PixelRoi,
                                      workspace: Workspace, cancelCheck: () -> Unit): LinearImage {
        region.checked(geometry.width, geometry.height)
        require(sensor.width == region.width && sensor.height == region.height &&
            sensor.channels == geometry.channels) { "calibration_geometry_mismatch" }
        cancelCheck()
        if (!enabled) return sensor
        val subtraction = dark ?: bias
        val output = workspace.acquire(sensor.pixels.size)
        try {
            val startOffset = (region.top.toLong() * geometry.width + region.left) * sensor.channels
            val masterRowPitch = geometry.width.toLong() * sensor.channels
            applyNative(sensor, output, startOffset, masterRowPitch, subtraction, flat, cancelCheck)
            return sensor.copy(pixels = output)
        } finally {
            workspace.finish()
        }
    }

    private fun applyImpl(sensor: LinearImage, geometry: CalibrationGeometry,
                          capture: CalibrationCapture, workspace: Workspace?,
                          cancelCheck: () -> Unit): LinearImage {
        geometry.check(sensor)
        validate(geometry, capture)
        cancelCheck()
        if (!enabled) return sensor
        val subtraction = dark ?: bias
        val output = workspace?.acquire(sensor.pixels.size) ?: FloatArray(sensor.pixels.size)
        try {
            val masterRowPitch = geometry.width.toLong() * sensor.channels
            applyNative(sensor, output, 0L, masterRowPitch, subtraction, flat, cancelCheck)
            return sensor.copy(pixels = output)
        } finally {
            workspace?.finish()
        }
    }

    fun metadata(): Map<String, String> = mapOf(
        "calibrated" to enabled.toString(),
        "calibration" to JSONObject().apply {
            put("schema", 1); put("domain", "sensor_before_demosaic")
            put("darkContainsBias", true); put("darkExposureScaling", false)
            put("darkTemperatureToleranceC", 2.0)
            put("subtraction", (dark ?: bias)?.descriptor?.id ?: JSONObject.NULL)
            for ((name, master) in listOf("bias" to bias, "dark" to dark, "flat" to flat))
                put(name, master?.let { CalibrationJson.descriptor(it.descriptor) } ?: JSONObject.NULL)
        }.toString()
    )
}

/** Streaming arithmetic mean: one float accumulator and the decoded frame, independent of
 * frame count. Flat normalization reuses the accumulator after the mean pass. */
object CalibrationBuilder {
    private const val MAX_FLAT_CLIPPED_FRACTION = .01
    private const val MAX_FLAT_INVALID_FRACTION = .01

    /** Two decoded frames and their native byte copies may overlap while the next frame is
     * decoded. The mean accumulator and its direct-buffer master may overlap during conversion.
     * The optional bias is owned by CalibrationSelection and counted there. */
    fun estimatedBuildBytes(geometry: CalibrationGeometry, @Suppress("UNUSED_PARAMETER") withBias: Boolean = false,
                            withSampleCounts: Boolean = false): Long {
        val frame = geometry.sampleCount * 4L
        val rawBytes = geometry.sampleCount * 2L
        val accumulator = geometry.sampleCount * 4L
        val directMaster = geometry.sampleCount * 4L
        // Flat normalization retains UInt16 valid-frame counts and one Boolean valid map.
        val flatScratch = if (withSampleCounts) geometry.sampleCount * 3L else 0L
        return 2L * (frame + rawBytes) + accumulator + directMaster + flatScratch + 4L * 1024 * 1024
    }

    fun build(type: CalibrationType, geometry: CalibrationGeometry, capture: CalibrationCapture,
              frameCount: Long, readFrame: (Long) -> LinearImage, name: String = "", sourceIdentity: String = "",
              bias: CalibrationMaster? = null,
              memoryBudgetBytes: Long = 256L * 1024 * 1024,
              cancelCheck: () -> Unit = {}, progress: (Long, Long) -> Unit = { _, _ -> },
              reusableFitsInput: Boolean = false, preparedFlat: Boolean = false): CalibrationMaster =
        buildSamples(type, geometry, capture, frameCount, readFrame = { index ->
            readFrame(index).also { geometry.check(it) }.pixels
        }, name, sourceIdentity, bias, memoryBudgetBytes, cancelCheck, progress,
            reusableFitsInput, preparedFlat, enforceLinearImageLimit = true)

    /** FITS masters can exceed the general LinearImage pixel cap while their explicit byte budget
     * remains satisfied. The reader supplies one reusable sensor plane at a time. */
    internal fun buildSamples(type: CalibrationType, geometry: CalibrationGeometry,
                              capture: CalibrationCapture, frameCount: Long,
                              readFrame: (Long) -> FloatArray, name: String = "",
                              sourceIdentity: String = "", bias: CalibrationMaster? = null,
                              memoryBudgetBytes: Long = 256L * 1024 * 1024,
                              cancelCheck: () -> Unit = {},
                              progress: (Long, Long) -> Unit = { _, _ -> },
                              reusableFitsInput: Boolean = false,
                              preparedFlat: Boolean = false,
                              enforceLinearImageLimit: Boolean = false): CalibrationMaster {
        val buildBytes = if (reusableFitsInput) {
            // One reusable Float frame, the mean (handed to the library) and the FITS reader's byte row.
            val sampleBytes = if (type == CalibrationType.FLAT) 11L else 8L
            geometry.sampleCount * sampleBytes + geometry.width * 4L + 4L * 1024 * 1024
        } else estimatedBuildBytes(geometry, bias != null, type == CalibrationType.FLAT)
        require((!enforceLinearImageLimit ||
            geometry.width.toLong() * geometry.height <= LinearImage.MAX_PIXELS) &&
            buildBytes <= memoryBudgetBytes) { "memory_budget" }
        require(frameCount in 1..10_000_000L) { "calibration_frame_count" }
        require(type != CalibrationType.FLAT || frameCount <= 65_535L) { "calibration_frame_count" }
        require(type == CalibrationType.FLAT || bias == null) { "Dark and bias masters are uncalibrated sensor means" }
        require(!preparedFlat || (type == CalibrationType.FLAT && frameCount == 1L && bias == null))
        if (bias != null) CalibrationSelection(bias = bias).validate(geometry, capture)
        cancelCheck()
        val output = FloatArray(geometry.sampleCount)
        val flatSamples = if (type == CalibrationType.FLAT) ShortArray(geometry.sampleCount) else null
        for (frame in 0 until frameCount) {
            cancelCheck()
            val pixels = readFrame(frame)
            require(pixels.size == geometry.sampleCount) { "calibration_geometry_mismatch" }
            val divisor = (frame + 1).toDouble()
            cancelCheck()
            val clipped = NativeCalibration.accumulateMean(
                output, pixels, divisor, flatSamples, preparedFlat, cancelCheck
            )
            require(clipped.toDouble() <= geometry.sampleCount * MAX_FLAT_CLIPPED_FRACTION) {
                "calibration_clipped_flat"
            }
            progress(frame + 1, frameCount)
        }
        if (type == CalibrationType.FLAT) {
            cancelCheck()
            val invalid = NativeCalibration.normalizeFlat(
                output,
                checkNotNull(flatSamples),
                bias?.nativeBuffer(),
                geometry.width,
                geometry.channels,
                geometry.isBayer,
                cancelCheck
            )
            require(invalid.toDouble() <= geometry.sampleCount * MAX_FLAT_INVALID_FRACTION) {
                "calibration_invalid_flat_response"
            }
        }
        cancelCheck()
        val descriptor = CalibrationDescriptor(UUID.randomUUID().toString(), name, type, geometry, capture,
            sourceIdentity, frameCount, System.currentTimeMillis(), bias?.descriptor?.id)
        if (reusableFitsInput) return CalibrationMaster(descriptor, output)
        val direct = ByteBuffer.allocateDirect(output.size * 4).order(ByteOrder.BIG_ENDIAN)
        direct.asFloatBuffer().put(output)
        return CalibrationMaster.direct(descriptor, direct)
    }

}
