package com.indigo.mobileobservatory.stacking

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.EOFException
import java.util.PriorityQueue
import kotlin.math.*

/** Caller owns and closes the source. Each read must return an independently owned linear image. */
interface PlanetaryFrameSource : Closeable {
    val frameCount: Long
    val width: Int
    val height: Int
    val channels: Int
    val physicalEdges: PlanetaryImageEdges get() = PlanetaryImageEdges()
    /** The caller separately budgets bounded native decoder/calibration scratch. */
    val boundedDecode: Boolean get() = false
    fun readFrame(index: Long): LinearImage
    /** Zero means unknown, never inferred from video FPS. */
    fun exposureSeconds(index: Long): Double = 0.0
}

/** Synchronous bounded decoder. Destinations belong to the caller and must never be retained.
 * Luminance must equal [PlanetarySampling.luma] after the same calibration/demosaic/Bin steps.
 * The independently owned [readFrame] contract remains available for other consumers. */
internal interface BufferedPlanetaryFrameSource : PlanetaryFrameSource {
    override val boundedDecode: Boolean get() = true
    fun readFrameInto(index: Long, destination: FloatArray): LinearImage
    fun readLuminanceInto(index: Long, destination: FloatArray): LinearImage
}

data class PlanetaryOptions(
    val roi: PixelRoi? = null,
    val localAlignment: Boolean = true,
    val alignmentPatchSize: Int? = null,
    val maxAlignmentPoints: Int = 96,
    val maxGlobalShift: Int = 32,
    val maxLocalShift: Int = 5,
    val minimumGlobalCorrelation: Double = .7,
    val minimumLocalCorrelation: Double = .65,
    val maximumEdgeResidual: Double = .24,
    val referenceFrames: Int = 1,
    val perPointSelection: Boolean = false,
    val memoryBudgetBytes: Long = 256L * 1024 * 1024
)

data class PlanetarySelection(val percent: Double = 25.0, val count: Long? = null) {
    internal fun selectedCount(valid: Long): Long {
        require(percent.isFinite() && percent > 0 && percent <= 100) { "Keep percentage must be in (0, 100]" }
        require(count == null || count > 0) { "Keep frame count must be positive" }
        return (count ?: ceil(valid * percent / 100).toLong()).coerceIn(1, valid)
    }
}

enum class PlanetaryPhase { READ, ANALYZE, REGISTER, STACK, COMPLETE }
data class PlanetaryProgress(val phase: PlanetaryPhase, val completed: Long, val total: Long)
data class PlanetaryControl(
    val checkCancelled: () -> Unit = {},
    val progress: (PlanetaryProgress) -> Unit = {}
)

/** Fixed-size score histogram + a disk-spooled 5-byte record per input frame; no frame-count-sized array. */
class PlanetaryAnalysis internal constructor(
    internal val indexFile: File,
    val frameCount: Long,
    val validFrames: Long,
    val referenceFrame: Long,
    val histogram: LongArray,
    val rejectionCounts: Map<PlanetaryRejection, Long>,
    internal val referenceCandidates: LongArray,
    val options: PlanetaryOptions,
    val width: Int,
    val height: Int,
    val channels: Int,
    val estimatedPeakBytes: Long,
    val elapsedMillis: Long,
    internal val rankHistogram: LongArray
) : Closeable {
    @Volatile private var closed = false
    internal fun checkOpen() { check(!closed && indexFile.isFile) { "Quality analysis has been closed; analyze the source again" } }
    override fun close() { closed = true; indexFile.delete() }
}

data class PlanetaryStackStats(
    val inputFrames: Long,
    val qualityValidFrames: Long,
    val selectedFrames: Long,
    val stackedFrames: Long,
    val referenceFrame: Long,
    val referenceFramesUsed: Long,
    val alignmentPoints: Int,
    val pointSelectedFrames: Long = 0,
    val modeCounts: Map<PlanetaryRegistrationMode, Long>,
    val rejectionCounts: Map<PlanetaryRejection, Long>,
    val meanCorrelation: Double,
    val effectiveExposureSeconds: Double,
    val framesWithUnknownExposure: Long,
    val elapsedMillis: Long,
    val estimatedPeakBytes: Long,
    val cpuWorkers: Int = 1
)
data class PlanetaryStackResult(val image: LinearImage, val weights: PixelWeights, val stats: PlanetaryStackStats)

