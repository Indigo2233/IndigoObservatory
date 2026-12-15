package com.indigo.mobileobservatory.stacking

import java.util.concurrent.CancellationException
import kotlin.math.pow

/** Rust-owned Double sums and UInt16 coverage for one planetary stack pass. */
internal class NativePlanetaryAccumulator private constructor(
    private var handle: Long,
    val width: Int,
    val height: Int,
    val channels: Int
) : AutoCloseable {
    fun accumulate(image: LinearImage, warp: PlanetaryWarp, cancelled: StackCancelCheck) {
        require(image.width == width && image.height == height && image.channels == channels)
        val status = NativePlanetaryAccumulatorBridge.accumulate(
            handle, image.pixels, warp.dx, warp.dy, warp.step, cancelled
        )
        when (status) {
            0 -> Unit
            -2 -> throw IllegalStateException("coverage_overflow")
            -3 -> throw CancellationException("Planetary stack discarded")
            else -> error("native_planetary_accumulate")
        }
    }

    fun accumulateWeighted(image: LinearImage, warp: PlanetaryWarp, cancelled: StackCancelCheck) {
        accumulateWeighted(image, warp, requireNotNull(warp.weights) { "Weighted planetary warp has no weights" }, cancelled)
    }

    fun accumulateWeighted(
        image: LinearImage,
        warp: PlanetaryWarp,
        weights: FloatArray,
        cancelled: StackCancelCheck
    ) {
        require(image.width == width && image.height == height && image.channels == channels)
        when (val status = NativePlanetaryAccumulatorBridge.accumulateWeighted(
            handle, image.pixels, warp.dx, warp.dy, weights, warp.step, cancelled
        )) {
            0 -> Unit
            -2 -> throw IllegalStateException("coverage_overflow")
            -3 -> throw CancellationException("Planetary stack discarded")
            else -> error("native_planetary_accumulate_weighted:$status")
        }
    }

    fun finish(output: FloatArray, cancelled: StackCancelCheck): PixelCoverage {
        require(output.size >= width * height * channels)
        val counts = ShortArray(width * height)
        when (val status = NativePlanetaryAccumulatorBridge.finish(handle, output, counts, cancelled)) {
            -3L -> throw CancellationException("Planetary stack discarded")
            in 0L..Long.MAX_VALUE -> Unit
            else -> error("native_planetary_finish:$status")
        }
        return PixelCoverage.pack(counts)
    }

    fun readGrid(firstRow: Int, rows: Int, step: Int, samples: FloatArray, counts: ShortArray) {
        check(handle != 0L && NativePlanetaryAccumulatorBridge.readGrid(
            handle, firstRow, rows, step, samples, counts
        ) == 0) { "native_planetary_read" }
    }

    override fun close() {
        if (handle != 0L) {
            NativePlanetaryAccumulatorBridge.release(handle)
            handle = 0L
        }
    }

    companion object {
        val available get() = NativePlanetaryLibraries.loaded

        fun accumulatorBytes(width: Int, height: Int, channels: Int): Long =
            width.toLong() * height * (channels * 8L + 2L)

        fun create(width: Int, height: Int, channels: Int): NativePlanetaryAccumulator? {
            if (!NativePlanetaryLibraries.loaded) return null
            val handle = NativePlanetaryAccumulatorBridge.create(width, height, channels)
            check(handle != 0L) { "memory_budget" }
            return NativePlanetaryAccumulator(handle, width, height, channels)
        }

        fun createWeighted(width: Int, height: Int, channels: Int): NativePlanetaryAccumulator? {
            if (!NativePlanetaryLibraries.loaded) return null
            val handle = NativePlanetaryAccumulatorBridge.createWeighted(width, height, channels)
            check(handle != 0L) { "memory_budget" }
            return NativePlanetaryAccumulator(handle, width, height, channels)
        }
    }
}

