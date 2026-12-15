package com.indigo.mobileobservatory.stacking

import com.indigo.mobileobservatory.recording.SERReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Maintainer-machine acceptance for real SER fixtures. The test is dormant unless the parity
 * directories and source files are supplied, so ordinary CI remains independent of local media.
 */
class PlanetaryCppRustParityTest {
    private data class Metadata(
        val width: Int,
        val height: Int,
        val channels: Int,
        val count: Int,
        val firstFrame: Int,
        val shifts: DoubleArray
    )

    private data class Difference(
        val maximum: Float,
        val mean: Double,
        val rms: Double
    )

    private data class RealEngineRun(
        val analysisMs: Long,
        val observedJvmHeapUsedPeakBytes: Long,
        val stats: PlanetaryStackStats
    )

    private fun metadata(directory: File): Metadata {
        val rows = File(directory, "meta.txt").readLines().filter { it.isNotBlank() }
        val header = rows.first().trim().split(Regex("\\s+"))
        val shifts = DoubleArray((rows.size - 1) * 2)
        rows.drop(1).forEachIndexed { index, row ->
            val values = row.trim().split(Regex("\\s+"))
            shifts[index * 2] = values[1].toDouble()
            shifts[index * 2 + 1] = values[2].toDouble()
        }
        return Metadata(
            width = header[0].toInt(),
            height = header[1].toInt(),
            channels = header[2].toInt(),
            count = header[3].toInt(),
            firstFrame = header[4].toInt(),
            shifts = shifts
        )
    }

    private fun floats(file: File, expected: Int): FloatArray {
        val bytes = file.readBytes()
        assertEquals("$file byte count", expected * Float.SIZE_BYTES, bytes.size)
        val result = FloatArray(expected)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(result)
        return result
    }

    private fun difference(expected: FloatArray, actual: FloatArray): Difference {
        require(expected.size == actual.size)
        var maximum = 0f
        var sum = 0.0
        var square = 0.0
        for (index in expected.indices) {
            val delta = abs(expected[index] - actual[index])
            maximum = maxOf(maximum, delta)
            sum += delta
            square += delta.toDouble() * delta
        }
        return Difference(maximum, sum / expected.size, sqrt(square / expected.size))
    }

    private class SerRangeSource(private val file: File, private val limit: Int) : PlanetaryFrameSource {
        private val reader = SERReader(file).apply { check(open()) { lastError.orEmpty() } }
        private val header = checkNotNull(reader.header)
        override val frameCount = minOf(limit, header.frameCount).toLong()
        override val width = header.width
        override val height = header.height
        override val channels = if (header.colorId == 0) 1 else 3

        override fun readFrame(index: Long): LinearImage = checkNotNull(
            reader.readLinearFrame(index.toInt(), algorithm = DemosaicAlgorithm.BILINEAR)
        )

        override fun close() = reader.close()
    }