/**
 * Sequential, bounded-memory, cancellable two-pass lucky-imaging stacker. Run off the main thread.
 * Selection is a 16-bit quality order statistic, resolved deterministically by frame order for ties.
 * Up to 65,536 histogram counters stay in RAM regardless of recording duration.
 * Reference is the best individual frame. APs refine local motion; weights blend displacement fields.
 * Output stays linear and unsharpened. Deconvolution and planet derotation are intentionally separate.
 */
class PlanetaryStacker {
    companion object {
        const val MAX_PIXELS = LinearImage.MAX_PIXELS
        const val MAX_SELECTED_FRAMES = DeepSkyStacker.MAX_STACK_FRAMES.toLong()
        /** Includes decode scratch, two input images, two gray planes, double sums, weights, output + preview/post scratch. */
        fun estimatedPeakBytes(width: Int, height: Int, channels: Int, boundedDecode: Boolean = false,
                               reusableInput: Boolean = false, weighted: Boolean = false): Long {
            val weightBytes = if (weighted) width.toLong() * height * 8L else 0L
            return if (reusableInput) {
                require(boundedDecode)
                // One caller-owned Float input becomes the result. Double sums, UInt16 coverage
                // and two gray planes stay resident. Reserve the largest reusable dx/dy mesh plus
                // 8 MiB for quality/index/metadata; decoder/calibration tiles are added separately.
                val meshColumns = (width.toLong() + 3) / 4 + 1
                val meshRows = (height.toLong() + 3) / 4 + 1
                width.toLong() * height * (channels * 12L + 11L) + weightBytes +
                    meshColumns * meshRows * 8 + 8L * 1024 * 1024
            } else if (boundedDecode) {
                // Reference + old/new input + result (4 Float channel images), Double sums,
                // reference/current reusable gray planes and Float coverage. Post-processing
                // runs after this worker returns; its lower live set fits the same reserve.
                width.toLong() * height * (channels * 24L + 11L) + weightBytes + 8L * 1024 * 1024
            } else Math.multiplyExact(Math.multiplyExact(width.toLong(), height.toLong()),
                channels * 32L + 23L) + weightBytes + 2L * 1024 * 1024
        }

        internal fun stackMemory(width: Int, height: Int, channels: Int, bounded: Boolean,
                                reusable: Boolean, weighted: Boolean = false): StackWorkingSet {
            val pixels = width.toLong() * height
            val legacy = estimatedPeakBytes(width, height, channels, bounded, reusable, weighted)
            val weightBytes = if (weighted) pixels * 8L else 0L
            val accumulator = pixels * (8L * channels + 2L) + weightBytes
            val mesh = LivePlanetaryEngine.meshBytes(width, height)
            // A bounded decoder transfers its one input image at finish. RGB, two gray
            // planes, and the dense count copy + optional packed counts may coexist.
            val heap = if (reusable) pixels * (4L * channels + 8L) + mesh + LiveStackMemory.HEADROOM +
                pixels * 4L
                else legacy - accumulator
            // JNI may copy, rather than pin, all of GetArrayElements' operands.
            val nativeBytes = accumulator + (width.toLong() + height) * 24L +
                pixels * channels * 4L + maxOf(pixels * 2L, mesh)
            return StackWorkingSet(heap, heap + nativeBytes)
        }
    }

