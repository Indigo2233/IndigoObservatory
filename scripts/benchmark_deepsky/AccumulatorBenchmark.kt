package com.indigo.mobileobservatory.stacking

import java.io.File
import kotlin.math.ceil

private const val WIDTH = 1024
private const val HEIGHT = 768
private const val FRAME_COUNT = 8
private const val WARMUP = 3
private const val MEASURED = 12

private fun frames(): List<LinearImage> {
    val random = java.util.Random(20261216)
    val base = FloatArray(WIDTH * HEIGHT) { index ->
        val x = index % WIDTH
        val y = index / WIDTH
        (.02 + .00002 * x + .00001 * y + random.nextGaussian() * .0004).toFloat()
    }
    repeat(42) {
        val centerX = 20 + random.nextInt(WIDTH - 40)
        val centerY = 20 + random.nextInt(HEIGHT - 40)
        val amplitude = .08 + random.nextDouble() * .16
        for (y in centerY - 5..centerY + 5) {
            for (x in centerX - 5..centerX + 5) {
                val distance = (x - centerX) * (x - centerX) + (y - centerY) * (y - centerY)
                base[y * WIDTH + x] += (amplitude * kotlin.math.exp(-distance / 8.0)).toFloat()
            }
        }
    }
    return List(FRAME_COUNT) { frame ->
        LinearImage(WIDTH, HEIGHT, 1, FloatArray(base.size) { index ->
            base[index] + (frame * 0.00001).toFloat()
        })
    }
}

private fun transforms(): List<RigidTransform> = List(FRAME_COUNT) { index ->
    RigidTransform(
        angle = index * 0.00008,
        dx = index * .18,
        dy = -index * .12,
        scale = 1.0
    )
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
    val output = File(args.getOrElse(1) { "build/performance/deepsky-$variant.json" })
    val operation = accumulatorOperation(frames(), transforms())
    val result = measure(operation)
    val json = buildString {
        append('{')
        append("\"variant\":\"").append(variant).append("\",")
        append("\"width\":").append(WIDTH).append(',')
        append("\"height\":").append(HEIGHT).append(',')
        append("\"channels\":1,")
        append("\"frames\":").append(FRAME_COUNT).append(',')
        append("\"warmup\":").append(WARMUP).append(',')
        append("\"measured\":").append(MEASURED).append(',')
        result.entries.forEachIndexed { index, (key, value) ->
            append('"').append(key).append("\":")
            if (value is Number) append(value) else append('"').append(value).append('"')
            if (index != result.size - 1) append(',')
        }
        append('}')
    }
    output.parentFile.mkdirs()
    output.writeText(json)
    println(json)
}
