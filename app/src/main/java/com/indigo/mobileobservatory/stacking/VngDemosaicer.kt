package com.indigo.mobileobservatory.stacking

/**
 * Kotlin boundary for the Rust VNG demosaic in `demosaic_jni`.
 * The production path has no Kotlin pixel fallback.
 */
object VngDemosaicer {
    /** Additional peak storage beyond the caller's CFA and returned RGB arrays. */
    fun extraBytes(width: Int, height: Int): Long {
        validateDimensions(width, height)
        return if (width < 5 || height < 5) 4096L else width.toLong() * 3 * 7 * 8 + 4096L
    }

    fun demosaic(
        src: FloatArray,
        width: Int,
        height: Int,
        redX: Int,
        redY: Int,
        cancelCheck: () -> Unit = {},
        destination: FloatArray? = null
    ): LinearImage {
        validateDimensions(width, height)
        require(redX in 0..1 && redY in 0..1) { "Invalid output CFA phase" }
        require(src.size.toLong() == width.toLong() * height) { "Invalid CFA buffer length" }
        cancelCheck()
        val dst = destination ?: FloatArray(src.size * 3)
        require(dst.size.toLong() == src.size.toLong() * 3) { "Invalid demosaic destination" }
        NativeDemosaic.vng(src, width, height, redX, redY, dst, cancelCheck)
        return LinearImage(width, height, 3, dst)
    }

    private fun validateDimensions(width: Int, height: Int) {
        require(width >= 2 && height >= 2 &&
            width.toLong() * height <= LinearImage.MAX_PIXELS) {
            "Invalid Bayer dimensions"
        }
    }
}
