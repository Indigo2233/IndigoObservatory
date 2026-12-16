package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.recording.ImagingCancelCheck
import com.indigo.mobileobservatory.recording.ImagingCodecNative
import java.util.concurrent.CancellationException

enum class ProcessingPreset { RAW, NATURAL, INTENSE }
data class StackProcessingParameters(
    val preset: ProcessingPreset = ProcessingPreset.NATURAL,
    val blackPoint: Double = 0.0, val whitePoint: Double = 1.0, val midtone: Double = .5,
    val curve: Double = 4.0, val brightness: Double = 1.0, val localContrast: Double = 0.0,
    val highlightCompression: Double = .3, val sharpening: Double = 0.0,
    val autoWhiteBalance: Boolean = false, val redBalance: Double = 1.0, val blueBalance: Double = 1.0,
    val saturation: Double = 1.0, val background: BackgroundParameters = BackgroundParameters(),
    val stretchEnabled: Boolean = true, val whiteBalanceEnabled: Boolean = true,
    val saturationEnabled: Boolean = true,
    val displayVersion: Int = 3
) {
    companion object {
        fun preset(preset: ProcessingPreset): StackProcessingParameters = when(preset) {
            ProcessingPreset.RAW -> StackProcessingParameters(preset,curve = 0.0,highlightCompression = 0.0)
            ProcessingPreset.NATURAL -> StackProcessingParameters(preset,autoWhiteBalance = true)
            ProcessingPreset.INTENSE -> StackProcessingParameters(preset,midtone = .25,curve = 80.0,localContrast = .15,highlightCompression = .65,autoWhiteBalance = true)
        }
    }
}

internal fun fillSourceRow(
    source: LinearSamples,
    y: Int,
    destination: FloatArray,
    cancelled: () -> Boolean
) {
    require(y in 0 until source.height)
    val rowSamples = source.width * source.channels
    require(destination.size >= rowSamples)
    if (source is LinearImage) {
        source.pixels.copyInto(destination, 0, y * rowSamples, (y + 1) * rowSamples)
        return
    }
    val first = y * rowSamples
    for (index in 0 until rowSamples) {
        if (index and 16_383 == 0 && cancelled()) {
            throw CancellationException("Stack source read cancelled")
        }
        destination[index] = source.sample(first + index)
    }
}

/** Immutable source + small model + optional full-resolution filter planes. Float export and
 * bounded-row Bitmap rendering share spatial and color processing, including original filter
 * halos; display rows may interpolate the nonlinear tone curve through a bounded LUT. */
class PreparedStack internal constructor(
    private val source: LinearSamples,
    private val nativeHandle: Long,
    override val parameters: StackProcessingParameters,
    override val background: BackgroundModel?,
    private val gains: DoubleArray,
    private val started: Long,
    private val checkCancelled: () -> Boolean,
    private val striped: Boolean
) : StackProcessingResult, AutoCloseable {
    // Allocate every fallible JVM buffer before registering automatic native cleanup.
    private val sourceRow = FloatArray(width * channels)
    override val whiteBalanceGains: List<Double> = gains.toList()
    private val handle = java.util.concurrent.atomic.AtomicLong(nativeHandle)
    private val cleanable = NativeCleaner.register(
        this,
        handle,
        ImagingCodecNative::stackPreparedRelease
    )
    val width: Int get() = source.width
    val height: Int get() = source.height
    val channels: Int get() = source.channels
    override var elapsedMs: Long = (System.nanoTime() - started) / 1_000_000
        private set

    internal val workingPlaneCount: Int get() = if (striped) 0 else metadata()[0].toInt()
    internal val noiseEstimated: Boolean get() = metadata()[1] != 0L
    internal val previewToneLutAllocated: Boolean get() = metadata()[2] != 0L
    internal val multiscaleGridSize: Int get() = metadata()[3].toInt()
    internal val retainedBytes: Long get() = metadata()[4]

    /** Write one native-coordinate row, optionally sampling every [xStep] pixels. */
    fun writeRow(y: Int, output: FloatArray, xStep: Int = 1) =
        writeRows(y, output, xStep, preview = false)

    /** Display-oriented row with interpolated nonlinear tone mapping. */
    fun writePreviewRow(y: Int, output: FloatArray, xStep: Int = 1) =
        writeRows(y, output, xStep, preview = true)

    internal fun finishRender() {
        elapsedMs = (System.nanoTime() - started) / 1_000_000
    }

    private fun writeRows(y: Int, output: FloatArray, xStep: Int, preview: Boolean) {
        require(y in 0 until height && xStep > 0)
        val count = ((width.toLong() + xStep - 1) / xStep).toInt()
        require(output.size.toLong() >= count.toLong() * channels)
        fillSourceRow(source, y, sourceRow, checkCancelled)
        val active = handle.get()
        if (active == 0L) {
            for (index in 0 until count) {
                val sourceOffset = (index * xStep).coerceAtMost(width - 1) * channels
                sourceRow.copyInto(output, index * channels, sourceOffset, sourceOffset + channels)
            }
            return
        }
        check(ImagingCodecNative.stackPreparedWriteRow(
            active,
            sourceRow,
            y,
            xStep,
            preview,
            output,
            ImagingCancelCheck { checkCancelled() }
        )) { "native_stack_prepared_write" }
    }

    private fun metadata(): LongArray {
        val active = handle.get()
        if (active == 0L) return LongArray(5)
        return requireNotNull(ImagingCodecNative.stackPreparedMetadata(active)) {
            "native_stack_prepared_metadata"
        }
    }

    override fun close() {
        cleanable.clean()
    }
}

