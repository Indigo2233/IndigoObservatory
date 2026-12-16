package com.indigo.mobileobservatory.stacking

/** Peak live storage while ingesting and exporting. A held export drops the decoder first. */
internal object LiveStackMemory {
    const val PREVIEW_MAX_SIDE = 768
    const val MAX_IN_FLIGHT_FRAMES = 1
    const val HEADROOM = 8L * 1024 * 1024

    fun planetEngineManagedBytes(width: Int, height: Int, channels: Int,
                                 previewMaxSide: Int?): Long {
        val pixels = width.toLong() * height
        val accumulator = NativePlanetaryAccumulator.accumulatorBytes(width, height, channels)
        if (previewMaxSide == null) {
            // Standalone admission reports Java-managed bytes; the Rust accumulator has its own envelope.
            return LivePlanetaryEngine.estimateWorkingBytes(width, height, channels) - accumulator
        }
        val input = pixels * channels * 4
        val grayPlanes = pixels * 8
        return input + grayPlanes + LivePlanetaryEngine.meshBytes(width, height) +
            StackPreviewGrid.workingBytes(width, height, channels, previewMaxSide) + HEADROOM
    }

    fun workingSet(key: StackSessionKey, calibrationBytes: Long,
                   calibrated: Boolean): StackWorkingSet {
        if (key.softwareBin !in 1..4 || key.width / key.softwareBin < 12 ||
            key.height / key.softwareBin < 12 ||
            !LiveStackAdmission.outputFitsArrayLimit(
                key.width,
                key.height,
                key.softwareBin,
                if (key.format.isRgb) 3 else 1
            ))
            return StackWorkingSet(Long.MAX_VALUE)
        val plan = LiveFrameDecoder.plan(key, calibrationBytes, calibrated)
        val channels = plan.channels
        val pixels = plan.width.toLong() * plan.height
        val raw = key.width.toLong() * key.height * key.format.bytesPerPixel * MAX_IN_FLIGHT_FRAMES
        val planet = key.target == StackTarget.PLANETARY
        val accumulator = if (planet) {
            NativePlanetaryAccumulator.accumulatorBytes(plan.width, plan.height, channels)
        } else {
            DeepSkyAccumulatorBackend.PWS_SHIFT_ADD.accumulatorBytes(
                plan.width,
                plan.height,
                channels
            )
        }
        val input = LiveFrameDecoder.stackInputStorageBytes(key)
        val mesh = if (planet) LivePlanetaryEngine.meshBytes(plan.width, plan.height) else 0L
        // Rust maintains index/fraction tables for both axes; JNI may copy its source image and mesh.
        val tables = if (planet) (plan.width.toLong() + plan.height) * 24L else 0L
        val nativeState = accumulator + tables
        val engine = if (planet) planetEngineManagedBytes(plan.width, plan.height, channels, PREVIEW_MAX_SIDE)
            else DeepSkyStacker.estimateWorkingBytes(plan.width, plan.height, channels, PREVIEW_MAX_SIDE, input)
        val bitmaps = StackPreviewGrid.bitmapBytes(plan.width, plan.height, PREVIEW_MAX_SIDE)
        val stacking = StackWorkingSet(engine)
            .plus(raw + plan.tileOverheadBytes + LiveFrameDecoder.compactScratchBytes(key),
                bitmaps + nativeState + input + mesh)
        val preview = StackPreviewGrid.workingBytes(plan.width, plan.height, channels, PREVIEW_MAX_SIDE)
        val retained = if (planet) pixels * 8L + mesh else 0L
        val exportImage = if (planet) 0L else pixels * (channels * 4L + 4L)
        val export = StackWorkingSet(retained + exportImage + preview + calibrationBytes + HEADROOM)
            .plus(StackStripeMemory.exportHeapBytes(plan.width, plan.height, channels),
                bitmaps + nativeState + StackStripeMemory.exportNativeBytes(
                    plan.width,
                    plan.height,
                    channels
                ) + if (!planet) pixels * (channels * 4L + 2L) else 0L)
        return stacking.peak(export)
    }

    fun workingBytes(key: StackSessionKey, calibrationBytes: Long, calibrated: Boolean): Long =
        workingSet(key, calibrationBytes, calibrated).heapBytes
}
