package com.indigo.mobileobservatory.stacking

/**
 * Kotlin boundary for the Rust DDFAPD demosaic in `demosaic_jni`.
 * The production path has no Kotlin pixel fallback.
 */
object DdfapdDemosaicer {
    /**
     * Buffers belong to one science worker/session and must not be shared between concurrent
     * calls. Same dimensions reuse all five scratch arrays and the optional borrowed RGB output.
     */
    class Workspace {
        private var buffers: Buffers? = null
        private var borrowed: BorrowedOutput? = null
        private var inUse = false
        private var allocations = 0L
        private var outputAllocations = 0L

        /** Primitive-array payload retained; object/header overhead is covered by [extraBytes]. */
        val scratchBytes: Long @Synchronized get() =
            buffers?.let { it.width.toLong() * it.height * 33L } ?: 0L

        /** Reusable RGB payload retained only after a borrowed invocation. */
        val borrowedOutputBytes: Long @Synchronized get() =
            borrowed?.pixels?.size?.toLong()?.times(4L) ?: 0L

        /** Cumulative scratch-array allocations, useful for verifying steady-state reuse. */
        val arrayAllocations: Long @Synchronized get() = allocations

        /** Cumulative borrowed RGB-array allocations. */
        val borrowedOutputAllocations: Long @Synchronized get() = outputAllocations

        @Synchronized internal fun acquire(width: Int, height: Int): Buffers {
            check(!inUse) { "DDFAPD workspace is already in use" }
            if (buffers?.width != width || buffers?.height != height) {
                buffers = null
                borrowed = null
                buffers = Buffers(width, height)
                allocations += 5
            }
            inUse = true
            return checkNotNull(buffers)
        }

        @Synchronized internal fun borrowOutput(width: Int, height: Int): FloatArray {
            check(inUse) { "DDFAPD workspace output requires an active invocation" }
            if (borrowed?.width != width || borrowed?.height != height) {
                borrowed = null
                borrowed = BorrowedOutput(
                    width,
                    height,
                    FloatArray(Math.multiplyExact(width * height, 3))
                )
                outputAllocations++
            }
            return checkNotNull(borrowed).pixels
        }

        @Synchronized internal fun finish() {
            inUse = false
        }

        @Synchronized fun release() {
            check(!inUse) { "Cannot release DDFAPD workspace while processing" }
            buffers = null
            borrowed = null
        }
    }

    private data class BorrowedOutput(
        val width: Int,
        val height: Int,
        val pixels: FloatArray
    )

    internal class Buffers(val width: Int, val height: Int) {
        val horizontal = DoubleArray(width * height)
        val vertical = DoubleArray(width * height)
        val deltaH = DoubleArray(width * height)
        val deltaV = DoubleArray(width * height)
        val direction = ByteArray(width * height)
    }

    /** Four Double planes and one Byte direction plane; excludes input and returned RGB. */
    fun extraBytes(width: Int, height: Int): Long {
        require(width > 0 && height > 0)
        return Math.addExact(
            Math.multiplyExact(Math.multiplyExact(width.toLong(), height.toLong()), 33L),
            4096L
        )
    }

    fun demosaic(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        cancelCheck: () -> Unit = {}
    ): LinearImage = demosaic(src, width, height, redX, redY, Workspace(), cancelCheck)

    fun demosaic(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        workspace: Workspace,
        cancelCheck: () -> Unit = {}
    ): LinearImage = demosaicImpl(
        src,
        width,
        height,
        redX,
        redY,
        workspace,
        borrowOutput = false,
        cancelCheck = cancelCheck
    )

    /**
     * Returns workspace-owned RGB pixels for a synchronous consumer. The pixels are overwritten
     * by the next borrowed call and released by [Workspace.release].
     */
    internal fun demosaicBorrowed(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        workspace: Workspace,
        cancelCheck: () -> Unit = {}
    ): LinearImage = demosaicImpl(
        src,
        width,
        height,
        redX,
        redY,
        workspace,
        borrowOutput = true,
        cancelCheck = cancelCheck
    )

    /**
     * Reconstructs into a caller-owned buffer so one worker can hold a single RGB array across
     * every Bayer algorithm. Scratch still comes from [workspace].
     */
    internal fun demosaicInto(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        workspace: Workspace,
        destination: FloatArray,
        cancelCheck: () -> Unit = {}
    ): LinearImage = demosaicImpl(
        src,
        width,
        height,
        redX,
        redY,
        workspace,
        borrowOutput = false,
        destination = destination,
        cancelCheck = cancelCheck
    )

    private fun demosaicImpl(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        workspace: Workspace,
        borrowOutput: Boolean = false,
        destination: FloatArray? = null,
        cancelCheck: () -> Unit
    ): LinearImage {
        require(width >= 2 && height >= 2) {
            "A Bayer image needs at least 2 x 2 pixels"
        }
        require(width.toLong() * height <= LinearImage.MAX_PIXELS &&
            width.toLong() * height == src.size.toLong())
        require(redX in 0..1 && redY in 0..1)
        cancelCheck()
        val buffers = workspace.acquire(width, height)
        try {
            val rgb = destination
                ?: if (borrowOutput) workspace.borrowOutput(width, height)
                else FloatArray(src.size * 3)
            require(rgb.size.toLong() == src.size.toLong() * 3) {
                "Invalid demosaic destination"
            }
            NativeDdfapd.demosaic(
                src,
                buffers,
                rgb,
                width,
                height,
                redX,
                redY,
                cancelCheck
            )
            return LinearImage(width, height, 3, rgb)
        } finally {
            workspace.finish()
        }
    }
}