/** Unit slope at the knee; finite highlights above the display white retain their ordering. */
internal fun compressHighlights(value: Double, strength: Double): Double {
    if (strength <= 0.0) return value.coerceIn(0.0,1.0)
    val knee = 1.0-strength
    if (value <= knee) return value.coerceAtLeast(0.0)
    return knee+strength*(value-knee)/(value-knee+strength)
}
interface StackProcessingResult {
    val parameters: StackProcessingParameters
    val background: BackgroundModel?
    val whiteBalanceGains: List<Double>
    val elapsedMs: Long
}
data class ProcessedStack(val image: LinearImage, override val parameters: StackProcessingParameters,
    override val background: BackgroundModel?, override val whiteBalanceGains: List<Double>, override val elapsedMs: Long): StackProcessingResult

/** Recomputed from the original every time. Full-image processing retains exact scalar tone mapping. */
object StackPostProcessor {
    fun process(linear: LinearImage, parameters: StackProcessingParameters, cancelled: () -> Boolean = { false }): ProcessedStack {
        val start = System.nanoTime()
        validateParameters(parameters)
        if (cancelled()) throw CancellationException("Processing cancelled")
        if (parameters.preset == ProcessingPreset.RAW)
            return ProcessedStack(linear,parameters,null,listOf(1.0,1.0,1.0),(System.nanoTime()-start)/1_000_000)
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val background = estimateBackground(linear, parameters, null, cancelled)
        val output = FloatArray(linear.pixels.size)
        val appliedBackground = background?.takeIf { it.applied }
        val gains = ImagingCodecNative.stackProcessFull(
            linear.pixels,
            output,
            linear.width,
            linear.height,
            linear.channels,
            doubleArrayOf(
                parameters.blackPoint,
                parameters.whitePoint,
                parameters.midtone,
                parameters.curve,
                parameters.brightness,
                parameters.localContrast,
                parameters.highlightCompression,
                parameters.sharpening,
                parameters.redBalance,
                parameters.blueBalance,
                parameters.saturation
            ),
            intArrayOf(
                parameters.preset.ordinal,
                parameters.displayVersion,
                if (parameters.autoWhiteBalance) 1 else 0,
                if (parameters.stretchEnabled) 1 else 0,
                if (parameters.whiteBalanceEnabled) 1 else 0,
                if (parameters.saturationEnabled) 1 else 0
            ),
            appliedBackground?.coefficients?.flatten()?.toDoubleArray() ?: DoubleArray(0),
            appliedBackground?.channelAnchors?.toDoubleArray() ?: DoubleArray(0),
            appliedBackground?.strength ?: 0.0,
            ImagingCancelCheck { cancelled() }
        )
        return ProcessedStack(LinearImage(linear.width,linear.height,linear.channels,output),parameters,
            background,gains.toList(),(System.nanoTime()-start)/1_000_000)
    }

    /** Prepare reusable tone mapping without an output image. Only enabled spatial filters
     * allocate full-resolution luminance/blur planes; the common no-filter path allocates none. */
    fun prepare(linear: LinearSamples, parameters: StackProcessingParameters,
                backgroundCache: BackgroundModelCache? = null, cancelled: () -> Boolean = { false }): PreparedStack =
        prepareInternal(linear, parameters, backgroundCache, false, cancelled)

    internal fun prepareExport(linear: LinearSamples, parameters: StackProcessingParameters,
                               backgroundCache: BackgroundModelCache?, cancelled: () -> Boolean): PreparedStack =
        prepareInternal(linear, parameters, backgroundCache, true, cancelled)