    fun analyze(source: PlanetaryFrameSource, options: PlanetaryOptions = PlanetaryOptions(), cacheDirectory: File,
                control: PlanetaryControl = PlanetaryControl()): PlanetaryAnalysis {
        val start = System.nanoTime()
        validate(source, options)
        control.checkCancelled()
        val buffered = source as? BufferedPlanetaryFrameSource
        val luminance = buffered?.let { FloatArray(source.width * source.height) }
        require(cacheDirectory.isDirectory || cacheDirectory.mkdirs()) { "Cannot create quality cache; choose writable storage" }
        val needed = Math.addExact(Math.multiplyExact(source.frameCount, 5L), 1024L * 1024)
        require(cacheDirectory.usableSpace >= needed) { "Not enough storage for quality analysis; free at least $needed bytes" }
        val index = File.createTempFile("planetary-quality-", ".idx", cacheDirectory)
        try {
            val ranks = LongArray(65536)
            val distribution = LongArray(64)
            val reasons = linkedMapOf<PlanetaryRejection, Long>()
            val candidateLimit = options.referenceFrames.coerceAtMost(64)
            val candidates = PriorityQueue<Pair<Double, Long>>(
                compareBy<Pair<Double, Long>> { it.first }.thenByDescending { it.second }
            )
            var bestScore = -1.0; var bestFrame = -1L; var valid = 0L
            val roi = options.roi ?: PixelRoi(0, 0, source.width, source.height)
            DataOutputStream(index.outputStream().buffered(64 * 1024)).use { out ->
                var frame = 0L
                while (frame < source.frameCount) {
                    control.checkCancelled()
                    control.progress(PlanetaryProgress(PlanetaryPhase.READ, frame, source.frameCount))
                    val image = if (buffered == null) source.readFrame(frame)
                        else buffered.readLuminanceInto(frame, checkNotNull(luminance)).also {
                            require(it.pixels === luminance) { "Decoder did not fill the caller's buffer" }
                        }
                    validateFrame(image, source, if (buffered == null) source.channels else 1)
                    val q = PlanetaryQualityEstimator.measure(image, roi, source.physicalEdges, control.checkCancelled)
                    val rank = (q.score * 65535).roundToInt().coerceIn(0, 65535)
                    out.writeInt(rank); out.writeByte(q.rejection.ordinal)
                    if (q.rejection == PlanetaryRejection.NONE) {
                        valid++; ranks[rank]++; distribution[rank / 1024]++
                        if (q.score > bestScore) { bestScore = q.score; bestFrame = frame }
                        val candidate = q.score to frame
                        if (candidates.size < candidateLimit) candidates += candidate
                        else if (candidateLimit > 0 && candidates.comparator().compare(candidate, candidates.peek()) > 0) {
                            candidates.poll()
                            candidates += candidate
                        }
                    } else reasons[q.rejection] = (reasons[q.rejection] ?: 0L) + 1
                    frame++
                    control.progress(PlanetaryProgress(PlanetaryPhase.ANALYZE, frame, source.frameCount))
                }
            }
            require(valid > 0) { "No usable target frames; adjust ROI, exposure or focus (${reasons.entries.joinToString { "${it.key}: ${it.value}" }})" }
            val referenceCandidates = candidates.toList()
                .sortedWith(compareByDescending<Pair<Double, Long>> { it.first }.thenBy { it.second })
                .map { it.second }
                .toLongArray()
            val memory = stackMemory(
                source.width,
                source.height,
                source.channels,
                source.boundedDecode,
                buffered != null,
                options.perPointSelection
            )
            return PlanetaryAnalysis(index, source.frameCount, valid, bestFrame, distribution, reasons,
                referenceCandidates, options,
                source.width, source.height, source.channels,
                memory.totalBytes,
                (System.nanoTime() - start) / 1_000_000, ranks)
        } catch (error: Throwable) { index.delete(); throw error }
    }

    private data class CompositeReference(
        val registration: PlanetaryRegistration,
        val framesUsed: Long
    )

    private data class PointSelectionState(
        val selector: NativePlanetaryPointSelector,
        val globalFrames: LongArray,
        val contributingFrames: LongArray,
        val estimatedPeakBytes: Long
    )