internal class NativePlanetaryReference private constructor(
    private var handle: Long,
    val width: Int,
    val height: Int,
    val channels: Int
) : AutoCloseable {
    fun accumulate(image: LinearImage, warp: PlanetaryWarp, cancelled: StackCancelCheck) {
        require(image.width == width && image.height == height && image.channels == channels)
        when (val status = NativePlanetaryReferenceBridge.accumulate(
            handle, image.pixels, warp.dx, warp.dy, warp.step, cancelled
        )) {
            0 -> Unit
            -2 -> throw IllegalStateException("reference_coverage_overflow")
            -3 -> throw CancellationException("Planetary reference discarded")
            else -> error("native_planetary_reference_accumulate:$status")
        }
    }

    fun finish(output: FloatArray, cancelled: StackCancelCheck) {
        require(output.size == width * height * channels)
        when (val status = NativePlanetaryReferenceBridge.finish(handle, output, cancelled)) {
            -3L -> throw CancellationException("Planetary reference discarded")
            output.size.toLong() -> Unit
            else -> error("native_planetary_reference_finish:$status")
        }
    }

    override fun close() {
        if (handle != 0L) {
            NativePlanetaryReferenceBridge.release(handle)
            handle = 0L
        }
    }

    companion object {
        fun create(base: LinearImage): NativePlanetaryReference? {
            if (!NativePlanetaryLibraries.loaded) return null
            val handle = NativePlanetaryReferenceBridge.create(
                base.width, base.height, base.channels, base.pixels
            )
            if (handle == 0L) return null
            return NativePlanetaryReference(handle, base.width, base.height, base.channels)
        }
    }
}

internal class NativePlanetaryPointSelector private constructor(
    private var handle: Long,
    private val points: Int
) : AutoCloseable {
    fun add(
        frame: FloatArray,
        frameIndex: Long,
        qualityRank: Int,
        global: PlanetaryShift,
        cancelled: StackCancelCheck
    ) {
        when (val status = NativePlanetaryPointSelectorBridge.add(
            handle, frame, frameIndex, qualityRank, global.dx, global.dy, cancelled
        )) {
            0 -> Unit
            -3 -> throw CancellationException("Planetary point selection discarded")
            else -> error("native_planetary_point_selection_add:$status")
        }
    }

    fun selectedFrames(): LongArray {
        val count = NativePlanetaryPointSelectorBridge.selectedFrameCount(handle)
        check(count >= 0) { "native_planetary_point_selection_count:$count" }
        val output = LongArray(count)
        check(NativePlanetaryPointSelectorBridge.writeSelectedFrames(handle, output) == count) {
            "native_planetary_point_selection_frames"
        }
        return output
    }

    fun pointsFor(frame: Long): IntArray {
        val output = IntArray(points)
        val count = NativePlanetaryPointSelectorBridge.pointsForFrame(handle, frame, output)
        check(count in 0..points) { "native_planetary_point_selection_points:$count" }
        return output.copyOf(count)
    }

    override fun close() {
        if (handle != 0L) {
            NativePlanetaryPointSelectorBridge.release(handle)
            handle = 0L
        }
    }

    companion object {
        fun create(width: Int, height: Int, keep: Int, points: List<PlanetaryAlignmentPoint>):
            NativePlanetaryPointSelector? {
            if (!NativePlanetaryLibraries.loaded || points.isEmpty()) return null
            val packed = DoubleArray(points.size * 3)
            points.forEachIndexed { index, point ->
                packed[index * 3] = point.x
                packed[index * 3 + 1] = point.y
                packed[index * 3 + 2] = point.radius.toDouble()
            }
            val handle = NativePlanetaryPointSelectorBridge.create(
                width, height, keep, packed
            )
            if (handle == 0L) return null
            return NativePlanetaryPointSelector(handle, points.size)
        }
    }
}

internal object NativePlanetaryLuminance {
    fun fill(image: LinearImage, output: FloatArray, cancelled: StackCancelCheck) {
        require(output.size == image.width * image.height)
        if (!NativePlanetaryLibraries.loaded) error("native_planetary_stack_unavailable")
        when (val status = NativePlanetaryLuminanceBridge.fill(
            image.width,
            image.height,
            image.channels,
            image.pixels,
            output,
            cancelled
        )) {
            0 -> Unit
            -3 -> throw CancellationException("Planetary luminance preparation discarded")
            else -> error("native_planetary_luminance_fill:$status")
        }
    }
}

