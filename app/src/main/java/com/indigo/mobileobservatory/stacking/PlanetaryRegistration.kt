package com.indigo.mobileobservatory.stacking

import java.io.Closeable
import kotlin.math.max
import kotlin.math.min

enum class PlanetaryRegistrationMode { GLOBAL, MULTIPOINT, GLOBAL_LOW_TEXTURE, GLOBAL_LOCAL_FALLBACK }
data class PlanetaryShift(val dx: Double, val dy: Double, val correlation: Double)
data class PlanetaryAlignmentPoint(val x: Double, val y: Double, val radius: Int)
data class PlanetaryLocalShift(val point: PlanetaryAlignmentPoint, val shift: PlanetaryShift)
data class PlanetaryAlignment(
    val global: PlanetaryShift,
    val local: List<PlanetaryLocalShift>,
    val pointCount: Int,
    val mode: PlanetaryRegistrationMode,
    val rejection: PlanetaryRejection = PlanetaryRejection.NONE
)

/**
 * Previous frame's per-point displacement, stored in the point order of one registration.
 * Values are relative to that frame's global shift, which is re-measured every frame.
 */
internal class LocalShiftHint {
    private var dx = DoubleArray(0)
    private var dy = DoubleArray(0)
    private var filled = 0

    fun has(index: Int): Boolean = index < filled && dx[index].isFinite()
    fun dxAt(index: Int): Double = dx[index]
    fun dyAt(index: Int): Double = dy[index]

    fun packedInto(points: List<PlanetaryAlignmentPoint>, packed: DoubleArray) {
        require(packed.size == points.size * 2)
        packed.fill(Double.NaN)
        for (index in points.indices) {
            if (!has(index)) continue
            packed[index * 2] = dx[index]
            packed[index * 2 + 1] = dy[index]
        }
    }

    /** Records one frame's accepted shifts. Gaps and a changed point count stay unfilled. */
    fun record(points: List<PlanetaryAlignmentPoint>, alignment: PlanetaryAlignment) {
        if (dx.size != points.size) {
            dx = DoubleArray(points.size)
            dy = DoubleArray(points.size)
        }
        dx.fill(Double.NaN)
        dy.fill(Double.NaN)
        filled = 0
        for (shift in alignment.local) {
            val index = points.indexOfFirst { it === shift.point }
            if (index < 0) continue
            dx[index] = shift.shift.dx - alignment.global.dx
            dy[index] = shift.shift.dy - alignment.global.dy
            filled = maxOf(filled, index + 1)
        }
    }

    fun clear() {
        dx = DoubleArray(0)
        dy = DoubleArray(0)
        filled = 0
    }
}

/** Native global and local registration over immutable reference luminance. */
class PlanetaryRegistration private constructor(
    private var native: NativePlanetaryRegistration?,
    private val checkCancelled: () -> Unit
) : Closeable {
    val width: Int = requireNotNull(native).width
    val height: Int = native!!.height
    private val channels: Int = native!!.channels
    val points: List<PlanetaryAlignmentPoint> = native!!.points

    constructor(reference: LinearImage, roi: PixelRoi, options: PlanetaryOptions,
                checkCancelled: () -> Unit = {}) : this(
        NativePlanetaryRegistration.create(
            reference,
            reference.channels,
            roi,
            options,
            StackCancelCheck { checkCancelled(); false }
        ),
        checkCancelled
    )

    companion object {
        /** Transfers reference luminance to Rust; the caller's array is never retained. */
        internal fun fromLuminance(
            reference: LinearImage,
            inputChannels: Int,
            roi: PixelRoi,
            options: PlanetaryOptions,
            checkCancelled: () -> Unit
        ): PlanetaryRegistration {
            require(reference.channels == 1 && inputChannels in listOf(1, 3))
            return PlanetaryRegistration(
                NativePlanetaryRegistration.create(
                    reference,
                    inputChannels,
                    roi,
                    options,
                    StackCancelCheck { checkCancelled(); false }
                ),
                checkCancelled
            )
        }
    }

    init {
        check(native != null) { "native_planetary_registration_create" }
    }

    /** Luminance owned by this PreparedFrame. It is independent of the source image storage. */
    internal class PreparedFrame internal constructor(
        internal val pixels: FloatArray,
        internal val owner: PlanetaryRegistration
    )

    private fun prepared(pixels: FloatArray) = PreparedFrame(pixels, this)

    internal fun prepareLuminance(plane: FloatArray): PreparedFrame {
        require(plane.size == width * height)
        return prepared(plane)
    }

    internal fun prepareFrame(image: LinearImage): PreparedFrame {
        require(image.width == width && image.height == height && image.channels == channels)
        val output = FloatArray(width * height)
        return prepared(requireNative().prepareLuminance(image, output, StackCancelCheck {
            checkCancelled()
            false
        }))
    }

    /** Worker-owned scratch. The caller must finish alignment/edge checks before filling it again. */
    internal fun prepareFrame(image: LinearImage, scratch: FloatArray): PreparedFrame {
        require(image.width == width && image.height == height && image.channels == channels)
        require(scratch.size == width * height)
        return prepared(requireNative().prepareLuminance(image, scratch, StackCancelCheck {
            checkCancelled()
            false
        }))
    }

    fun align(image: LinearImage): PlanetaryAlignment = align(prepareFrame(image), null)

    internal fun align(frame: PreparedFrame): PlanetaryAlignment = align(frame, null)

    internal fun alignGlobal(frame: PreparedFrame): PlanetaryAlignment {
        require(frame.owner === this) { "Prepared frame belongs to another registration" }
        val native = requireNative()
        return native.align(
            frame.pixels,
            native.hintBuffer(null),
            globalOnly = true,
            StackCancelCheck {
                checkCancelled()
                false
            }
        )
    }

    internal fun align(frame: PreparedFrame, hint: LocalShiftHint?): PlanetaryAlignment {
        require(frame.owner === this) { "Prepared frame belongs to another registration" }
        val native = requireNative()
        return requireNative().align(
            frame.pixels,
            native.hintBuffer(hint),
            globalOnly = false,
            StackCancelCheck {
                checkCancelled()
                false
            }
        )
    }

    internal fun edgeResidual(image: LinearImage, warp: PlanetaryWarp): Double =
        edgeResidual(prepareFrame(image), warp)

    internal fun edgeResidual(frame: PreparedFrame, warp: PlanetaryWarp): Double {
        require(frame.owner === this) { "Prepared frame belongs to another registration" }
        return requireNative().edgeResidual(
            frame.pixels,
            warp,
            StackCancelCheck {
                checkCancelled()
                false
            }
        )
    }

    private fun requireNative(): NativePlanetaryRegistration =
        checkNotNull(native) { "Planetary registration is closed" }

    override fun close() {
        native?.close()
        native = null
    }
}