    private fun buildCompositeReference(
        source: PlanetaryFrameSource,
        buffered: BufferedPlanetaryFrameSource?,
        candidates: LongArray,
        options: PlanetaryOptions,
        roi: PixelRoi,
        framePixels: FloatArray?,
        grayScratch: FloatArray,
        control: PlanetaryControl
    ): CompositeReference? {
        val selected = candidates.take(options.referenceFrames.coerceAtMost(candidates.size))
        if (selected.size < 2) return null
        control.checkCancelled()
        fun readInput(index: Long): LinearImage =
            if (buffered == null) {
                source.readFrame(index)
            } else {
                val destination = checkNotNull(framePixels)
                buffered.readFrameInto(index, destination).also {
                    require(it.pixels === destination) { "Decoder did not fill the caller's buffer" }
                }
            }
        val base = readInput(selected.first())
        validateFrame(base, source)
        val rigidOptions = options.copy(localAlignment = false, referenceFrames = 1)
        val baseRegistration = PlanetaryRegistration(
            base, roi, rigidOptions, control.checkCancelled
        )
        val reference = NativePlanetaryReference.create(base) ?: run {
            baseRegistration.close()
            error("native_planetary_reference_create")
        }
        var framesUsed = 1L
        try {
            control.progress(PlanetaryProgress(PlanetaryPhase.REGISTER, 1, selected.size.toLong()))
            val workspace = PlanetaryWarp.Workspace()
            for (index in 1 until selected.size) {
                control.checkCancelled()
                val image = readInput(selected[index])
                validateFrame(image, source)
                val prepared = baseRegistration.prepareFrame(image, grayScratch)
                val alignment = baseRegistration.align(prepared)
                if (alignment.rejection == PlanetaryRejection.NONE) {
                    val rigid = alignment.copy(local = emptyList(), mode = PlanetaryRegistrationMode.GLOBAL)
                    val warp = PlanetaryWarp(
                        source.width, source.height, rigid, control.checkCancelled, workspace
                    )
                    if (!warp.folded) {
                        reference.accumulate(image, warp, StackCancelCheck {
                            control.checkCancelled()
                            false
                        })
                        framesUsed++
                    }
                }
                control.progress(PlanetaryProgress(
                    PlanetaryPhase.REGISTER, index + 1L, selected.size.toLong()
                ))
            }
            if (framesUsed <= 1) return null
            // The caller-owned input buffer becomes the composite reference and later the
            // final stack input. Transfer occurs after all source frames have been consumed.
            val pixels = framePixels ?: FloatArray(source.width * source.height * source.channels)
            reference.finish(pixels, StackCancelCheck {
                control.checkCancelled()
                false
            })
            reference.close()
            val composite = LinearImage(source.width, source.height, source.channels, pixels)
            val registration = PlanetaryRegistration(
                composite, roi, options, control.checkCancelled
            )
            return CompositeReference(registration, framesUsed)
        } finally {
            baseRegistration.close()
            reference.close()
        }
    }