internal class NativePlanetaryRegistration private constructor(
    private var handle: Long,
    val width: Int,
    val height: Int,
    val channels: Int,
    val points: List<PlanetaryAlignmentPoint>
) : AutoCloseable {
    private val resultScratch = DoubleArray(3 + points.size * 4)
    private val metaScratch = IntArray(3)
    private val hintScratch = DoubleArray(points.size * 2)

    fun hintBuffer(hint: LocalShiftHint?): DoubleArray {
        if (hint == null) hintScratch.fill(Double.NaN)
        else hint.packedInto(points, hintScratch)
        return hintScratch
    }

    fun prepareLuminance(image: LinearImage, output: FloatArray, cancelled: StackCancelCheck): FloatArray {
        require(image.width == width && image.height == height && image.channels == channels)
        require(output.size == width * height)
        when (val status = NativePlanetaryRegistrationBridge.prepareLuminance(
            handle, image.pixels, output, cancelled
        )) {
            0 -> Unit
            -3 -> throw CancellationException("Planetary registration discarded")
            else -> error("native_planetary_registration_prepare:$status")
        }
        return output
    }

    fun align(
        luminance: FloatArray,
        hints: DoubleArray,
        globalOnly: Boolean,
        cancelled: StackCancelCheck
    ): PlanetaryAlignment {
        require(luminance.size == width * height)
        val result = resultScratch
        val meta = metaScratch
        val status = if (globalOnly) NativePlanetaryRegistrationBridge.alignGlobal(
            handle, luminance, result, meta, cancelled
        ) else NativePlanetaryRegistrationBridge.align(
            handle, luminance, hints, result, meta, cancelled
        )
        when (status) {
            0 -> Unit
            -3 -> throw CancellationException("Planetary registration discarded")
            else -> error("native_planetary_registration_align:$status")
        }
        val count = meta[0]
        require(count in 0..points.size)
        val mode = PlanetaryRegistrationMode.entries.getOrElse(meta[1]) {
            error("Unknown planetary registration mode ${meta[1]}")
        }
        val rejection = PlanetaryRejection.entries.getOrElse(meta[2]) {
            error("Unknown planetary registration rejection ${meta[2]}")
        }
        val local = ArrayList<PlanetaryLocalShift>(count)
        for (index in 0 until count) {
            val offset = 3 + index * 4
            val pointIndex = result[offset].toInt()
            require(pointIndex in points.indices)
            local += PlanetaryLocalShift(
                points[pointIndex],
                PlanetaryShift(result[offset + 1], result[offset + 2], result[offset + 3])
            )
        }
        return PlanetaryAlignment(
            PlanetaryShift(result[0], result[1], result[2]),
            local,
            points.size,
            mode,
            rejection
        )
    }

    fun edgeResidual(luminance: FloatArray, warp: PlanetaryWarp, cancelled: StackCancelCheck): Double {
        require(luminance.size == width * height)
        val result = DoubleArray(1)
        when (val status = NativePlanetaryRegistrationBridge.edgeResidual(
            handle, luminance, warp.dx, warp.dy, warp.step, result, cancelled
        )) {
            0 -> return result[0]
            -3 -> throw CancellationException("Planetary registration discarded")
            else -> error("native_planetary_registration_edge:$status")
        }
    }

    override fun close() {
        if (handle != 0L) {
            NativePlanetaryRegistrationBridge.release(handle)
            handle = 0L
        }
    }

    companion object {
        fun create(
            reference: LinearImage,
            inputChannels: Int,
            roi: PixelRoi,
            options: PlanetaryOptions,
            cancelled: StackCancelCheck
        ): NativePlanetaryRegistration? {
            if (!NativePlanetaryLibraries.loaded) return null
            val handle = NativePlanetaryRegistrationBridge.create(
                reference.width,
                reference.height,
                inputChannels,
                reference.pixels,
                reference.channels,
                roi.left,
                roi.top,
                roi.width,
                roi.height,
                options.localAlignment,
                options.alignmentPatchSize ?: 0,
                options.maxAlignmentPoints,
                options.maxGlobalShift,
                options.maxLocalShift,
                options.minimumGlobalCorrelation,
                options.minimumLocalCorrelation,
                options.maximumEdgeResidual,
                cancelled
            )
            if (handle == 0L) return null
            val count = NativePlanetaryRegistrationBridge.pointCount(handle)
            if (count < 0) {
                NativePlanetaryRegistrationBridge.release(handle)
                return null
            }
            val packed = DoubleArray(count * 3)
            if (NativePlanetaryRegistrationBridge.copyPoints(handle, packed) != count) {
                NativePlanetaryRegistrationBridge.release(handle)
                return null
            }
            val points = List(count) { index ->
                PlanetaryAlignmentPoint(
                    packed[index * 3],
                    packed[index * 3 + 1],
                    packed[index * 3 + 2].toInt()
                )
            }
            return NativePlanetaryRegistration(
                handle, reference.width, reference.height, inputChannels, points
            )
        }
    }
}