    @Test
    fun rustReferenceAccumulatorMatchesCppOnJupiterAndMars() {
        val roots = listOfNotNull(
            System.getenv("PLANETARY_JUPITER_PARITY_DIR")?.let { File(it) },
            System.getenv("PLANETARY_MARS_PARITY_DIR")?.let { File(it) }
        )
        if (roots.isEmpty()) return
        val report = StringBuilder()
        for (directory in roots) {
            val meta = metadata(directory)
            val samples = meta.width * meta.height * meta.channels
            val frames = List(meta.count) { index ->
                LinearImage(
                    meta.width,
                    meta.height,
                    meta.channels,
                    floats(File(directory, "frame-$index.f32"), samples)
                )
            }
            NativePlanetaryReference.create(frames.first())!!.use { reference ->
                val weighted = NativePlanetaryAccumulator.createWeighted(
                    meta.width, meta.height, meta.channels
                )!!
                for (index in 1 until frames.size) {
                    val alignment = PlanetaryAlignment(
                        PlanetaryShift(meta.shifts[index * 2], meta.shifts[index * 2 + 1], 1.0),
                        emptyList(),
                        0,
                        PlanetaryRegistrationMode.GLOBAL
                    )
                    reference.accumulate(
                        frames[index],
                        PlanetaryWarp(meta.width, meta.height, alignment),
                        StackCancelCheck { false }
                    )
                }
                weighted.use { accumulator ->
                    for (index in frames.indices) {
                        val alignment = PlanetaryAlignment(
                            PlanetaryShift(meta.shifts[index * 2], meta.shifts[index * 2 + 1], 1.0),
                            emptyList(),
                            0,
                            PlanetaryRegistrationMode.GLOBAL
                        )
                        val warp = PlanetaryWarp(meta.width, meta.height, alignment)
                        val contribution = if (meta.count <= 1) 1.0f else
                            (.25 + .75 * index.toDouble() / (meta.count - 1)).toFloat()
                        val weights = FloatArray(warp.dx.size) { contribution }
                        accumulator.accumulateWeighted(
                            frames[index], warp, weights, StackCancelCheck { false }
                        )
                    }
                    val actualWeighted = FloatArray(samples)
                    accumulator.finish(actualWeighted, StackCancelCheck { false })
                    val expectedWeighted = floats(File(directory, "weighted-cpp.f32"), samples)
                    val weightedDelta = difference(expectedWeighted, actualWeighted)
                    assertTrue(
                        "$directory weighted max=${weightedDelta.maximum}",
                        weightedDelta.maximum <= 1e-6f
                    )
                    report.appendLine(
                        "${directory.name} weighted: max=${weightedDelta.maximum}, " +
                            "mean=${weightedDelta.mean}, rms=${weightedDelta.rms}"
                    )
                }
                val actual = FloatArray(samples)
                reference.finish(actual, StackCancelCheck { false })
                val expected = floats(File(directory, "reference-cpp.f32"), samples)
                val delta = difference(expected, actual)
                assertTrue("$directory max=${delta.maximum}", delta.maximum <= 1e-6f)
                report.appendLine(
                    "${directory.name}: max=${delta.maximum}, mean=${delta.mean}, rms=${delta.rms}"
                )
            }
        }
        val reportFile = File("build/reports/stacking/planetary-cpp-rust-reference.txt")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report.toString())
    }

    @Test
    fun appSerDecoderMatchesCppFloatFrames() {
        val cases = listOfNotNull(
            System.getenv("PLANETARY_JUPITER_SER")?.let {
                File(it) to System.getenv("PLANETARY_JUPITER_PARITY_DIR")?.let(::File)
            },
            System.getenv("PLANETARY_MARS_SER")?.let {
                File(it) to System.getenv("PLANETARY_MARS_PARITY_DIR")?.let(::File)
            }
        ).mapNotNull { (source, parity) -> parity?.let { source to it } }
        if (cases.isEmpty()) return
        val report = StringBuilder()
        for ((source, directory) in cases) {
            val meta = metadata(directory)
            SERReader(source).use { reader ->
                assertTrue(reader.open())
                for (index in 0 until meta.count) {
                    val actual = checkNotNull(
                        reader.readLinearFrame(meta.firstFrame + index, algorithm = DemosaicAlgorithm.BILINEAR)
                    )
                    val expected = floats(
                        File(directory, "frame-$index.f32"),
                        meta.width * meta.height * meta.channels
                    )
                    assertEquals(meta.width, actual.width)
                    assertEquals(meta.height, actual.height)
                    assertEquals(meta.channels, actual.channels)
                    val delta = difference(expected, actual.pixels)
                    assertTrue(
                        "$source frame ${meta.firstFrame + index} max=${delta.maximum}",
                        delta.maximum <= 1e-6f
                    )
                    report.appendLine(
                        "${source.name} frame=${meta.firstFrame + index}: max=${delta.maximum}, " +
                            "mean=${delta.mean}, rms=${delta.rms}"
                    )
                }
            }
        }
        val reportFile = File("build/reports/stacking/planetary-cpp-rust-decoder.txt")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report.toString())
    }

    @Test
    fun realSerEngineRunsMultiReferenceAndPerPointSelection() {
        val cases = listOfNotNull(
            System.getenv("PLANETARY_JUPITER_SER")?.let {
                File(it) to System.getenv("PLANETARY_JUPITER_PARITY_DIR")?.let(::File)
            },
            System.getenv("PLANETARY_MARS_SER")?.let {
                File(it) to System.getenv("PLANETARY_MARS_PARITY_DIR")?.let(::File)
            }
        ).mapNotNull { (source, parity) -> parity?.let { source to it } }
        if (cases.isEmpty()) return
        val runCount = System.getenv("PLANETARY_ENGINE_RUNS")
            ?.toIntOrNull()
            ?.coerceIn(1, 10)
            ?: 1
        val report = StringBuilder()
        report.appendLine(
            "environment=desktop-host java=${System.getProperty("java.version").orEmpty()} " +
                "os=${System.getProperty("os.name").orEmpty()} " +
                "maxHeapBytes=${Runtime.getRuntime().maxMemory()}"
        )
        report.appendLine(
            if (runCount > 1) "method=$runCount sequential warm runs per source; median reported separately"
            else "method=single correctness run per source"
        )
        for ((sourceFile, parities) in cases) {
            val meta = metadata(parities)
            val cache = File("build/reports/stacking/real-engine-${sourceFile.nameWithoutExtension}").apply {
                deleteRecursively()
                mkdirs()
            }
            try {
                val runs = (1..runCount).map { runIndex ->
                    SerRangeSource(sourceFile, meta.count).use { source ->
                        System.gc()
                        val runtime = Runtime.getRuntime()
                        var observedJvmHeapUsedPeakBytes = runtime.totalMemory() - runtime.freeMemory()
                        fun sampleJvmHeap() {
                            observedJvmHeapUsedPeakBytes = maxOf(
                                observedJvmHeapUsedPeakBytes,
                                runtime.totalMemory() - runtime.freeMemory()
                            )
                        }
                        val control = PlanetaryControl(progress = { sampleJvmHeap() })
                        val stacker = PlanetaryStacker()
                        val options = PlanetaryOptions(
                            localAlignment = true,
                            alignmentPatchSize = 16,
                            maxAlignmentPoints = 48,
                            maxGlobalShift = 32,
                            maxLocalShift = 5,
                            minimumGlobalCorrelation = .5,
                            minimumLocalCorrelation = .5,
                            maximumEdgeResidual = 1.0,
                            referenceFrames = minOf(4, meta.count),
                            perPointSelection = true,
                            memoryBudgetBytes = 768L * 1024 * 1024
                        )
                        var analysisMs = 0L
                        val result = stacker.analyze(source, options, cache, control).use { analysis ->
                            analysisMs = analysis.elapsedMillis
                            stacker.stack(
                                source,
                                analysis,
                                PlanetarySelection(count = minOf(6L, analysis.validFrames)),
                                control
                            )
                        }
                        sampleJvmHeap()
                        assertTrue(result.image.pixels.all { it.isFinite() })
                        assertTrue(result.stats.stackedFrames > 0)
                        assertTrue(result.stats.pointSelectedFrames >= result.stats.selectedFrames)
                        report.appendLine(
                            "${sourceFile.name} run=$runIndex: reference=${result.stats.referenceFramesUsed}, " +
                                "selected=${result.stats.selectedFrames}, union=${result.stats.pointSelectedFrames}, " +
                                "stacked=${result.stats.stackedFrames}, modes=${result.stats.modeCounts}, " +
                                "analyzeMs=$analysisMs, stackMs=${result.stats.elapsedMillis}, " +
                                "estimatedPeakBytes=${result.stats.estimatedPeakBytes}, " +
                                "observedJvmHeapUsedPeakBytes=$observedJvmHeapUsedPeakBytes"
                        )
                        RealEngineRun(analysisMs, observedJvmHeapUsedPeakBytes, result.stats)
                    }
                }
                val baseline = runs.first().stats
                runs.drop(1).forEach { run ->
                    assertEquals(
                        baseline.copy(elapsedMillis = 0),
                        run.stats.copy(elapsedMillis = 0)
                    )
                }
                if (runCount > 1) {
                    val medianIndex = runs.size / 2
                    val medianAnalysis = runs.map { it.analysisMs }.sorted()[medianIndex]
                    val medianStack = runs.map { it.stats.elapsedMillis }.sorted()[medianIndex]
                    report.appendLine(
                        "${sourceFile.name} median: reference=${baseline.referenceFramesUsed}, " +
                            "selected=${baseline.selectedFrames}, union=${baseline.pointSelectedFrames}, " +
                            "stacked=${baseline.stackedFrames}, modes=${baseline.modeCounts}, " +
                            "analyzeMs=$medianAnalysis, stackMs=$medianStack, " +
                            "estimatedPeakBytes=${baseline.estimatedPeakBytes}, " +
                            "observedJvmHeapUsedPeakBytes=" +
                            runs.maxOf { it.observedJvmHeapUsedPeakBytes }
                    )
                }
            } finally {
                cache.deleteRecursively()
            }
        }
        val reportFile = File(
            if (runCount > 1) "build/reports/stacking/planetary-real-engine.txt"
            else "build/reports/stacking/planetary-real-engine-smoke.txt"
        )
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report.toString())
    }
}