    private fun selectPerPointFrames(
        source: PlanetaryFrameSource,
        buffered: BufferedPlanetaryFrameSource?,
        analysis: PlanetaryAnalysis,
        registration: PlanetaryRegistration,
        selected: Long,
        threshold: Int,
        tiesRemaining: Long,
        grayScratch: FloatArray,
        control: PlanetaryControl,
        systemMemoryBudgetBytes: Long
    ): PointSelectionState {
        require(registration.points.size >= 3) { "Point selection requires at least three alignment points" }
        val candidateBytes = selected * registration.points.size * 32L
        val unionUpperBound = minOf(
            source.frameCount,
            selected + selected * registration.points.size
        )
        val arrayBytes = unionUpperBound * 16L + selected * 8L
        val selectionBytes = candidateBytes + arrayBytes
        val baseMemory = stackMemory(
            source.width,
            source.height,
            source.channels,
            source.boundedDecode,
            buffered != null,
            weighted = true
        )
        val admissionBytes = baseMemory.heapBytes + selectionBytes
        val estimatedPeakBytes = baseMemory.totalBytes + selectionBytes
        require(admissionBytes <= analysis.options.memoryBudgetBytes) {
            "Per-point selection needs about ${estimatedPeakBytes / 1048576} MiB; reduce the keep count or ROI"
        }
        require(estimatedPeakBytes <= systemMemoryBudgetBytes) { "memory_budget" }
        val selector = checkNotNull(NativePlanetaryPointSelector.create(
            source.width,
            source.height,
            selected.toInt(),
            registration.points
        )) { "native_planetary_point_selection_create" }
        val globalFrames = LongArray(selected.toInt())
        var globalCount = 0
        var ties = tiesRemaining
        try {
            DataInputStream(analysis.indexFile.inputStream().buffered(64 * 1024)).use { input ->
                var frame = 0L
                while (frame < source.frameCount) {
                    control.checkCancelled()
                    val rank: Int
                    val rejected: Int
                    try {
                        rank = input.readInt()
                        rejected = input.readUnsignedByte()
                    } catch (error: EOFException) {
                        throw IllegalStateException("Quality cache is truncated; analyze again", error)
                    }
                    val globalChoice = rejected == PlanetaryRejection.NONE.ordinal &&
                        (rank > threshold || (rank == threshold && ties > 0))
                    if (globalChoice) {
                        globalFrames[globalCount++] = frame
                        if (rank == threshold) ties--
                    }
                    if (rejected == PlanetaryRejection.NONE.ordinal) {
                        control.progress(PlanetaryProgress(PlanetaryPhase.ANALYZE, frame, source.frameCount))
                        val luminance = if (buffered != null) {
                            buffered.readLuminanceInto(frame, grayScratch).also {
                                require(it.pixels === grayScratch) { "Decoder did not fill the caller's buffer" }
                            }
                        } else {
                            val image = source.readFrame(frame)
                            validateFrame(image, source)
                            registration.prepareFrame(image, grayScratch)
                            LinearImage(source.width, source.height, 1, grayScratch)
                        }
                        validateFrame(luminance, source, 1)
                        val prepared = registration.prepareLuminance(grayScratch)
                        val alignment = registration.alignGlobal(prepared)
                        if (alignment.rejection == PlanetaryRejection.NONE) {
                            selector.add(
                                grayScratch,
                                frame,
                                rank,
                                alignment.global,
                                StackCancelCheck {
                                    control.checkCancelled()
                                    false
                                }
                            )
                        }
                    }
                    frame++
                }
            }
            val selectedByPoints = selector.selectedFrames()
            val globals = globalFrames.copyOf(globalCount).also { it.sort() }
            val contributing = mergeFrameSets(globals, selectedByPoints)
            checkPlanetaryContributionCount(contributing.size)
            return PointSelectionState(
                selector,
                globals,
                contributing,
                estimatedPeakBytes
            )
        } catch (error: Throwable) {
            selector.close()
            throw error
        }
    }

    private fun selectedPointsFor(
        selector: NativePlanetaryPointSelector,
        registration: PlanetaryRegistration,
        frame: Long,
        alignment: PlanetaryAlignment
    ): Pair<IntArray, PlanetaryAlignment> {
        val selected = selector.pointsFor(frame)
        val local = alignment.local.filter { shift ->
            registration.points.indexOfFirst {
                it === shift.point || (it.x == shift.point.x && it.y == shift.point.y)
            }.let { it >= 0 && selected.binarySearch(it) >= 0 }
        }
        val mode = when {
            local.size >= 3 -> PlanetaryRegistrationMode.MULTIPOINT
            alignment.mode == PlanetaryRegistrationMode.GLOBAL_LOW_TEXTURE ->
                PlanetaryRegistrationMode.GLOBAL_LOW_TEXTURE
            local.isNotEmpty() -> PlanetaryRegistrationMode.GLOBAL_LOCAL_FALLBACK
            else -> PlanetaryRegistrationMode.GLOBAL
        }
        return selected to alignment.copy(local = local, mode = mode)
    }

    private fun containsFrame(frames: LongArray, frame: Long): Boolean =
        frames.binarySearch(frame) >= 0

    private fun mergeFrameSets(first: LongArray, second: LongArray): LongArray {
        fun size(): Int {
            var left = 0
            var right = 0
            var count = 0
            var previous = -1L
            while (left < first.size || right < second.size) {
                val value = when {
                    right >= second.size -> first[left++]
                    left >= first.size -> second[right++]
                    first[left] <= second[right] -> first[left++]
                    else -> second[right++]
                }
                if (count == 0 || value != previous) {
                    previous = value
                    count++
                }
            }
            return count
        }

        val result = LongArray(size())
        var left = 0
        var right = 0
        var output = 0
        while (left < first.size || right < second.size) {
            val value = when {
                right >= second.size -> first[left++]
                left >= first.size -> second[right++]
                first[left] <= second[right] -> first[left++]
                else -> second[right++]
            }
            if (output == 0 || value != result[output - 1]) result[output++] = value
        }
        return result
    }

