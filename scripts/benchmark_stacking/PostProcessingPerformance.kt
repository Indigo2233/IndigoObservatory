package com.indigo.mobileobservatory.stacking

import java.io.File
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

private const val WIDTH = 1024
private const val HEIGHT = 768
private const val WARMUP = 8
private const val MEASURED = 24

private fun syntheticImage(): LinearImage {
    val pixels = FloatArray(WIDTH * HEIGHT * 3)
    val random = java.util.Random(20261215)
    for (y in 0 until HEIGHT) {
        for (x in 0 until WIDTH) {
            val radius = hypot(
                (x - WIDTH * .5) / (WIDTH * .38),
                (y - HEIGHT * .5) / (HEIGHT * .37)
            )
            val structure = if (radius < 1.0) {
                .035 + .007 * sin(x * .17) * cos(y * .13) + .005 * cos((x + y) * .29)
            } else {
                .012 + .002 * x / WIDTH
            }
            val noise = random.nextGaussian() * .00025
            val pixel = y * WIDTH + x
            pixels[pixel * 3] = (structure * 1.13 + noise).toFloat()
            pixels[pixel * 3 + 1] = (structure + noise).toFloat()
            pixels[pixel * 3 + 2] = (structure * .82 + noise).toFloat()
        }
    }
    repeat(48) {
        val centerX = 24 + random.nextInt(WIDTH - 48)
        val centerY = 24 + random.nextInt(HEIGHT - 48)
        val amplitude = .08 + random.nextDouble() * .22
        for (y in centerY - 7..centerY + 7) {
            for (x in centerX - 7..centerX + 7) {
                val value = amplitude *
                    exp(-((x - centerX) * (x - centerX) + (y - centerY) * (y - centerY)) / 5.12)
                val pixel = y * WIDTH + x
                pixels[pixel * 3] += value.toFloat()
                pixels[pixel * 3 + 1] += value.toFloat()
                pixels[pixel * 3 + 2] += value.toFloat()
            }
        }
    }
    return LinearImage(WIDTH, HEIGHT, 3, pixels)
}

private fun measure(operation: () -> Double): Map<String, Any> {
    var checksum = 0.0
    repeat(WARMUP) { checksum += operation() }
    System.gc()
    Thread.sleep(100)
    val elapsed = DoubleArray(MEASURED)
    for (index in elapsed.indices) {
        val start = System.nanoTime()
        checksum += operation()
        elapsed[index] = (System.nanoTime() - start) / 1_000_000.0
    }
    elapsed.sort()
    return linkedMapOf(
        "p50Ms" to elapsed[(ceil(elapsed.size * .50).toInt() - 1).coerceAtLeast(0)],
        "p95Ms" to elapsed[(ceil(elapsed.size * .95).toInt() - 1).coerceAtLeast(0)],
        "meanMs" to elapsed.average(),
        "checksum" to checksum
    )
}

fun main(args: Array<String>) {
    val variant = args.getOrElse(0) { "current" }
    val output = File(args.getOrElse(1) { "build/performance/post-processing-$variant.json" })
    val image = syntheticImage()
    val normal = StackProcessingParameters.preset(ProcessingPreset.NATURAL).copy(
        displayVersion = 1,
        autoWhiteBalance = false
    )
    val filtered = StackProcessingParameters.preset(ProcessingPreset.INTENSE).copy(
        sharpening = .3,
        localContrast = .15,
        displayVersion = 1,
        autoWhiteBalance = false
    )
    val normalNoBackground = normal.copy(background = BackgroundParameters(enabled = false))
    val filteredNoBackground = filtered.copy(background = BackgroundParameters(enabled = false))
    val backgroundDisabled = normal.copy(
        autoWhiteBalance = false,
        background = BackgroundParameters(enabled = false)
    )

    val cases = linkedMapOf<String, Map<String, Any>>()
    cases["process_default"] = measure {
        val result = StackPostProcessor.process(image, normal)
        result.image.pixels[123].toDouble()
    }
    cases["process_filters"] = measure {
        val result = StackPostProcessor.process(image, filtered)
        result.image.pixels[123].toDouble()
    }
    cases["process_default_no_background"] = measure {
        val result = StackPostProcessor.process(image, normalNoBackground)
        result.image.pixels[123].toDouble()
    }
    cases["process_filters_no_background"] = measure {
        val result = StackPostProcessor.process(image, filteredNoBackground)
        result.image.pixels[123].toDouble()
    }
    cases["preview_cached"] = run {
        val cache = BackgroundModelCache()
        val row = FloatArray(WIDTH * 3)
        var frame = 0
        measure {
            val parameters = normal.copy(brightness = .8 + frame++ % 5 * .1)
            val prepared = StackPostProcessor.prepare(image, parameters, cache)
            try {
                var checksum = 0.0
                for (y in 0 until HEIGHT) {
                    prepared.writePreviewRow(y, row)
                    checksum += row[(y % WIDTH) * 3]
                }
                checksum
            } finally {
                (prepared as? AutoCloseable)?.close()
            }
        }
    }
    cases["auto_stretch"] = measure {
        val result = StackAutoStretch.estimate(image, backgroundDisabled)
        result?.blackPoint ?: -1.0
    }

    val json = buildString {
        append('{')
        append("\"variant\":").append('"').append(variant).append("\",")
        append("\"width\":").append(WIDTH).append(',')
        append("\"height\":").append(HEIGHT).append(',')
        append("\"channels\":3,")
        append("\"warmup\":").append(WARMUP).append(',')
        append("\"measured\":").append(MEASURED).append(',')
        append("\"cases\":{")
        cases.entries.forEachIndexed { caseIndex, (name, values) ->
            if (caseIndex > 0) append(',')
            append('"').append(name).append("\":{")
            values.entries.forEachIndexed { index, (key, value) ->
                if (index > 0) append(',')
                append('"').append(key).append("\":")
                if (value is Number) append(value) else append('"').append(value).append('"')
            }
            append('}')
        }
        append("}}")
    }
    output.parentFile.mkdirs()
    output.writeText(json)
    println(json)
}
