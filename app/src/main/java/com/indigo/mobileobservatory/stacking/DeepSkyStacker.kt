package com.indigo.mobileobservatory.stacking

import kotlin.math.*
import java.util.concurrent.CancellationException

data class DeepSkyConfig(
    val minimumStars: Int = 6,
    val maxElongation: Double = 2.2,
    val minimumTransparency: Double = 0.35,
    val sigmaThreshold: Double = 5.0,
    val warmupSamples: Int = 5,
    val memoryBudgetBytes: Long = 192L * 1024 * 1024
)
enum class DeepSkyRejection { TOO_FEW_STARS, TRAILING, CLOUD, REGISTRATION, GEOMETRY, MEMORY_BUDGET, INVALID_PIXELS, FRAME_LIMIT }
data class DeepSkyStats(
    val received: Int = 0, val accepted: Int = 0, val rejected: Int = 0, val exposureSeconds: Double = 0.0,
    val stars: Int = 0, val registrationRmsPx: Double = 0.0, val rotationDegrees: Double = 0.0,
    val rejectedPixelSamples: Long = 0, val elapsedMs: Long = 0, val estimatedWorkingBytes: Long = 0,
    val estimatedNativeBytes: Long = 0, val accumulatorBackend: String = "pws_shift_add_sigma",
    val inputEncoding: String = "float32", val maximumInputQuantizationError: Double = 0.0
)
data class DeepSkyFrameResult(val accepted: Boolean, val reason: DeepSkyRejection?, val stats: DeepSkyStats)
data class DeepSkySnapshot(val image: LinearImage, val weights: PixelWeights, val stats: DeepSkyStats)

/**
 * Single worker ownership. Snapshot copies are consistent when called by that worker.
 * Cancellation discards this engine's accumulation; live pause lets an in-flight frame finish,
 * while reset/close cancels and discards the engine. Previously returned snapshots stay valid.
 */