    private fun prepareInternal(linear: LinearSamples, parameters: StackProcessingParameters,
                                backgroundCache: BackgroundModelCache?, striped: Boolean, cancelled: () -> Boolean): PreparedStack {
        val start = System.nanoTime()
        validateParameters(parameters)
        if (cancelled()) throw CancellationException("Processing cancelled")
        if (parameters.preset == ProcessingPreset.RAW) {
            return PreparedStack(linear, 0L, parameters, null,
                doubleArrayOf(1.0, 1.0, 1.0), start, cancelled, false)
        }
        check(ImagingCodecNative.available) { "Rust imaging codec is unavailable" }
        val bg = estimateBackground(linear, parameters, backgroundCache, cancelled)
        val filters = parameters.sharpening > 0 || parameters.localContrast > 0
        val applied = bg?.takeIf { it.applied }
        val handle = ImagingCodecNative.stackPrepareCreate(
            linear.width,
            linear.height,
            linear.channels,
            parameterValues(parameters),
            parameterFlags(parameters),
            applied?.coefficients?.flatten()?.toDoubleArray() ?: DoubleArray(0),
            applied?.channelAnchors?.toDoubleArray() ?: DoubleArray(0),
            applied?.strength ?: 0.0
        )
        check(handle != 0L) { "native_stack_prepare_create" }
        try {
            val needsStatistics =
                parameters.whiteBalanceEnabled && parameters.autoWhiteBalance && linear.channels == 3 ||
                    parameters.displayVersion >= 3 && parameters.stretchEnabled
            if (needsStatistics) {
                processSourceRows(linear, cancelled) { rows, first, count ->
                    check(ImagingCodecNative.stackPrepareCollectRows(
                        handle, rows, first, count, ImagingCancelCheck { cancelled() }
                    )) { "native_stack_prepare_statistics" }
                }
            }
            val gains = requireNotNull(ImagingCodecNative.stackPrepareFinishStatistics(
                handle, ImagingCancelCheck { cancelled() }
            )) { "native_stack_prepare_gains" }
            check(gains.size == 3) { "native_stack_prepare_gains" }
            if (filters) {
                processSourceRows(linear, cancelled) { rows, first, count ->
                    check(ImagingCodecNative.stackPrepareLuminanceRows(
                        handle, rows, first, count, ImagingCancelCheck { cancelled() }
                    )) { "native_stack_prepare_luminance" }
                }
                check(ImagingCodecNative.stackPrepareFinishFilters(
                    handle, ImagingCancelCheck { cancelled() }
                )) { "native_stack_prepare_filters" }
            }
            return PreparedStack(linear, handle, parameters, bg, gains, start, cancelled, striped)
        } catch (error: Throwable) {
            ImagingCodecNative.stackPreparedRelease(handle)
            throw error
        }
    }

    internal inline fun processSourceRows(
        source: LinearSamples,
        noinline cancelled: () -> Boolean,
        action: (FloatArray, Int, Int) -> Unit
    ) {
        val rowSamples = source.width * source.channels
        val rowsPerBatch = maxOf(1, (262_144 / maxOf(1, rowSamples)).coerceAtMost(64))
        val buffer = FloatArray(rowSamples * rowsPerBatch)
        val rowBuffer = FloatArray(rowSamples)
        var first = 0
        while (first < source.height) {
            if (cancelled()) throw CancellationException("Stack preparation cancelled")
            val count = minOf(rowsPerBatch, source.height - first)
            for (row in 0 until count) {
                fillSourceRow(source, first + row, rowBuffer, cancelled)
                rowBuffer.copyInto(buffer, row * rowSamples)
            }
            action(buffer, first, count)
            first += count
        }
    }

    internal fun parameterValues(parameters: StackProcessingParameters): DoubleArray = doubleArrayOf(
        parameters.blackPoint,
        parameters.whitePoint,
        parameters.midtone,
        parameters.curve,
        parameters.brightness,
        parameters.localContrast,
        parameters.highlightCompression,
        parameters.sharpening,
        parameters.redBalance,
        parameters.blueBalance,
        parameters.saturation
    )

    internal fun parameterFlags(parameters: StackProcessingParameters): IntArray = intArrayOf(
        parameters.preset.ordinal,
        parameters.displayVersion,
        if (parameters.autoWhiteBalance) 1 else 0,
        if (parameters.stretchEnabled) 1 else 0,
        if (parameters.whiteBalanceEnabled) 1 else 0,
        if (parameters.saturationEnabled) 1 else 0
    )

    private fun validateParameters(parameters: StackProcessingParameters) {
        require(parameters.whitePoint > parameters.blackPoint && parameters.whitePoint.isFinite() && parameters.blackPoint.isFinite())
        require(parameters.midtone in .01.. .99 && parameters.curve in 0.0..200.0 && parameters.brightness in .05..8.0)
        require(parameters.sharpening in 0.0..2.0 && parameters.localContrast in 0.0..1.0 && parameters.highlightCompression in 0.0..1.0)
        require(parameters.redBalance in .25..4.0 && parameters.blueBalance in .25..4.0 && parameters.saturation in 0.0..2.0)
        require(parameters.displayVersion in 1..3) { "Unsupported display processing version" }
    }

    internal fun estimateBackground(
        linear: LinearSamples,
        parameters: StackProcessingParameters,
        backgroundCache: BackgroundModelCache? = null,
        cancelled: () -> Boolean = { false }
    ): BackgroundModel? = if (parameters.background.enabled) {
        backgroundCache?.model(linear, parameters.background, cancelled)
            ?: BackgroundGradient.estimate(linear, parameters.background, cancelled)
    } else null
}
