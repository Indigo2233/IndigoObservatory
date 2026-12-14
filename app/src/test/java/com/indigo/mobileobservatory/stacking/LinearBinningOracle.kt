package com.indigo.mobileobservatory.stacking

/** Independent JVM oracle for tests that compare software-binned image geometry and values. */
internal object LinearBinningOracle {
    fun bin(image: LinearImage, factor: Int): LinearImage {
        require(factor >= 1)
        if (factor == 1) return image
        val width = image.width / factor
        val height = image.height / factor
        require(width > 0 && height > 0)
        val output = FloatArray(width * height * image.channels)
        val area = factor.toDouble() * factor
        for (y in 0 until height) {
            for (x in 0 until width) {
                for (channel in 0 until image.channels) {
                    var sum = 0.0
                    for (dy in 0 until factor) {
                        for (dx in 0 until factor) {
                            val sourceX = x * factor + dx
                            val sourceY = y * factor + dy
                            sum += image.pixels[
                                (sourceY * image.width + sourceX) * image.channels + channel
                            ]
                        }
                    }
                    output[(y * width + x) * image.channels + channel] =
                        (sum / area).toFloat()
                }
            }
        }
        return LinearImage(width, height, image.channels, output)
    }
}
