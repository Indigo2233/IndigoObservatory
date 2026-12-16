package com.indigo.mobileobservatory.stacking

/** JVM arrays address at most Int.MAX_VALUE samples. Allocation admission remains byte based. */
internal object StackArrayLimits {
    const val MAX_SAMPLES = Int.MAX_VALUE.toLong()

    fun sampleCount(width: Int, height: Int, channels: Int): Long =
        Math.multiplyExact(width.toLong() * height.toLong(), channels.toLong())

    fun fits(width: Int, height: Int, channels: Int): Boolean =
        width > 0 && height > 0 && channels in listOf(1, 3) &&
            width.toLong() * height.toLong() <= MAX_SAMPLES / channels
}
