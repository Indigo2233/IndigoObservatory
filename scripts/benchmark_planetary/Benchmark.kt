package com.indigo.mobileobservatory.stacking

import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tanh

private data class Timing(
    val analyzeMs: Double,
    val stackMs: Double,
    val checksum: Double,
    val modes: String
)

private class SyntheticPlanetSource(
    override val width: Int,
    override val height: Int,
    override val frameCount: Long
) : PlanetaryFrameSource {
    override val channels = 3
    private val reference = FloatArray(width * height * channels)

    init {
        for (y in 0 until height) {
            for (x in 0 until width) {
                val nx = (x - width / 2.0) / (width * .31)
                val ny = (y - height / 2.0) / (height * .31)
                val limb = .5 * (1.0 - tanh((hypot(nx, ny) - 1.0) * 28.0))
                val texture = .4 + .055 * sin(ny * 8.0 + x * .021) + .025 * cos(nx * 9.0 - y * .017)
                val value = (.012 + limb * texture).toFloat()
                val offset = (y * width + x) * channels
                reference[offset] = value * 1.08f
                reference[offset + 1] = value
                reference[offset + 2] = value * .83f
            }
        }
    }

    override fun readFrame(index: Long): LinearImage {
        val dx = (index % 3 - 1) * 1.25
        val dy = (index % 2) * .75
        return LinearImage(width, height, channels, FloatArray(reference.size) { sample ->
            val pixel = sample / channels
            val x = pixel % width
            val y = pixel / width
            bilinear(reference, width, height, channels, sample % channels, x + dx, y + dy).toFloat()
        })
    }

    override fun exposureSeconds(index: Long) = .01
    override fun close() = Unit
}

private fun bilinear(
    source: FloatArray,
    width: Int,
    height: Int,
    channels: Int,
    channel: Int,
    x: Double,
    y: Double
): Double {
    val cx = x.coerceIn(0.0, width - 1.0)
    val cy = y.coerceIn(0.0, height - 1.0)
    val x0 = cx.toInt()
    val y0 = cy.toInt()
    val x1 = (x0 + 1).coerceAtMost(width - 1)
    val y1 = (y0 + 1).coerceAtMost(height - 1)
    val fx = cx - x0
    val fy = cy - y0
    fun sample(px: Int, py: Int) = source[(py * width + px) * channels + channel].toDouble()
    val top = sample(x0, y0) * (1 - fx) + sample(x1, y0) * fx
    val bottom = sample(x0, y1) * (1 - fx) + sample(x1, y1) * fx
    return top * (1 - fy) + bottom * fy
}

private fun measure(
    width: Int,
    height: Int,
    frames: Long,
    checkCancelled: () -> Unit = {}
): Timing {
    val source = SyntheticPlanetSource(width, height, frames)
    val directory = Files.createTempDirectory("planetary-rust-bench-").toFile()
    try {
        val stacker = PlanetaryStacker()
        val options = PlanetaryOptions(
            localAlignment = true,
            alignmentPatchSize = 16,
            maxAlignmentPoints = 24,
            maxGlobalShift = 8,
            maxLocalShift = 3,
            memoryBudgetBytes = 768L * 1024 * 1024
        )
        val control = PlanetaryControl(checkCancelled = checkCancelled)
        val analyzeStart = System.nanoTime()
        stacker.analyze(source, options, directory, control).use { analysis ->
            val analyzeMs = (System.nanoTime() - analyzeStart) / 1_000_000.0
            val stackStart = System.nanoTime()
            val result = stacker.stack(
                source,
                analysis,
                PlanetarySelection(percent = 100.0),
                control
            )
            return Timing(
                analyzeMs,
                (System.nanoTime() - stackStart) / 1_000_000.0,
                result.image.pixels[0].toDouble() + result.image.pixels.last().toDouble(),
                result.stats.modeCounts.entries.joinToString(",") { "${it.key}=${it.value}" }
            )
        }
    } finally {
        source.close()
        directory.deleteRecursively()
    }
}

private fun p(values: List<Double>, q: Double): Double =
    values.sorted()[(ceil(values.size * q).toInt() - 1).coerceIn(values.indices)]

fun main(args: Array<String>) {
    val variant = args.getOrNull(0) ?: error("variant is required")
    val width = args.getOrNull(1)?.toInt() ?: 640
    val height = args.getOrNull(2)?.toInt() ?: 480
    val frames = args.getOrNull(3)?.toLong() ?: 12
    val repetitions = args.getOrNull(4)?.toInt()?.coerceAtLeast(1) ?: 5
    val output = File(args.getOrNull(5) ?: "build/performance/planetary-$variant.json")

    repeat(2) { measure(160, 128, 3) }
    repeat(2) { measure(width, height, frames) }
    val results = List(repetitions) { measure(width, height, frames) }
    val analyze = results.map { it.analyzeMs }
    val stack = results.map { it.stackMs }
    val checksum = results.sumOf { it.checksum }
    val json = String.format(
        Locale.ROOT,
        "{\"variant\":\"%s\",\"width\":%d,\"height\":%d,\"frames\":%d,\"repetitions\":%d," +
            "\"analyzeP50Ms\":%.6f,\"analyzeP95Ms\":%.6f,\"stackP50Ms\":%.6f," +
            "\"stackP95Ms\":%.6f,\"totalP50Ms\":%.6f,\"checksum\":%.9f,\"modes\":\"%s\"}",
        variant,
        width,
        height,
        frames,
        repetitions,
        p(analyze, .5),
        p(analyze, .95),
        p(stack, .5),
        p(stack, .95),
        p(results.map { it.analyzeMs + it.stackMs }, .5),
        checksum,
        results.first().modes
    )
    output.parentFile?.mkdirs()
    output.writeText(json + "\n")
    println(json)
}