internal object NativePlanetaryWarpBuilder {
    /** Returns whether the Rust-built displacement mesh folds. */
    fun buildWarp(
        width: Int,
        height: Int,
        step: Int,
        alignment: PlanetaryAlignment,
        dx: FloatArray,
        dy: FloatArray,
        cancelled: StackCancelCheck
    ): Boolean {
        check(NativePlanetaryLibraries.loaded) {
            "native_planetary_stack_unavailable"
        }
        val points = DoubleArray(alignment.local.size * 6)
        alignment.local.forEachIndexed { index, local ->
            val offset = index * 6
            points[offset] = local.point.x
            points[offset + 1] = local.point.y
            points[offset + 2] = local.shift.dx - alignment.global.dx
            points[offset + 3] = local.shift.dy - alignment.global.dy
            points[offset + 4] = local.shift.correlation.pow(4)
            points[offset + 5] = local.point.radius * 3.0
        }
        return when (NativePlanetaryWarpBuilderBridge.build(
            width, height, step, alignment.global.dx, alignment.global.dy,
            points, dx, dy, cancelled
        )) {
            0 -> false
            1 -> true
            -1 -> error("native_planetary_warp")
            -3 -> throw CancellationException("Planetary stack discarded")
            else -> error("native_planetary_warp")
        }
    }

    fun buildWeightedWarp(
        width: Int,
        height: Int,
        step: Int,
        referencePoints: List<PlanetaryAlignmentPoint>,
        alignment: PlanetaryAlignment,
        globalFrame: Boolean,
        selectedPoints: IntArray,
        dx: FloatArray,
        dy: FloatArray,
        weights: FloatArray,
        cancelled: StackCancelCheck
    ): Boolean {
        check(NativePlanetaryLibraries.loaded) {
            "native_planetary_stack_unavailable"
        }
        require(referencePoints.size == alignment.pointCount)
        val points = DoubleArray(referencePoints.size * 7)
        val localByPoint = IntArray(referencePoints.size) { -1 }
        for ((localIndex, local) in alignment.local.withIndex()) {
            val pointIndex = referencePoints.indexOfFirst {
                it === local.point || (it.x == local.point.x && it.y == local.point.y)
            }
            if (pointIndex >= 0) localByPoint[pointIndex] = localIndex
        }
        for ((index, point) in referencePoints.withIndex()) {
            val offset = index * 7
            val localIndex = localByPoint[index]
            val local = if (localIndex >= 0) alignment.local[localIndex] else null
            points[offset] = point.x
            points[offset + 1] = point.y
            points[offset + 2] = local?.shift?.dx?.minus(alignment.global.dx) ?: 0.0
            points[offset + 3] = local?.shift?.dy?.minus(alignment.global.dy) ?: 0.0
            points[offset + 4] = local?.shift?.correlation?.pow(4) ?: .25
            points[offset + 5] = point.radius * 3.0
            points[offset + 6] = if (selectedPoints.binarySearch(index) >= 0) 1.0 else 0.0
        }
        return when (NativePlanetaryWarpBuilderBridge.buildWeighted(
            width, height, step, alignment.global.dx, alignment.global.dy, globalFrame,
            points, dx, dy, weights, cancelled
        )) {
            0 -> false
            1 -> true
            -1 -> error("native_planetary_weighted_warp")
            -3 -> throw CancellationException("Planetary stack discarded")
            else -> error("native_planetary_weighted_warp")
        }
    }
}

