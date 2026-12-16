package com.indigo.mobileobservatory.stacking

data class DeepSkyConfig(
    val sigmaThreshold: Double,
    val warmupSamples: Int
)

fun accumulatorOperation(
    frames: List<LinearImage>,
    transforms: List<RigidTransform>
): () -> Double = {
    val metrics = DwtFrameMetrics(
        noise = .0004,
        fwhm = 2.5,
        flux = 10.0,
        hasFlux = true
    )
    val accumulator = requireNotNull(NativeShiftAddStackAccumulator.create(frames.first(), metrics))
    accumulator.use {
        frames.forEachIndexed { index, frame ->
            check(it.accumulate(
                frame,
                transforms[index],
                DeepSkyConfig(sigmaThreshold = 5.0, warmupSamples = 3),
                metrics,
                StackCancelCheck { false }
            ) >= 0)
        }
        val result = it.finish(releaseVariance = true)
        var checksum = 0.0
        for (index in result.pixels.indices step 7919) {
            checksum += result.pixels[index] + result.coverage.countAt(index) * .001
        }
        checksum
    }
}
