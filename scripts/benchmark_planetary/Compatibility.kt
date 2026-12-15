package com.indigo.mobileobservatory.stacking

/** Minimal host-only contracts needed to compile the planetary engine outside Android. */
internal fun interface StackCancelCheck {
    fun isCancelled(): Boolean
}

interface PixelWeights

class PixelCoverage private constructor() : PixelWeights {
    companion object {
        fun pack(@Suppress("UNUSED_PARAMETER") counts: ShortArray) = PixelCoverage()
    }
}

internal data class StackWorkingSet(val heapBytes: Long, val totalBytes: Long = heapBytes)

internal object DeepSkyStacker {
    const val MAX_STACK_FRAMES = 65_535
}

internal object LivePlanetaryEngine {
    fun meshBytes(width: Int, height: Int): Long {
        val columns = (width.toLong() + 3) / 4 + 1
        val rows = (height.toLong() + 3) / 4 + 1
        return columns * rows * 8
    }
}

internal object LiveStackMemory {
    const val HEADROOM = 8L * 1024 * 1024
}