private object NativePlanetaryLibraries {
    val loaded: Boolean = try {
        System.loadLibrary("planetary_stack_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }
}

private object NativePlanetaryAccumulatorBridge {
    external fun create(width: Int, height: Int, channels: Int): Long
    external fun createWeighted(width: Int, height: Int, channels: Int): Long
    external fun accumulate(
        handle: Long,
        frame: FloatArray,
        dx: FloatArray,
        dy: FloatArray,
        step: Int,
        cancelled: StackCancelCheck
    ): Int
    external fun accumulateWeighted(
        handle: Long,
        frame: FloatArray,
        dx: FloatArray,
        dy: FloatArray,
        weights: FloatArray,
        step: Int,
        cancelled: StackCancelCheck
    ): Int
    external fun finish(
        handle: Long,
        output: FloatArray,
        coverage: ShortArray,
        cancelled: StackCancelCheck
    ): Long
    external fun readGrid(handle: Long, firstRow: Int, rows: Int, step: Int, samples: FloatArray, counts: ShortArray): Int
    external fun release(handle: Long)
}

private object NativePlanetaryPointSelectorBridge {
    external fun create(width: Int, height: Int, keep: Int, points: DoubleArray): Long
    external fun add(
        handle: Long,
        frame: FloatArray,
        frameIndex: Long,
        qualityRank: Int,
        globalDx: Double,
        globalDy: Double,
        cancelled: StackCancelCheck
    ): Int
    external fun selectedFrameCount(handle: Long): Int
    external fun writeSelectedFrames(handle: Long, output: LongArray): Int
    external fun pointsForFrame(handle: Long, frame: Long, output: IntArray): Int
    external fun release(handle: Long)
}

private object NativePlanetaryLuminanceBridge {
    external fun fill(
        width: Int,
        height: Int,
        channels: Int,
        source: FloatArray,
        output: FloatArray,
        cancelled: StackCancelCheck
    ): Int
}

private object NativePlanetaryRegistrationBridge {
    external fun create(
        width: Int,
        height: Int,
        inputChannels: Int,
        reference: FloatArray,
        referenceChannels: Int,
        roiLeft: Int,
        roiTop: Int,
        roiWidth: Int,
        roiHeight: Int,
        localAlignment: Boolean,
        alignmentPatchSize: Int,
        maxAlignmentPoints: Int,
        maxGlobalShift: Int,
        maxLocalShift: Int,
        minimumGlobalCorrelation: Double,
        minimumLocalCorrelation: Double,
        maximumEdgeResidual: Double,
        cancelled: StackCancelCheck
    ): Long
    external fun pointCount(handle: Long): Int
    external fun copyPoints(handle: Long, output: DoubleArray): Int
    external fun prepareLuminance(
        handle: Long,
        source: FloatArray,
        output: FloatArray,
        cancelled: StackCancelCheck
    ): Int
    external fun alignGlobal(
        handle: Long,
        frame: FloatArray,
        result: DoubleArray,
        meta: IntArray,
        cancelled: StackCancelCheck
    ): Int
    external fun align(
        handle: Long,
        frame: FloatArray,
        hints: DoubleArray,
        result: DoubleArray,
        meta: IntArray,
        cancelled: StackCancelCheck
    ): Int
    external fun edgeResidual(
        handle: Long,
        frame: FloatArray,
        dx: FloatArray,
        dy: FloatArray,
        step: Int,
        result: DoubleArray,
        cancelled: StackCancelCheck
    ): Int
    external fun release(handle: Long)
}

private object NativePlanetaryReferenceBridge {
    external fun create(width: Int, height: Int, channels: Int, base: FloatArray): Long
    external fun accumulate(
        handle: Long,
        frame: FloatArray,
        dx: FloatArray,
        dy: FloatArray,
        step: Int,
        cancelled: StackCancelCheck
    ): Int
    external fun finish(handle: Long, output: FloatArray, cancelled: StackCancelCheck): Long
    external fun release(handle: Long)
}

private object NativePlanetaryWarpBuilderBridge {
    external fun build(
        width: Int,
        height: Int,
        step: Int,
        globalDx: Double,
        globalDy: Double,
        points: DoubleArray,
        dx: FloatArray,
        dy: FloatArray,
        cancelled: StackCancelCheck
    ): Int
    external fun buildWeighted(
        width: Int,
        height: Int,
        step: Int,
        globalDx: Double,
        globalDy: Double,
        globalFrame: Boolean,
        points: DoubleArray,
        dx: FloatArray,
        dy: FloatArray,
        weights: FloatArray,
        cancelled: StackCancelCheck
    ): Int
}