/**
 * Mesh indices and interpolation fractions resolved once per image coordinate.
 */
internal class OffsetTable(val width: Int, val height: Int, val step: Int, val columns: Int, val rows: Int) {
    private val columnIndex = IntArray(width)
    private val columnNext = IntArray(width)
    private val columnFraction = DoubleArray(width)
    private val rowBase = IntArray(height)
    private val rowNextBase = IntArray(height)
    private val rowFraction = DoubleArray(height)

    init {
        for (x in 0 until width) {
            val grid = x.toDouble() / step
            val index = grid.toInt()
            columnIndex[x] = index
            columnNext[x] = min(columns - 1, index + 1)
            columnFraction[x] = grid - index
        }
        for (y in 0 until height) {
            val grid = y.toDouble() / step
            val index = grid.toInt()
            rowBase[y] = index * columns
            rowNextBase[y] = min(rows - 1, index + 1) * columns
            rowFraction[y] = grid - index
        }
    }

    fun offset(values: FloatArray, x: Int, y: Int): Double {
        val fx = columnFraction[x]
        val ix = columnIndex[x]
        val nx = columnNext[x]
        val fy = rowFraction[y]
        val top = rowBase[y]
        val bottom = rowNextBase[y]
        return (values[top + ix] * (1 - fx) + values[top + nx] * fx) * (1 - fy) +
            (values[bottom + ix] * (1 - fx) + values[bottom + nx] * fx) * fy
    }
}

/** Smooth partition-of-unity displacement interpolation, then bilinear mesh interpolation per pixel. */
internal class PlanetaryWarp(
    width: Int,
    height: Int,
    alignment: PlanetaryAlignment,
    checkCancelled: () -> Unit = {},
    workspace: Workspace? = null,
    referencePoints: List<PlanetaryAlignmentPoint>? = null,
    selectedPoints: IntArray? = null,
    globalFrame: Boolean = true,
    weighted: Boolean = false
) {
    val step = max(4, min(32, alignment.local.firstOrNull()?.point?.radius ?: 16))
    val columns = (width + step - 1) / step + 1
    val rows = (height + step - 1) / step + 1
    private val buffers = workspace?.buffers(columns * rows)
    val dx = buffers?.first ?: FloatArray(columns * rows)
    val dy = buffers?.second ?: FloatArray(columns * rows)
    val weights: FloatArray? = if (weighted) {
        workspace?.weights(columns * rows) ?: FloatArray(columns * rows)
    } else null
    val offsets: OffsetTable = workspace?.tables(width, height, step, columns, rows)
        ?: OffsetTable(width, height, step, columns, rows)
    var folded = false
        private set

    init {
        val cancel = StackCancelCheck {
            checkCancelled()
            false
        }
        folded = if (weighted) NativePlanetaryWarpBuilder.buildWeightedWarp(
            width,
            height,
            step,
            requireNotNull(referencePoints),
            alignment,
            globalFrame,
            requireNotNull(selectedPoints),
            dx,
            dy,
            checkNotNull(weights),
            cancel
        ) else NativePlanetaryWarpBuilder.buildWarp(
            width, height, step, alignment, dx, dy, cancel
        )
    }

    fun offset(values: FloatArray, x: Int, y: Int): Double =
        offsets.offset(values, x, y)

    fun weight(x: Int, y: Int): Double =
        weights?.let { offsets.offset(it, x, y) } ?: 1.0

    internal class Workspace {
        private var arrays = FloatArray(0) to FloatArray(0)
        private var weightArray = FloatArray(0)
        private var table: OffsetTable? = null

        fun buffers(size: Int): Pair<FloatArray, FloatArray> {
            if (arrays.first.size < size) arrays = FloatArray(size) to FloatArray(size)
            return arrays
        }

        fun weights(size: Int): FloatArray {
            if (weightArray.size < size) weightArray = FloatArray(size)
            return weightArray
        }

        fun tables(width: Int, height: Int, step: Int, columns: Int, rows: Int): OffsetTable {
            val current = table
            if (current == null || current.width != width || current.height != height ||
                current.step != step || current.columns != columns || current.rows != rows
            ) {
                table = OffsetTable(width, height, step, columns, rows)
            }
            return checkNotNull(table)
        }

        fun clear() {
            arrays = FloatArray(0) to FloatArray(0)
            weightArray = FloatArray(0)
            table = null
        }
    }
}