    internal fun checkPlanetaryContributionCount(count: Int) {
        require(count >= 0 && count.toLong() <= MAX_SELECTED_FRAMES) {
            "Per-point selection contributes $count frames; reduce keep count or alignment points " +
                "to at most $MAX_SELECTED_FRAMES"
        }
    }

    fun stack(source: PlanetaryFrameSource, analysis: PlanetaryAnalysis,
              selection: PlanetarySelection = PlanetarySelection(),
              control: PlanetaryControl = PlanetaryControl(),
              systemMemoryBudgetBytes: Long = Long.MAX_VALUE): PlanetaryStackResult {
        val start = System.nanoTime()
        analysis.checkOpen()
        require(source.frameCount == analysis.frameCount && source.width == analysis.width && source.height == analysis.height && source.channels == analysis.channels) {
            "Source changed since analysis; analyze it again"
        }
        validate(source, analysis.options)
        val selected = selection.selectedCount(analysis.validFrames)
        require(selected <= MAX_SELECTED_FRAMES) { "Keep at most $MAX_SELECTED_FRAMES frames in a single stack" }
        var above = 0L; var threshold = 65535
        while (threshold > 0 && above + analysis.rankHistogram[threshold] < selected) { above += analysis.rankHistogram[threshold]; threshold-- }
        var tiesRemaining = selected - above
        control.checkCancelled()
        val buffered = source as? BufferedPlanetaryFrameSource
        val options = analysis.options
        val roi = options.roi ?: PixelRoi(0, 0, source.width, source.height)
        val framePixels = buffered?.let { FloatArray(source.width * source.height * source.channels) }
        val grayScratch = FloatArray(source.width * source.height)
        val composite = if (options.referenceFrames > 1 && analysis.referenceCandidates.size > 1) {
            buildCompositeReference(
                source,
                buffered,
                analysis.referenceCandidates,
                options,
                roi,
                framePixels,
                grayScratch,
                control
            )
        } else null
        // Generic sources keep their independently owned identity reference. Bounded decoders
        // retain only its luminance and reread selected RGB into one caller-owned input.
        val reference = if (composite == null && buffered == null) {
            source.readFrame(analysis.referenceFrame).also { validateFrame(it, source) }
        } else null
        val registration = when {
            composite != null -> composite.registration
            buffered == null -> PlanetaryRegistration(
                checkNotNull(reference), roi, options, control.checkCancelled
            )
            else -> {
                val referenceGray = FloatArray(source.width * source.height)
                val gray = buffered.readLuminanceInto(analysis.referenceFrame, referenceGray)
                validateFrame(gray, source, 1)
                require(gray.pixels === referenceGray) { "Decoder did not fill the caller's buffer" }
                PlanetaryRegistration.fromLuminance(
                    gray, source.channels, roi, options, control.checkCancelled
                )
            }
        }
        val referenceFramesUsed = composite?.framesUsed ?: 1L
        val compositeReference = composite != null
        val pointSelection = try {
            if (options.perPointSelection) selectPerPointFrames(
                source,
                buffered,
                analysis,
                registration,
                selected,
                threshold,
                tiesRemaining,
                grayScratch,
                control,
                systemMemoryBudgetBytes
            ) else null
        } catch (error: Throwable) {
            registration.close()
            throw error
        }
        val nativeAccumulator = try {
            checkNotNull(if (pointSelection == null) {
                NativePlanetaryAccumulator.create(source.width, source.height, source.channels)
            } else {
                NativePlanetaryAccumulator.createWeighted(source.width, source.height, source.channels)
            }) { "native_planetary_stack_create" }
        } catch (error: Throwable) {
            pointSelection?.selector?.close()
            registration.close()
            throw error
        }
        try {
            val warpWorkspace = PlanetaryWarp.Workspace()
            val hint = if (options.localAlignment) LocalShiftHint() else null
            val modes = linkedMapOf<PlanetaryRegistrationMode, Long>()
            val reasons = analysis.rejectionCounts.toMutableMap()
            var accepted = 0L; var processed = 0L; var totalCorrelation = 0.0; var exposure = 0.0; var unknownExposure = 0L
            val pointFrames = pointSelection?.contributingFrames
            val workTotal = pointFrames?.size?.toLong() ?: selected
            DataInputStream(analysis.indexFile.inputStream().buffered(64 * 1024)).use { input ->
                var frame = 0L
                while (frame < source.frameCount) {
                    control.checkCancelled()
                    val choose = if (pointFrames != null) {
                        containsFrame(pointFrames, frame)
                    } else {
                        val rank: Int
                        val rejected: Int
                        try {
                            rank = input.readInt()
                            rejected = input.readUnsignedByte()
                        } catch (error: EOFException) {
                            throw IllegalStateException("Quality cache is truncated; analyze again", error)
                        }
                        val selectedHere = rejected == PlanetaryRejection.NONE.ordinal &&
                            (rank > threshold || (rank == threshold && tiesRemaining > 0))
                        if (selectedHere && rank == threshold) tiesRemaining--
                        selectedHere
                    }
                    if (choose) {
                        control.progress(PlanetaryProgress(PlanetaryPhase.READ, processed, workTotal))
                        val image = if (buffered != null) buffered.readFrameInto(frame, checkNotNull(framePixels)).also {
                            require(it.pixels === framePixels) { "Decoder did not fill the caller's buffer" }
                        } else if (pointFrames == null && !compositeReference && frame == analysis.referenceFrame) checkNotNull(reference)
                            else source.readFrame(frame)
                        validateFrame(image, source)
                        control.progress(PlanetaryProgress(PlanetaryPhase.REGISTER, processed, workTotal))
                        val identityReference = pointFrames == null && !compositeReference && frame == analysis.referenceFrame
                        val prepared = if (identityReference) null else registration.prepareFrame(image, grayScratch)
                        val rawAlignment = if (identityReference) PlanetaryAlignment(
                            PlanetaryShift(0.0, 0.0, 1.0), emptyList(), registration.points.size,
                            if (!options.localAlignment) PlanetaryRegistrationMode.GLOBAL else if (registration.points.size < 3) PlanetaryRegistrationMode.GLOBAL_LOW_TEXTURE else PlanetaryRegistrationMode.MULTIPOINT
                        ) else registration.align(checkNotNull(prepared), hint)
                        val selectedPoints: IntArray
                        val alignment: PlanetaryAlignment
                        if (pointSelection != null) {
                            val filteredSelection = selectedPointsFor(
                                pointSelection.selector, registration, frame, rawAlignment
                            )
                            selectedPoints = filteredSelection.first
                            alignment = filteredSelection.second
                        } else {
                            selectedPoints = IntArray(0)
                            alignment = rawAlignment
                        }
                        var reason = alignment.rejection
                        if (pointSelection != null && selectedPoints.isEmpty() &&
                            !containsFrame(pointSelection.globalFrames, frame)) {
                            reason = PlanetaryRejection.LOCAL_MATCH
                        }
                        if (reason == PlanetaryRejection.NONE) {
                            val warp = PlanetaryWarp(
                                source.width,
                                source.height,
                                alignment,
                                control.checkCancelled,
                                warpWorkspace,
                                registration.points.takeIf { pointSelection != null },
                                selectedPoints.takeIf { pointSelection != null },
                                globalFrame = pointSelection == null ||
                                    containsFrame(checkNotNull(pointSelection).globalFrames, frame),
                                weighted = pointSelection != null
                            )
                            if (warp.folded) reason = PlanetaryRejection.FOLDED_WARP
                            else if (prepared != null && registration.edgeResidual(prepared, warp) > options.maximumEdgeResidual) reason = PlanetaryRejection.EDGE_MISMATCH
                            else {
                                control.progress(PlanetaryProgress(PlanetaryPhase.STACK, processed, workTotal))
                                val cancel = StackCancelCheck {
                                    control.checkCancelled()
                                    false
                                }
                                if (pointSelection == null) {
                                    nativeAccumulator.accumulate(image, warp, cancel)
                                } else {
                                    nativeAccumulator.accumulateWeighted(image, warp, cancel)
                                }
                                if (hint != null && alignment.mode == PlanetaryRegistrationMode.MULTIPOINT)
                                    hint.record(registration.points, alignment)
                                accepted++
                                totalCorrelation += alignment.global.correlation
                                modes[alignment.mode] = (modes[alignment.mode] ?: 0L) + 1
                                val seconds = source.exposureSeconds(frame)
                                if (seconds.isFinite() && seconds > 0) {
                                    exposure += seconds
                                } else {
                                    unknownExposure++
                                }
                            }
                        }
                        if (reason != PlanetaryRejection.NONE) {
                            reasons[reason] = (reasons[reason] ?: 0L) + 1
                        }
                        processed++
                    }
                    frame++
                }
            }
            check(processed == workTotal) { "Quality or point-selection cache changed; analyze again" }
            require(accepted > 0) { "No frames passed registration; use a larger ROI or improve tracking" }
            // All inputs have been consumed. Transfer this buffer to the immutable result after normalization.
            val output = framePixels ?: FloatArray(source.width * source.height * source.channels)
            val coverage = nativeAccumulator.finish(output, StackCancelCheck {
                control.checkCancelled()
                false
            })
            control.progress(PlanetaryProgress(PlanetaryPhase.COMPLETE, workTotal, workTotal))
            return PlanetaryStackResult(LinearImage(source.width, source.height, source.channels, output), coverage,
                PlanetaryStackStats(source.frameCount, analysis.validFrames, selected, accepted,
                    analysis.referenceFrame, referenceFramesUsed, registration.points.size,
                    pointSelection?.contributingFrames?.size?.toLong() ?: 0,
                    modes, reasons, totalCorrelation / accepted, exposure, unknownExposure,
                    (System.nanoTime() - start) / 1_000_000,
                    maxOf(analysis.estimatedPeakBytes, pointSelection?.estimatedPeakBytes ?: 0L)))
        } finally {
            nativeAccumulator.close()
            pointSelection?.selector?.close()
            registration.close()
        }
    }