class DeepSkyStacker(private val config: DeepSkyConfig = DeepSkyConfig(), private val livePreviewOverlap: Boolean = true,
                     private val reusableOfflineInput: Boolean = false, private val livePreviewMaxSide: Int? = null,
                     private val requireAdditionalSystemMemory: (Long) -> Unit = {}) {
    private val accumulatorBackend = DeepSkyAccumulatorBackend.PWS_SHIFT_ADD
    private val starDetectionWorkspace = StarRegistration.Workspace()
    private var reference: StarField? = null
    private var width = 0; private var height = 0; private var channels = 0
    private var native: NativeDeepSkyAccumulator? = null
    var stats = DeepSkyStats(); private set

    fun reset() {
        reference = null; width = 0; height = 0; channels = 0
        native?.close(); native = null
        starDetectionWorkspace.release()
        stats = DeepSkyStats()
    }

    /** Offline preselection fixes the reference before the accumulation pass. */
    internal fun primeReference(referenceField: StarField, referenceImage: LinearImage) {
        check(reference == null && stats.received == 0 && stats.accepted == 0) { "reference_already_initialized" }
        val imageWidth = referenceImage.width
        val imageHeight = referenceImage.height
        val imageChannels = referenceImage.channels
        require(imageWidth > 0 && imageHeight > 0 && imageChannels in listOf(1, 3))
        width = imageWidth; height = imageHeight; channels = imageChannels
        native = checkNotNull(accumulatorBackend.create(
            referenceImage,
            NativeDrizzleStackAccumulator.metrics(referenceField)
        )) {
            "native_${accumulatorBackend.name.lowercase()}_accumulator_create"
        }
        reference = referenceField
        stats = stats.copy(
            accumulatorBackend = accumulatorBackend.algorithmId,
            estimatedNativeBytes = accumulatorBackend.accumulatorBytes(
                imageWidth,
                imageHeight,
                imageChannels
            )
        )
    }

    fun add(image: LinearSamples, exposureSeconds: Double, cancelled: () -> Boolean = { false }): DeepSkyFrameResult {
        native?.releaseBorrowedExport()
        val start = System.nanoTime()
        stats = stats.copy(received = stats.received + 1)
        fun reject(reason: DeepSkyRejection): DeepSkyFrameResult {
            stats = stats.copy(rejected = stats.rejected + 1, elapsedMs = (System.nanoTime() - start) / 1_000_000)
            return DeepSkyFrameResult(false, reason, stats)
        }
        if (!image.allFinite() || !exposureSeconds.isFinite() || exposureSeconds < 0) return reject(DeepSkyRejection.INVALID_PIXELS)
        if (stats.accepted >= MAX_STACK_FRAMES) return reject(DeepSkyRejection.FRAME_LIMIT)
        if (reference != null && (image.width != width || image.height != height || image.channels != channels)) return reject(DeepSkyRejection.GEOMETRY)
        // Admission precedes accumulation. Offline rendering starts after the engine releases
        // its workspace; live decoding/accumulation and immutable previews can overlap.
        val materializedBytes = if (image is LinearImage) 0L
        else image.width.toLong() * image.height * image.channels * 4L
        val workingBytes = if (livePreviewOverlap) estimateWorkingBytes(image.width, image.height, image.channels,
            livePreviewMaxSide, image.storageBytes + materializedBytes)
            else estimateOfflineWorkingBytes(image.width, image.height, image.channels, reusableOfflineInput)
        if (workingBytes > config.memoryBudgetBytes) return reject(DeepSkyRejection.MEMORY_BUDGET)
        val stackImage: LinearImage
        val field: StarField
        try {
            stackImage = image as? LinearImage ?: materializeLinearImage(image, cancelled)
            field = StarRegistration.detect(stackImage, workspace = starDetectionWorkspace, cancelled = cancelled)
        } catch (cancel: CancellationException) {
            reset()
            throw CancellationException("Stack generation discarded: ${cancel.message.orEmpty()}")
        }
        stats = stats.copy(stars = field.stars.size, estimatedWorkingBytes = workingBytes)
        if (field.stars.size < config.minimumStars) return reject(DeepSkyRejection.TOO_FEW_STARS)
        if (field.medianElongation > config.maxElongation) return reject(DeepSkyRejection.TRAILING)
        val ref = reference
        val registration = try {
            if (ref != null) StarRegistration.match(ref, field, cancelled = cancelled)
                ?: return reject(DeepSkyRejection.REGISTRATION)
            else StarMatch(RigidTransform(), field.stars.size, 0.0, 1.0)
        } catch (cancel: CancellationException) {
            reset()
            throw CancellationException("Stack generation discarded: ${cancel.message.orEmpty()}")
        }
        if (ref != null && (registration.transparency < config.minimumTransparency || field.stars.size < ref.stars.size * 0.25 || field.background > ref.background + max(0.08, ref.noise * 20))) return reject(DeepSkyRejection.CLOUD)
        if (ref == null) {
            width = image.width; height = image.height; channels = image.channels
            requireAdditionalSystemMemory(
                accumulatorBackend.accumulatorBytes(width, height, channels))
            native = checkNotNull(accumulatorBackend.create(
                stackImage,
                NativeDrizzleStackAccumulator.metrics(field)
            )) {
                "native_${accumulatorBackend.name.lowercase()}_accumulator_create"
            }
            reference = field
            stats = stats.copy(
                accumulatorBackend = accumulatorBackend.algorithmId,
                estimatedNativeBytes = accumulatorBackend.accumulatorBytes(
                    width,
                    height,
                    channels
                )
            )
        }
        val nativeAccumulator = checkNotNull(native) { "native_accumulator_missing" }
        val frameMetrics = NativeDrizzleStackAccumulator.metrics(field)
        val rejectedPixels = try {
            nativeAccumulator.accumulate(stackImage, registration.transform, config,
                frameMetrics, StackCancelCheck { cancelled() })
        } catch (_: CoverageLimitException) {
            return reject(DeepSkyRejection.FRAME_LIMIT)
        } catch (_: CancellationException) {
            reset()
            throw CancellationException("Stack generation discarded")
        }
        stats = stats.copy(accepted = stats.accepted + 1, exposureSeconds = stats.exposureSeconds + exposureSeconds,
            registrationRmsPx = registration.rmsPixels,
            rotationDegrees = Math.toDegrees(atan2(registration.transform.sine, registration.transform.cosine)),
            rejectedPixelSamples = stats.rejectedPixelSamples + rejectedPixels, elapsedMs = (System.nanoTime() - start) / 1_000_000,
            inputEncoding = image.encoding,
            maximumInputQuantizationError = max(stats.maximumInputQuantizationError, image.maximumQuantizationError))
        return DeepSkyFrameResult(true, null, stats)
    }

    fun snapshot(): DeepSkySnapshot? {
        if (stats.accepted == 0) return null
        val finished = checkNotNull(native) { "native_accumulator_missing" }.finish()
        return DeepSkySnapshot(LinearImage(width, height, channels, finished.pixels),
            finished.coverage, stats)
    }

    internal fun previewSnapshot(maxSide: Int): DeepSkySnapshot? {
        if (stats.accepted == 0) return null
        val grid = StackPreviewGrid(width, height, maxSide)
        val pixels = FloatArray(grid.width * grid.height * channels)
        val count = IntArray(grid.width * grid.height)
        val nativeAccumulator = checkNotNull(native) { "native_accumulator_missing" }
        val rowMean = FloatArray(width * channels)
        val rowCounts = ShortArray(width)
        for (gy in 0 until grid.height) {
            val sourcePixel = grid.sourcePixel(gy * grid.width)
            val sourceY = sourcePixel / width
            nativeAccumulator.readRows(sourceY, 1, rowMean, null, rowCounts)
            for (gx in 0 until grid.width) {
                val sourceX = grid.sourcePixel(gy * grid.width + gx) % width
                val target = gy * grid.width + gx
                count[target] = rowCounts[sourceX].toInt() and 0xffff
                for (ch in 0 until channels) pixels[target * channels + ch] =
                    rowMean[sourceX * channels + ch]
            }
        }
        return DeepSkySnapshot(LinearImage(grid.width, grid.height, channels, pixels),
            PixelCoverage.fromInts(count), stats)
    }

    /** Only the serialized science worker may read this view while accumulation is held. */
    internal fun borrowedSnapshot(): DeepSkySnapshot? {
        if (stats.accepted == 0) return null
        val finished = checkNotNull(native) { "native_accumulator_missing" }.finishBorrowed()
        return DeepSkySnapshot(LinearImage(width, height, channels, finished.pixels),
            finished.coverage, stats)
    }

    internal fun borrowedExportBytes(): Long =
        if (stats.accepted == 0) 0L
        else width.toLong() * height * (channels * 4L + 2L)

    internal fun releaseBorrowedSnapshot() {
        native?.releaseBorrowedExport()
    }

    /** Finish a sequential offline pass by moving its accumulated arrays into the result.
     * Reset/reuse can never mutate that result. Live callers must keep using snapshot(). */
    internal fun takeResult(): DeepSkySnapshot? {
        check(!livePreviewOverlap) { "Live accumulation requires an independent snapshot" }
        val result = if (stats.accepted == 0) null else {
            val finished = checkNotNull(native) { "native_accumulator_missing" }
                .finish(releaseVariance = true)
            DeepSkySnapshot(LinearImage(width, height, channels, finished.pixels),
                finished.coverage, stats)
        }
        reset()
        return result
    }

    companion object {
        const val MAX_STACK_FRAMES = 65_535
        const val FRAME_LIMITATION = "At most 65,535 frames can be accepted in one stack."
        // This estimate covers JVM-managed science buffers only. Rust accumulator storage
        // is reported through the separate native envelope and never charged to this heap.
        fun estimateWorkingBytes(width: Int, height: Int, channels: Int, previewMaxSide: Int? = null,
                                 inputStorageBytes: Long = width.toLong() * height * channels * 4): Long {
            val headroom = 8L * 1024 * 1024
            return if (previewMaxSide == null) {
                Math.addExact(inputStorageBytes, headroom)
            } else {
                Math.addExact(
                    Math.addExact(
                        StackPreviewGrid.workingBytes(width, height, channels, previewMaxSide),
                        inputStorageBytes
                    ),
                    headroom
                )
            }
        }
        // Decoder/master storage is supplied separately by the offline coordinator. Generic
        // sources keep old/new read headroom; only the explicit buffered contract saves it.
        internal fun estimateOfflineWorkingBytes(width: Int, height: Int, channels: Int, reusableInput: Boolean = false,
                                                 backend: DeepSkyAccumulatorBackend =
                                                     DeepSkyAccumulatorBackend.PWS_SHIFT_ADD): Long =
            OfflineDeepSkyMemory.estimate(width, height, channels, reusableInput, backend = backend).stackingBytes
        internal fun materializeLinearImage(image: LinearSamples, cancelled: () -> Boolean): LinearImage {
            val count = Math.multiplyExact(image.pixelCount, image.channels)
            val pixels = FloatArray(count)
            for (index in 0 until count) {
                if (index % 16_384 == 0 && cancelled()) {
                    throw CancellationException("Stack generation discarded")
                }
                pixels[index] = image.sample(index)
            }
            return LinearImage(image.width, image.height, image.channels, pixels)
        }
        const val REJECTION_LIMITATION = "Temporal sigma rejection starts after 5 valid samples per pixel. Early outliers and persistent hot pixels are not guaranteed to be removed; use dark calibration/dithering for persistent defects. Uncalibrated by default."
    }
}