    private fun validate(source: PlanetaryFrameSource, options: PlanetaryOptions) {
        require(source.width >= 12 && source.height >= 12 && source.channels in listOf(1, 3) && source.frameCount > 0) { "Unsupported or empty recording" }
        require(source.width.toLong() * source.height <= MAX_PIXELS) { "processing_size" }
        // memoryBudgetBytes is the JVM heap ceiling. The coordinator separately admits the
        // native accumulator and point-selection index against the physical system budget.
        val bytes = stackMemory(source.width, source.height, source.channels,
            source.boundedDecode, source is BufferedPlanetaryFrameSource).heapBytes
        require(bytes <= options.memoryBudgetBytes) { "Stack needs about ${bytes / 1048576} MiB; choose a smaller recording ROI or free memory" }
        options.roi?.checked(source.width, source.height)
        require(options.referenceFrames in 1..64)
        require(!options.perPointSelection || options.localAlignment) {
            "Per-point selection requires local alignment"
        }
        require(options.maxAlignmentPoints in 3..256 && options.maxGlobalShift in 2..128 && options.maxLocalShift in 2..16)
        require(options.alignmentPatchSize == null || options.alignmentPatchSize in 12..128)
        require(options.minimumGlobalCorrelation in .1..1.0 && options.minimumLocalCorrelation in .1..1.0)
        require(options.maximumEdgeResidual in .05..1.0)
    }

    private fun validateFrame(image: LinearImage, source: PlanetaryFrameSource, channels: Int = source.channels) {
        require(image.width == source.width && image.height == source.height && image.channels == channels &&
            image.pixels.size.toLong() == source.width.toLong() * source.height * channels) { "Recording frame dimensions changed or data are truncated" }
    }

}
